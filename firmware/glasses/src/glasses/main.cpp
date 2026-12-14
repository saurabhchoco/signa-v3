// SIGNĀ glasses firmware, protocol v1 client (task M2.1, docs/protocols/glasses-app.md).
// Captures JPEG frames and streams them to the app with capture timestamps. No AI (rule 1).
//
// Status: UNTESTED until run on the board (AGENTS.md §8.6).

#include <Arduino.h>
#include <WiFi.h>
#include <esp_camera.h>
#include <esp_timer.h>

#include "board_pins.h"
#include "signa_protocol.h"
#include "ws_client.h"

#if !__has_include("secrets.h")
#error "Copy include/secrets.example.h to include/secrets.h and fill in the hotspot details"
#endif
#include "secrets.h"

static const char *FW_VERSION = "m2.1-glasses-0.1.5";
static const uint16_t APP_PORT = 8765;
static const char *APP_PATH = "/signa";
static const uint32_t HEARTBEAT_MS = 1000;   // spec §5
static const uint32_t LINK_TIMEOUT_MS = 3000;
static const uint32_t BACKOFF_MS[] = {500, 1000, 2000, 4000, 5000};
// Stalled-link detection: reconnect if frame sends keep blocking. Added for 2 s stalls on 2026-12-11 that
// turned out to be USB serial logging blocking (fixed in setup()); kept as a safety net for real Wi-Fi
// stalls. Healthy sends measured 20-80 ms, with single spikes up to ~300 ms.
static const int64_t SEND_STALL_US = 500000;
static const int SEND_STALL_COUNT = 3;  // consecutive stalled frame sends before reconnecting

// ---- known Wi-Fi networks (secrets.h); the strongest one in range is joined ----
struct KnownNetwork {
  const char *ssid;
  const char *password;
  const char *appHost;  // debug override of the app's address (task M2.1 §3 option B), or nullptr
};
#ifdef APP_HOST
#define SG_HOST_1 APP_HOST
#else
#define SG_HOST_1 nullptr
#endif
#ifdef APP_HOST_2
#define SG_HOST_2 APP_HOST_2
#else
#define SG_HOST_2 nullptr
#endif
#ifdef APP_HOST_3
#define SG_HOST_3 APP_HOST_3
#else
#define SG_HOST_3 nullptr
#endif
#ifdef APP_HOST_4
#define SG_HOST_4 APP_HOST_4
#else
#define SG_HOST_4 nullptr
#endif
#ifdef APP_HOST_5
#define SG_HOST_5 APP_HOST_5
#else
#define SG_HOST_5 nullptr
#endif
#ifdef APP_HOST_6
#define SG_HOST_6 APP_HOST_6
#else
#define SG_HOST_6 nullptr
#endif
static const KnownNetwork NETWORKS[] = {
    {WIFI_SSID, WIFI_PASSWORD, SG_HOST_1},
#ifdef WIFI_SSID_2
    {WIFI_SSID_2, WIFI_PASSWORD_2, SG_HOST_2},
#endif
#ifdef WIFI_SSID_3
    {WIFI_SSID_3, WIFI_PASSWORD_3, SG_HOST_3},
#endif
#ifdef WIFI_SSID_4
    {WIFI_SSID_4, WIFI_PASSWORD_4, SG_HOST_4},
#endif
#ifdef WIFI_SSID_5
    {WIFI_SSID_5, WIFI_PASSWORD_5, SG_HOST_5},
#endif
#ifdef WIFI_SSID_6
    {WIFI_SSID_6, WIFI_PASSWORD_6, SG_HOST_6},
#endif
};
static const int NETWORK_COUNT = sizeof NETWORKS / sizeof NETWORKS[0];
static const uint32_t WIFI_RESCAN_MS = 30000;  // Wi-Fi down this long (office DHCP can be slow): scan again and pick a network
static int currentNetwork = 0;
static uint32_t wifiDownSinceMs = 0;

// ---- config (spec §4 CONFIG); defaults from spec §7 ----
struct Config {
  bool stream = false;  // nothing flows until the app asks
  framesize_t size = FRAMESIZE_VGA;
  int fpsTarget = 15;
  int jpegQuality = 12;
  uint32_t statusIntervalMs = 1000;
};
static Config cfg;

// ---- link state ----
static WsClient ws;
static bool accepted = false;
static uint32_t seq = 0;
static uint32_t lastRxMs = 0, lastHeartbeatMs = 0, lastStatusMs = 0;
static uint32_t nextConnectMs = 0;
static int backoffStep = 0;
static char deviceId[18];

// ---- stats for STATUS ----
static uint32_t framesSentWindow = 0, framesDropped = 0, timestampFallbacks = 0;
static int64_t nextFrameUs = 0;
// Debug timing (serial only, not in STATUS): worst time per status window spent getting a frame
// from the camera, and sending it.
static int64_t maxFbGetUs = 0, maxSendUs = 0;
static int stalledSends = 0;
// Camera watchdog: restart the camera after this many failed or slow frame grabs in a row.
// Safety net only: never seen to trigger (untested on a real camera failure).
static const int CAMERA_FAIL_LIMIT = 3;
static const int64_t CAMERA_SLOW_US = 500000;
static int cameraFails = 0;

static int64_t nowUs() { return esp_timer_get_time(); }

static bool send(uint8_t type, int64_t tUs, const uint8_t *payload = nullptr, size_t len = 0,
                 const uint8_t *extra = nullptr, size_t extraLen = 0) {
  uint8_t hdr[SG_HEADER_LEN];
  sg_encode_header(hdr, type, seq++, (uint64_t)tUs);
  return ws.sendBinary(hdr, sizeof hdr, payload, len, extra, extraLen);
}

static bool sendJson(uint8_t type, const char *json) {
  return send(type, nowUs(), (const uint8_t *)json, strlen(json));
}

// ---- tiny JSON field readers (app sends flat objects; spec §4) ----
static const char *findKey(const char *json, size_t len, const char *key) {
  static char buf[512];
  if (len >= sizeof buf) return nullptr;
  memcpy(buf, json, len);
  buf[len] = 0;
  char pat[40];
  snprintf(pat, sizeof pat, "\"%s\"", key);
  char *p = strstr(buf, pat);
  if (!p) return nullptr;
  p = strchr(p + strlen(pat), ':');
  if (!p) return nullptr;
  p++;
  while (*p == ' ') p++;
  return p;
}
static bool jsonBool(const char *j, size_t n, const char *key, bool *out) {
  const char *p = findKey(j, n, key);
  if (!p) return false;
  *out = strncmp(p, "true", 4) == 0;
  return true;
}
static bool jsonInt(const char *j, size_t n, const char *key, long *out) {
  const char *p = findKey(j, n, key);
  if (!p || !(isdigit((unsigned char)*p) || *p == '-')) return false;
  *out = strtol(p, nullptr, 10);
  return true;
}
static bool jsonStr(const char *j, size_t n, const char *key, char *out, size_t outLen) {
  const char *p = findKey(j, n, key);
  if (!p || *p != '"') return false;
  p++;
  size_t i = 0;
  while (*p && *p != '"' && i + 1 < outLen) out[i++] = *p++;
  out[i] = 0;
  return true;
}

static const char *sizeName(framesize_t s) {
  return s == FRAMESIZE_QVGA ? "QVGA" : s == FRAMESIZE_SVGA ? "SVGA" : "VGA";
}

// ---- camera ----
static bool initCamera() {
  camera_config_t c = {};
  c.pin_pwdn = CAM_PIN_PWDN;
  c.pin_reset = CAM_PIN_RESET;
  c.pin_xclk = CAM_PIN_XCLK;
  c.pin_sccb_sda = CAM_PIN_SIOD;
  c.pin_sccb_scl = CAM_PIN_SIOC;
  c.pin_d7 = CAM_PIN_Y9;
  c.pin_d6 = CAM_PIN_Y8;
  c.pin_d5 = CAM_PIN_Y7;
  c.pin_d4 = CAM_PIN_Y6;
  c.pin_d3 = CAM_PIN_Y5;
  c.pin_d2 = CAM_PIN_Y4;
  c.pin_d1 = CAM_PIN_Y3;
  c.pin_d0 = CAM_PIN_Y2;
  c.pin_vsync = CAM_PIN_VSYNC;
  c.pin_href = CAM_PIN_HREF;
  c.pin_pclk = CAM_PIN_PCLK;
  c.xclk_freq_hz = 20000000;
  c.ledc_timer = LEDC_TIMER_0;
  c.ledc_channel = LEDC_CHANNEL_0;
  c.pixel_format = PIXFORMAT_JPEG;
  c.frame_size = FRAMESIZE_SVGA;  // allocate buffers for the largest size CONFIG allows
  c.jpeg_quality = cfg.jpegQuality;
  c.fb_count = 2;
  c.fb_location = CAMERA_FB_IN_PSRAM;
  c.grab_mode = CAMERA_GRAB_LATEST;  // latest frame wins (spec §7)
  esp_err_t err = esp_camera_init(&c);
  if (err != ESP_OK) {
    Serial.printf("ERROR camera init failed: 0x%x (%s)\n", err, esp_err_to_name(err));
    return false;
  }
  sensor_t *s = esp_camera_sensor_get();
  s->set_framesize(s, cfg.size);
  return true;
}

static void applyConfig(const char *j, size_t n) {
  bool b;
  long v;
  char res[8];
  const framesize_t oldSize = cfg.size;
  const int oldQuality = cfg.jpegQuality;
  if (jsonBool(j, n, "stream", &b)) cfg.stream = b;
  if (jsonStr(j, n, "resolution", res, sizeof res)) {
    if (!strcmp(res, "QVGA")) cfg.size = FRAMESIZE_QVGA;
    else if (!strcmp(res, "VGA")) cfg.size = FRAMESIZE_VGA;
    else if (!strcmp(res, "SVGA")) cfg.size = FRAMESIZE_SVGA;  // unknown values keep the current size
  }
  if (jsonInt(j, n, "fps_target", &v) && v >= 1 && v <= 30) cfg.fpsTarget = v;
  if (jsonInt(j, n, "jpeg_quality", &v) && v >= 4 && v <= 63) cfg.jpegQuality = v;
  if (jsonInt(j, n, "status_interval_ms", &v) && v >= 200 && v <= 60000) cfg.statusIntervalMs = v;

  // Only touch the sensor when a value changed: the app sends CONFIG on every (re)connect, and
  // there's no reason to rewrite OV2640 registers mid-capture.
  sensor_t *s = esp_camera_sensor_get();
  if (s && cfg.size != oldSize) s->set_framesize(s, cfg.size);
  if (s && cfg.jpegQuality != oldQuality) s->set_quality(s, cfg.jpegQuality);
  nextFrameUs = 0;
  char ack[160];
  snprintf(ack, sizeof ack,
           "{\"stream\":%s,\"resolution\":\"%s\",\"fps_target\":%d,\"jpeg_quality\":%d,\"status_interval_ms\":%lu}",
           cfg.stream ? "true" : "false", sizeName(cfg.size), cfg.fpsTarget, cfg.jpegQuality,
           (unsigned long)cfg.statusIntervalMs);
  sendJson(SG_CONFIG_ACK, ack);
  Serial.printf("config: %s\n", ack);
}

// ---- incoming messages ----
static void onMessage(const uint8_t *data, size_t len) {
  sg_header h;
  sg_result r = sg_decode_header(data, len, &h);
  if (r != SG_OK) {
    Serial.printf("rx: bad message (%d), ignored\n", r);
    return;
  }
  lastRxMs = millis();
  const char *json = (const char *)h.payload;
  switch (h.type) {
    case SG_HELLO_ACK: {
      bool ok = false;
      jsonBool(json, h.payload_len, "accepted", &ok);
      accepted = ok;
      Serial.printf("hello_ack: accepted=%d %.*s\n", ok, (int)h.payload_len, json);
      if (!ok) ws.close();
      break;
    }
    case SG_CONFIG:
      applyConfig(json, h.payload_len);
      break;
    case SG_TIME_SYNC_REQ: {
      uint64_t appT;
      if (sg_decode_time_sync_req(h.payload, h.payload_len, &appT) == SG_OK) {
        const int64_t devT = nowUs();
        uint8_t p[SG_TIME_SYNC_RESP_LEN];
        sg_encode_time_sync_resp(p, appT, (uint64_t)devT);
        send(SG_TIME_SYNC_RESP, devT, p, sizeof p);
      }
      break;
    }
    case SG_HEARTBEAT:
      break;
    case SG_ERROR:
      Serial.printf("app error: %.*s\n", (int)h.payload_len, json);
      break;
    default:
      Serial.printf("rx: unknown type 0x%02x ignored\n", h.type);  // spec §4: not fatal
  }
}

// ---- Wi-Fi ----
// Scans and joins the strongest known network in range. If none is seen (e.g. a hidden network),
// tries the next one in the list, so every known network gets a turn.
// skipNetwork: the network that just failed (e.g. joined but no IP, as on office Wi-Fi that only serves
// registered devices); it is used again only if no other known network is in range.
static void joinWifi(int skipNetwork = -1) {
  WiFi.disconnect();
  int best = -1;
  int32_t bestRssi = -1000;
  if (NETWORK_COUNT > 1) {
    const int found = WiFi.scanNetworks();
    for (int pass = 0; pass < 2 && best < 0; pass++) {
      for (int i = 0; i < found; i++) {
        for (int k = 0; k < NETWORK_COUNT; k++) {
          if (pass == 0 && k == skipNetwork) continue;
          if (WiFi.SSID(i) == NETWORKS[k].ssid && WiFi.RSSI(i) > bestRssi) {
            best = k;
            bestRssi = WiFi.RSSI(i);
          }
        }
      }
    }
    WiFi.scanDelete();
  }
  if (best >= 0) {
    currentNetwork = best;
    Serial.printf("wifi: joining %s (rssi %ld)\n", NETWORKS[best].ssid, (long)bestRssi);
  } else {
    if (NETWORK_COUNT > 1) currentNetwork = (currentNetwork + 1) % NETWORK_COUNT;
    Serial.printf("wifi: joining %s\n", NETWORKS[currentNetwork].ssid);
  }
  WiFi.begin(NETWORKS[currentNetwork].ssid, NETWORKS[currentNetwork].password);
  wifiDownSinceMs = millis();
}

// ---- connection ----
static void connectToApp() {
  IPAddress host = WiFi.gatewayIP();  // spec §1: the phone
  if (NETWORKS[currentNetwork].appHost) host.fromString(NETWORKS[currentNetwork].appHost);  // debug override
  Serial.printf("link: connecting to ws://%s:%u%s\n", host.toString().c_str(), APP_PORT, APP_PATH);
  if (!ws.connect(host, APP_PORT, APP_PATH, 3000)) {
    const uint32_t wait = BACKOFF_MS[backoffStep];
    if (backoffStep < (int)(sizeof BACKOFF_MS / sizeof BACKOFF_MS[0]) - 1) backoffStep++;
    nextConnectMs = millis() + wait;
    Serial.printf("link: retry in %lu ms\n", (unsigned long)wait);
    return;
  }
  backoffStep = 0;
  accepted = false;
  cfg.stream = false;
  lastRxMs = lastHeartbeatMs = lastStatusMs = millis();
  framesSentWindow = framesDropped = 0;
  stalledSends = 0;
  char hello[200];
  snprintf(hello, sizeof hello,
           "{\"device_id\":\"%s\",\"fw_version\":\"%s\",\"protocol_version\":%d,\"board\":\"%s\","
           "\"capabilities\":[\"camera\"]}",
           deviceId, FW_VERSION, SG_VERSION, BOARD_NAME);
  sendJson(SG_HELLO, hello);
  Serial.println("link: connected, HELLO sent");
}

static void sendStatus() {
  const uint32_t now = millis();
  const float secs = (now - lastStatusMs) / 1000.0f;
  char s[300];
  // Battery fields are null: readout unverified (task M2.1 §2).
  snprintf(s, sizeof s,
           "{\"battery_mv\":null,\"battery_pct\":null,\"charging\":null,\"rssi_dbm\":%d,\"fps_actual\":%.1f,"
           "\"frames_dropped\":%lu,\"heap_free\":%lu,\"psram_free\":%lu,\"temp_c\":%.1f,\"ts_fallbacks\":%lu}",
           WiFi.RSSI(), secs > 0 ? framesSentWindow / secs : 0.0f, (unsigned long)framesDropped,
           (unsigned long)ESP.getFreeHeap(), (unsigned long)ESP.getFreePsram(), temperatureRead(),
           (unsigned long)timestampFallbacks);
  sendJson(SG_STATUS, s);
  Serial.printf("status: %s\n", s);
  Serial.printf("timing: max fb_get %lld ms, max send %lld ms\n", maxFbGetUs / 1000, maxSendUs / 1000);
  maxFbGetUs = maxSendUs = 0;
  framesSentWindow = 0;
  lastStatusMs = now;
}

static void restartCamera() {
  Serial.printf("camera: %d failed or slow grabs in a row, restarting camera\n", cameraFails);
  cameraFails = 0;
  esp_camera_deinit();
  if (!initCamera()) Serial.println("camera: restart failed");
  nextFrameUs = 0;
}

static void streamFrame() {
  const int64_t now = nowUs();
  const int64_t interval = 1000000LL / cfg.fpsTarget;
  if (nextFrameUs == 0) nextFrameUs = now;
  if (now < nextFrameUs) return;
  // Latest frame wins: if we fell behind by whole intervals, those frames were skipped, not queued.
  const int64_t late = (now - nextFrameUs) / interval;
  if (late > 0) framesDropped += late;
  nextFrameUs += (late + 1) * interval;

  const int64_t g0 = nowUs();
  camera_fb_t *fb = esp_camera_fb_get();
  const int64_t getUs = nowUs() - g0;
  if (getUs > maxFbGetUs) maxFbGetUs = getUs;
  if (!fb || getUs > CAMERA_SLOW_US) Serial.printf("camera: grab %s after %lld ms\n", fb ? "slow" : "FAILED", getUs / 1000);
  cameraFails = (!fb || getUs > CAMERA_SLOW_US) ? cameraFails + 1 : 0;
  if (cameraFails >= CAMERA_FAIL_LIMIT) {
    if (fb) esp_camera_fb_return(fb);
    restartCamera();
    return;
  }
  if (!fb) {
    framesDropped++;
    return;
  }
  // Capture time = driver timestamp of the frame's first DMA buffer (esp_timer clock, since boot).
  int64_t tUs = (int64_t)fb->timestamp.tv_sec * 1000000LL + fb->timestamp.tv_usec;
  const int64_t after = nowUs();
  if (tUs <= 0 || tUs > after || after - tUs > 1000000) {  // not on our clock: fall back, and count it
    tUs = after;
    timestampFallbacks++;
  }
  uint8_t info[SG_FRAME_INFO_LEN];
  sg_encode_frame_info(info, fb->width, fb->height, SG_FORMAT_JPEG);
  const int64_t s0 = nowUs();
  if (send(SG_FRAME, tUs, info, sizeof info, fb->buf, fb->len)) framesSentWindow++;
  const int64_t sendUs = nowUs() - s0;
  if (sendUs > maxSendUs) maxSendUs = sendUs;
  stalledSends = sendUs > SEND_STALL_US ? stalledSends + 1 : 0;
  esp_camera_fb_return(fb);
}

void setup() {
  Serial.begin(115200);
  // USB serial must never block. With USB plugged in but no program reading the port, each
  // Serial write waited up to 2 s (20 x 100 ms, HWCDC.cpp), which stalled streaming to ~0.5 fps
  // and made reconnects fail (found 2026-12-11). Log lines are dropped instead.
  Serial.setTxTimeoutMs(0);
  pinMode(BOARD_POWER_ON_PIN, OUTPUT);  // camera power (EDL-003); needs ~1.5 s before init
  digitalWrite(BOARD_POWER_ON_PIN, HIGH);
  pinMode(IR_CUT_PIN, OUTPUT);
  digitalWrite(IR_CUT_PIN, LOW);
  const uint64_t mac = ESP.getEfuseMac();
  snprintf(deviceId, sizeof deviceId, "%02x%02x%02x%02x%02x%02x", (uint8_t)mac, (uint8_t)(mac >> 8),
           (uint8_t)(mac >> 16), (uint8_t)(mac >> 24), (uint8_t)(mac >> 32), (uint8_t)(mac >> 40));
  delay(2000);
  Serial.printf("SIGNA glasses %s, %s, id %s\n", FW_VERSION, BOARD_NAME, deviceId);
  const uint32_t c0 = millis();
  Serial.println("camera: init…");
  if (!initCamera()) {
    Serial.println("ERROR no camera; halting");
    while (true) delay(1000);
  }
  Serial.printf("camera: ok in %lu ms\n", (unsigned long)(millis() - c0));
  WiFi.mode(WIFI_STA);
  WiFi.setSleep(false);  // lower latency while streaming
  WiFi.setAutoReconnect(true);
  WiFi.onEvent([](WiFiEvent_t, WiFiEventInfo_t info) {
    // e.g. 15 = 4-way handshake timeout (usually a wrong password), 201 = network not found
    Serial.printf("wifi: disconnected, reason %u\n", info.wifi_sta_disconnected.reason);
  }, ARDUINO_EVENT_WIFI_STA_DISCONNECTED);
  WiFi.onEvent([](WiFiEvent_t, WiFiEventInfo_t info) {
    Serial.printf("wifi: associated (channel %u, auth %u), waiting for IP\n", info.wifi_sta_connected.channel,
                  info.wifi_sta_connected.authmode);
  }, ARDUINO_EVENT_WIFI_STA_CONNECTED);
  joinWifi();
}

void loop() {
  static int lastWifi = -1;
  const int wifi = WiFi.status();
  if (wifi != lastWifi) {
    Serial.printf("wifi: status %d%s%s\n", wifi, wifi == WL_CONNECTED ? " ip " : "",
                  wifi == WL_CONNECTED ? WiFi.localIP().toString().c_str() : "");
    lastWifi = wifi;
  }
  if (WiFi.status() != WL_CONNECTED) {
    if (ws.connected()) ws.close();
    if (millis() - wifiDownSinceMs > WIFI_RESCAN_MS) joinWifi(currentNetwork);
    delay(100);
    return;
  }
  wifiDownSinceMs = millis();
  if (!ws.connected()) {
    if ((int32_t)(millis() - nextConnectMs) >= 0) connectToApp();
    else delay(10);
    return;
  }
  ws.poll(onMessage);
  const uint32_t now = millis();
  if (now - lastRxMs > LINK_TIMEOUT_MS) {
    Serial.println("link: no message for 3 s, reconnecting");
    ws.close();
    nextConnectMs = millis() + BACKOFF_MS[0];
    return;
  }
  if (now - lastHeartbeatMs >= HEARTBEAT_MS) {
    send(SG_HEARTBEAT, nowUs());
    lastHeartbeatMs = now;
  }
  if (accepted && now - lastStatusMs >= cfg.statusIntervalMs) sendStatus();
  if (accepted && cfg.stream) streamFrame();
  else delay(5);
  if (stalledSends >= SEND_STALL_COUNT) {
    Serial.printf("link: %d frame sends over %lld ms in a row, reconnecting\n", stalledSends,
                  SEND_STALL_US / 1000);
    stalledSends = 0;
    ws.close();
    nextConnectMs = millis() + BACKOFF_MS[0];
  }
}
