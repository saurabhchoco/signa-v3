// Debug tool: live camera preview over HTTP (MJPEG), for looking at the glasses camera in a browser.
// NOT the SIGNĀ glasses↔app protocol (docs/protocols/glasses-app.md, task M2.1). No AI (rule 1).
//
//   http://<board-ip>/        page with the live image
//   http://<board-ip>/stream  raw MJPEG stream
//   http://<board-ip>/status  JSON: battery_mv, uptime_s, rssi_dbm, frames_sent
//
// Prints the board's URL and the streaming frame rate to serial every 5 s.
// Status: UNTESTED until run on the board (AGENTS.md §8.6).

#include <Arduino.h>
#include <WiFi.h>
#include <esp_camera.h>
#include <esp_http_server.h>
#include <esp_timer.h>
#include <lwip/sockets.h>

#include "battery.h"
#include "board_pins.h"

#if !__has_include("secrets.h")
#error "preview needs include/secrets.h (copy secrets.example.h and fill in the hotspot details)"
#endif
#include "secrets.h"

static const char *BOUNDARY = "signaframe";  // must match CONTENT_TYPE in streamHandler
static volatile uint32_t framesSent = 0;
static volatile uint64_t bytesSent = 0;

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
  c.frame_size = FRAMESIZE_VGA;
  c.jpeg_quality = 12;
  c.fb_count = 2;
  c.fb_location = CAMERA_FB_IN_PSRAM;
  c.grab_mode = CAMERA_GRAB_LATEST;
  esp_err_t err = esp_camera_init(&c);
  if (err != ESP_OK) {
    Serial.printf("ERROR camera init failed: 0x%x (%s)\n", err, esp_err_to_name(err));
    return false;
  }
  return true;
}

static void logRequest(httpd_req_t *req) {
  int fd = httpd_req_to_sockfd(req);
  struct sockaddr_in6 addr = {};
  socklen_t len = sizeof(addr);
  char ip[48] = "?";
  if (getpeername(fd, (struct sockaddr *)&addr, &len) == 0) {
    if (addr.sin6_family == AF_INET6) {
      inet_ntop(AF_INET, &addr.sin6_addr.un.u32_addr[3], ip, sizeof(ip));  // IPv4-mapped
    } else {
      inet_ntop(AF_INET, &((struct sockaddr_in *)&addr)->sin_addr, ip, sizeof(ip));
    }
  }
  Serial.printf("preview: request %s from %s\n", req->uri, ip);
}

static esp_err_t indexHandler(httpd_req_t *req) {
  logRequest(req);
  static const char page[] =
      "<!doctype html><html><head><meta name=viewport content='width=device-width,initial-scale=1'>"
      "<title>SIGNA glasses preview</title><style>body{margin:0;background:#111;color:#ccc;"
      "font-family:sans-serif;text-align:center}img{width:100%;max-width:960px}</style></head>"
      "<body><p>SIGNA glasses camera preview (debug)</p><img src='/stream'></body></html>";
  httpd_resp_set_type(req, "text/html");
  return httpd_resp_send(req, page, HTTPD_RESP_USE_STRLEN);
}

static esp_err_t streamHandler(httpd_req_t *req) {
  // httpd keeps only a pointer to the content type until headers are sent, so it must not live in
  // the per-frame buffer below (that bug sent an empty Content-Type).
  static const char *CONTENT_TYPE = "multipart/x-mixed-replace;boundary=signaframe";
  char header[96];
  httpd_resp_set_type(req, CONTENT_TYPE);
  httpd_resp_set_hdr(req, "Cache-Control", "no-store");
  logRequest(req);
  while (true) {
    camera_fb_t *fb = esp_camera_fb_get();
    if (!fb) {
      Serial.println("preview: frame capture failed");
      continue;
    }
    int n = snprintf(header, sizeof(header), "\r\n--%s\r\nContent-Type: image/jpeg\r\nContent-Length: %u\r\n\r\n",
                     BOUNDARY, (unsigned)fb->len);
    esp_err_t err = httpd_resp_send_chunk(req, header, n);
    if (err == ESP_OK) err = httpd_resp_send_chunk(req, (const char *)fb->buf, fb->len);
    if (err == ESP_OK) {
      framesSent = framesSent + 1;
      bytesSent = bytesSent + fb->len;
    }
    esp_camera_fb_return(fb);
    if (err != ESP_OK) break;  // browser closed the page
  }
  Serial.println("preview: client disconnected");
  return ESP_OK;
}

// Debug status as JSON, so the battery can be read over Wi-Fi with USB unplugged.
static esp_err_t statusHandler(httpd_req_t *req) {
  char body[160];
  snprintf(body, sizeof(body), "{\"battery_mv\":%lu,\"uptime_s\":%lu,\"rssi_dbm\":%d,\"frames_sent\":%lu}",
           (unsigned long)readBatteryMillivolts(), (unsigned long)(millis() / 1000), WiFi.RSSI(),
           (unsigned long)framesSent);
  httpd_resp_set_type(req, "application/json");
  return httpd_resp_send(req, body, HTTPD_RESP_USE_STRLEN);
}

static void startServer() {
  httpd_config_t cfg = HTTPD_DEFAULT_CONFIG();
  cfg.max_open_sockets = 4;
  cfg.lru_purge_enable = true;
  httpd_handle_t server = nullptr;
  if (httpd_start(&server, &cfg) != ESP_OK) {
    Serial.println("ERROR http server failed to start");
    return;
  }
  httpd_uri_t index = {.uri = "/", .method = HTTP_GET, .handler = indexHandler, .user_ctx = nullptr};
  httpd_uri_t stream = {.uri = "/stream", .method = HTTP_GET, .handler = streamHandler, .user_ctx = nullptr};
  httpd_register_uri_handler(server, &index);
  httpd_register_uri_handler(server, &stream);
  httpd_uri_t status = {.uri = "/status", .method = HTTP_GET, .handler = statusHandler, .user_ctx = nullptr};
  httpd_register_uri_handler(server, &status);
}

void setup() {
  Serial.begin(115200);
  Serial.setTxTimeoutMs(0);  // never block on USB serial when nothing reads the port (see glasses/main.cpp)
  pinMode(BOARD_POWER_ON_PIN, OUTPUT);  // camera power (EDL-003)
  digitalWrite(BOARD_POWER_ON_PIN, HIGH);
  pinMode(IR_CUT_PIN, OUTPUT);
  digitalWrite(IR_CUT_PIN, LOW);
  delay(2000);
  if (!initCamera()) return;

  WiFi.mode(WIFI_STA);
  WiFi.setSleep(false);  // lower latency while streaming
  WiFi.begin(WIFI_SSID, WIFI_PASSWORD);
  Serial.printf("preview: joining \"%s\"", WIFI_SSID);
  while (WiFi.status() != WL_CONNECTED) {
    delay(250);
    Serial.print('.');
  }
  Serial.println();
  startServer();
}

void loop() {
  static uint32_t lastFrames = 0;
  static uint64_t lastBytes = 0;
  static int64_t lastUs = esp_timer_get_time();
  delay(5000);
  const int64_t now = esp_timer_get_time();
  const uint32_t f = framesSent;
  const uint64_t b = bytesSent;
  const double secs = (now - lastUs) / 1e6;
  Serial.printf("RESULT preview url=http://%s/ battery_mv=%lu rssi_dbm=%d stream_fps=%.1f kbps=%.0f\n",
                WiFi.localIP().toString().c_str(), (unsigned long)readBatteryMillivolts(), WiFi.RSSI(), (f - lastFrames) / secs,
                (b - lastBytes) * 8 / 1000.0 / secs);
  lastFrames = f;
  lastBytes = b;
  lastUs = now;
}
