// Minimal WebSocket client (RFC 6455), binary messages only. Written for SIGNĀ protocol v1
// instead of adding a library: we need connect, masked binary send, and small binary receive.
// Not supported (not needed by protocol v1): TLS, extensions, fragmented messages, text payloads.
#pragma once

#include <Arduino.h>
#include <WiFi.h>

class WsClient {
 public:
  using Handler = void (*)(const uint8_t *data, size_t len);

  // Blocking connect + HTTP upgrade. Returns false (and logs why) on any failure.
  bool connect(const IPAddress &host, uint16_t port, const char *path, uint32_t timeoutMs);
  void close();
  bool connected();

  // Sends one binary message made of up to 3 parts, without copying them into one buffer.
  bool sendBinary(const uint8_t *a, size_t aLen, const uint8_t *b = nullptr, size_t bLen = 0,
                  const uint8_t *c = nullptr, size_t cLen = 0);

  // Reads whatever has arrived; calls handler once per complete binary message. Never blocks.
  void poll(Handler handler);

 private:
  bool writeAll(const uint8_t *p, size_t n);
  bool sendFrame(uint8_t opcode, const uint8_t *const parts[], const size_t lens[], int count);

  WiFiClient tcp_;
  bool open_ = false;
  static const size_t RX_MAX = 4096;  // app -> glasses messages are small JSON/binary
  uint8_t rx_[RX_MAX];
  size_t rxLen_ = 0;
};
