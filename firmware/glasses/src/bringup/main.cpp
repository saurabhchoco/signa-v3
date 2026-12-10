// Task M2.0: T-SIMCAM bring-up smoke test (docs/tasks/M2.0-glasses-board-bringup.md).
// Serial output only. No AI on the glasses (AGENTS.md rule 1).
//
// Runs once ~5 s after boot, then again whenever "r" is sent over serial.
// Send "i" to toggle the IR-cut pin, "j" to dump one JPEG as base64 (visual check). Lines starting with "RESULT " are machine-readable.
//
// Status: UNTESTED until run on the board (AGENTS.md §8.6).

#include <Arduino.h>
#include <WiFi.h>
#include <esp_camera.h>
#include <esp_timer.h>
#include <mbedtls/base64.h>

#include "battery.h"
#include "board_pins.h"

#if __has_include("secrets.h")
#include "secrets.h"
#define HAVE_WIFI_SECRETS 1
#else
#define HAVE_WIFI_SECRETS 0
#endif

static const char *FW_VERSION = "m2.0-bringup-0.1.2";
static const int CAPTURE_FRAMES = 100;
static const int WARMUP_FRAMES = 5;

static bool cameraReady = false;
static int irCutLevel = LOW;

static void printBanner() {
  Serial.println();
  Serial.println("=== SIGNA glasses bring-up ===");
  Serial.printf("RESULT fw_version=%s\n", FW_VERSION);
  Serial.printf("RESULT board=%s\n", BOARD_NAME);
  Serial.printf("RESULT chip=%s rev=%d cores=%d cpu_mhz=%lu\n", ESP.getChipModel(), ESP.getChipRevision(),
                ESP.getChipCores(), (unsigned long)ESP.getCpuFreqMHz());
  Serial.printf("RESULT flash_bytes=%lu\n", (unsigned long)ESP.getFlashChipSize());
  if (psramFound()) {
    Serial.printf("RESULT psram_bytes=%lu\n", (unsigned long)ESP.getPsramSize());
  } else {
    Serial.println("RESULT psram_bytes=0");
    Serial.println("ERROR PSRAM not found: camera frame buffers need PSRAM. Check board_build settings.");
  }
  const uint64_t mac = ESP.getEfuseMac();  // factory MAC, readable before Wi-Fi starts
  Serial.printf("RESULT battery_mv=%lu\n", (unsigned long)readBatteryMillivolts());
  Serial.printf("RESULT mac=%02x:%02x:%02x:%02x:%02x:%02x\n", (uint8_t)(mac), (uint8_t)(mac >> 8),
                (uint8_t)(mac >> 16), (uint8_t)(mac >> 24), (uint8_t)(mac >> 32), (uint8_t)(mac >> 40));
}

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
  c.frame_size = FRAMESIZE_VGA;  // 640x480, protocol §7 default
  c.jpeg_quality = 12;           // protocol §7 default (0-63, lower = better)
  c.fb_count = 2;
  c.fb_location = CAMERA_FB_IN_PSRAM;
  c.grab_mode = CAMERA_GRAB_LATEST;  // latest frame wins (protocol §7)

  esp_err_t err = esp_camera_init(&c);
  if (err != ESP_OK) {
    Serial.printf("ERROR camera init failed: 0x%x (%s)\n", err, esp_err_to_name(err));
    return false;
  }
  sensor_t *s = esp_camera_sensor_get();
  if (s == nullptr) {
    Serial.println("ERROR camera sensor not found after init");
    return false;
  }
  const char *name = s->id.PID == OV2640_PID ? "OV2640"
                   : s->id.PID == OV3660_PID ? "OV3660"
                   : s->id.PID == OV5640_PID ? "OV5640"
                                             : "unknown";
  Serial.printf("RESULT camera_pid=0x%04x sensor=%s\n", s->id.PID, name);
  return true;
}

static void captureTest(const char *label) {
  if (!cameraReady) {
    Serial.printf("SKIP capture_%s: camera not ready\n", label);
    return;
  }
  for (int i = 0; i < WARMUP_FRAMES; i++) {
    camera_fb_t *fb = esp_camera_fb_get();
    if (fb) esp_camera_fb_return(fb);
  }
  size_t minSize = SIZE_MAX, maxSize = 0;
  uint64_t total = 0;
  int ok = 0, failed = 0;
  uint16_t w = 0, h = 0;
  const int64_t t0 = esp_timer_get_time();  // monotonic microseconds
  for (int i = 0; i < CAPTURE_FRAMES; i++) {
    camera_fb_t *fb = esp_camera_fb_get();
    if (!fb) {
      failed++;
      continue;
    }
    ok++;
    w = fb->width;
    h = fb->height;
    total += fb->len;
    if (fb->len < minSize) minSize = fb->len;
    if (fb->len > maxSize) maxSize = fb->len;
    esp_camera_fb_return(fb);
  }
  const int64_t elapsedUs = esp_timer_get_time() - t0;
  const double fps = elapsedUs > 0 ? ok * 1e6 / (double)elapsedUs : 0;
  Serial.printf("RESULT capture_%s frames_ok=%d frames_failed=%d size=%ux%u fps=%.2f "
                "jpeg_bytes_min=%u avg=%u max=%u elapsed_ms=%lld\n",
                label, ok, failed, w, h, fps, ok ? (unsigned)minSize : 0, ok ? (unsigned)(total / ok) : 0,
                (unsigned)maxSize, (long long)(elapsedUs / 1000));
}

// Sends one JPEG over serial as base64 between markers, for a visual check without Wi-Fi.
static void dumpJpeg() {
  if (!cameraReady) {
    Serial.println("SKIP jpeg: camera not ready");
    return;
  }
  for (int i = 0; i < WARMUP_FRAMES; i++) {
    camera_fb_t *fb = esp_camera_fb_get();
    if (fb) esp_camera_fb_return(fb);
  }
  camera_fb_t *fb = esp_camera_fb_get();
  if (!fb) {
    Serial.println("ERROR jpeg: no frame");
    return;
  }
  Serial.printf("JPEG_BEGIN bytes=%u w=%u h=%u\n", (unsigned)fb->len, fb->width, fb->height);
  const size_t chunk = 48 * 3;  // multiple of 3: each chunk encodes independently
  unsigned char out[256];
  for (size_t off = 0; off < fb->len; off += chunk) {
    size_t n = fb->len - off < chunk ? fb->len - off : chunk;
    size_t olen = 0;
    mbedtls_base64_encode(out, sizeof(out), &olen, fb->buf + off, n);
    Serial.write(out, olen);
    Serial.write('\n');
  }
  Serial.println("JPEG_END");
  esp_camera_fb_return(fb);
}

static bool wifiTest() {
#if HAVE_WIFI_SECRETS
  Serial.printf("Wi-Fi: joining \"%s\"...\n", WIFI_SSID);
  WiFi.mode(WIFI_STA);
  WiFi.begin(WIFI_SSID, WIFI_PASSWORD);
  const uint32_t start = millis();
  while (WiFi.status() != WL_CONNECTED && millis() - start < 20000) delay(250);
  if (WiFi.status() != WL_CONNECTED) {
    Serial.printf("RESULT wifi=failed status=%d after_ms=%lu\n", WiFi.status(), (unsigned long)(millis() - start));
    return false;
  }
  Serial.printf("RESULT wifi=connected after_ms=%lu ip=%s gateway=%s\n", (unsigned long)(millis() - start),
                WiFi.localIP().toString().c_str(), WiFi.gatewayIP().toString().c_str());
  for (int i = 0; i < 15; i++) {  // 30 s
    Serial.printf("RESULT rssi_dbm=%d t_s=%d\n", WiFi.RSSI(), i * 2);
    delay(2000);
  }
  return true;
#else
  Serial.println("SKIP wifi: include/secrets.h not found (copy secrets.example.h and fill it in)");
  return false;
#endif
}

static void runAll() {
  printBanner();
  if (!cameraReady) cameraReady = initCamera();
  Serial.printf("RESULT ir_cut_pin=%d level=%d\n", IR_CUT_PIN, irCutLevel);
  captureTest("no_wifi");
  if (wifiTest()) {
    captureTest("wifi_on");
    WiFi.disconnect(true);
    WiFi.mode(WIFI_OFF);
  }
  Serial.println("=== done. Send 'r' to run again, 'i' to toggle IR-cut, 'j' for a JPEG ===");
}

void setup() {
  Serial.begin(115200);
  // The camera (and other peripherals) are only powered while POWER_ON is HIGH. LilyGO's own
  // camera example does this and waits 1.5 s before esp_camera_init().
  pinMode(BOARD_POWER_ON_PIN, OUTPUT);
  digitalWrite(BOARD_POWER_ON_PIN, HIGH);
  pinMode(IR_CUT_PIN, OUTPUT);
  digitalWrite(IR_CUT_PIN, irCutLevel);
  delay(5000);  // > 1.5 s power-up time for the camera; also lets the Mac reopen the USB serial port
  runAll();
}

void loop() {
  if (Serial.available()) {
    const int c = Serial.read();
    if (c == 'r') {
      runAll();
    } else if (c == 'j') {
      dumpJpeg();
    } else if (c == 'i') {
      irCutLevel = irCutLevel == LOW ? HIGH : LOW;
      digitalWrite(IR_CUT_PIN, irCutLevel);
      Serial.printf("RESULT ir_cut_pin=%d level=%d\n", IR_CUT_PIN, irCutLevel);
    }
  }
  delay(10);
}
