#include "ws_client.h"

#include <esp_random.h>
#include <mbedtls/base64.h>
#include <mbedtls/sha1.h>

static const char *WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

bool WsClient::connect(const IPAddress &host, uint16_t port, const char *path, uint32_t timeoutMs) {
  close();
  if (!tcp_.connect(host, port, (int32_t)timeoutMs)) {
    Serial.printf("ws: tcp connect to %s:%u failed\n", host.toString().c_str(), port);
    return false;
  }
  tcp_.setNoDelay(true);

  uint8_t nonce[16];
  esp_fill_random(nonce, sizeof nonce);
  unsigned char key[32];
  size_t keyLen = 0;
  mbedtls_base64_encode(key, sizeof key, &keyLen, nonce, sizeof nonce);
  key[keyLen] = 0;

  char req[256];
  int n = snprintf(req, sizeof req,
                   "GET %s HTTP/1.1\r\nHost: %s:%u\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                   "Sec-WebSocket-Key: %s\r\nSec-WebSocket-Version: 13\r\n\r\n",
                   path, host.toString().c_str(), port, key);
  if (!writeAll((const uint8_t *)req, n)) return false;

  // Read the response headers (until a blank line).
  char resp[512];
  size_t got = 0;
  const uint32_t start = millis();
  while (millis() - start < timeoutMs) {
    while (tcp_.available() && got < sizeof(resp) - 1) {
      resp[got++] = (char)tcp_.read();
      resp[got] = 0;
      if (got >= 4 && strcmp(resp + got - 4, "\r\n\r\n") == 0) goto headers_done;
    }
    if (!tcp_.connected()) break;
    delay(5);
  }
  Serial.println("ws: no upgrade response");
  tcp_.stop();
  return false;

headers_done:
  if (strncmp(resp, "HTTP/1.1 101", 12) != 0) {
    Serial.printf("ws: upgrade refused: %.40s\n", resp);
    tcp_.stop();
    return false;
  }
  // Check Sec-WebSocket-Accept = base64(sha1(key + GUID)).
  char concat[80];
  snprintf(concat, sizeof concat, "%s%s", key, WS_GUID);
  uint8_t sha[20];
  mbedtls_sha1((const unsigned char *)concat, strlen(concat), sha);
  unsigned char expect[32];
  size_t expectLen = 0;
  mbedtls_base64_encode(expect, sizeof expect, &expectLen, sha, sizeof sha);
  expect[expectLen] = 0;
  char *accept = strcasestr(resp, "Sec-WebSocket-Accept:");
  if (!accept) {
    Serial.println("ws: missing Sec-WebSocket-Accept");
    tcp_.stop();
    return false;
  }
  accept += strlen("Sec-WebSocket-Accept:");
  while (*accept == ' ') accept++;
  if (strncmp(accept, (const char *)expect, expectLen) != 0) {
    Serial.println("ws: bad Sec-WebSocket-Accept");
    tcp_.stop();
    return false;
  }
  rxLen_ = 0;
  open_ = true;
  return true;
}

void WsClient::close() {
  if (open_ && tcp_.connected()) {
    const uint8_t closeFrame[] = {0x88, 0x80, 0, 0, 0, 0};  // FIN|close, masked, empty, zero mask
    tcp_.write(closeFrame, sizeof closeFrame);
  }
  tcp_.stop();
  open_ = false;
  rxLen_ = 0;
}

bool WsClient::connected() { return open_ && tcp_.connected(); }

bool WsClient::writeAll(const uint8_t *p, size_t n) {
  const uint32_t t0 = millis();
  const size_t total = n;
  while (n > 0) {
    size_t w = tcp_.write(p, n);
    if (w == 0) {
      Serial.println("ws: write failed");
      tcp_.stop();
      open_ = false;
      return false;
    }
    p += w;
    n -= w;
  }
  const uint32_t took = millis() - t0;
  if (took > 500) Serial.printf("ws: write of %u bytes took %lu ms\n", (unsigned)total, (unsigned long)took);
  return true;
}

bool WsClient::sendFrame(uint8_t opcode, const uint8_t *const parts[], const size_t lens[], int count) {
  if (!connected()) return false;
  size_t total = 0;
  for (int i = 0; i < count; i++) total += lens[i];

  uint8_t hdr[14];
  size_t h = 0;
  hdr[h++] = 0x80 | opcode;  // FIN
  if (total < 126) {
    hdr[h++] = 0x80 | (uint8_t)total;
  } else if (total <= 0xFFFF) {
    hdr[h++] = 0x80 | 126;
    hdr[h++] = (uint8_t)(total >> 8);
    hdr[h++] = (uint8_t)total;
  } else {
    hdr[h++] = 0x80 | 127;
    for (int i = 7; i >= 0; i--) hdr[h++] = (uint8_t)((uint64_t)total >> (8 * i));
  }
  uint8_t mask[4];
  esp_fill_random(mask, 4);  // clients must mask (RFC 6455 §5.3)
  memcpy(hdr + h, mask, 4);
  h += 4;
  if (!writeAll(hdr, h)) return false;

  static uint8_t chunk[1436];
  size_t pos = 0, fill = 0;
  for (int i = 0; i < count; i++) {
    for (size_t j = 0; j < lens[i]; j++) {
      chunk[fill++] = parts[i][j] ^ mask[pos++ & 3];
      if (fill == sizeof chunk) {
        if (!writeAll(chunk, fill)) return false;
        fill = 0;
      }
    }
  }
  return fill == 0 || writeAll(chunk, fill);
}

bool WsClient::sendBinary(const uint8_t *a, size_t aLen, const uint8_t *b, size_t bLen, const uint8_t *c,
                          size_t cLen) {
  const uint8_t *parts[3] = {a, b, c};
  const size_t lens[3] = {aLen, bLen, cLen};
  return sendFrame(0x2, parts, lens, c ? 3 : (b ? 2 : 1));
}

void WsClient::poll(Handler handler) {
  if (!connected()) return;
  while (tcp_.available() && rxLen_ < RX_MAX) {
    int n = tcp_.read(rx_ + rxLen_, RX_MAX - rxLen_);
    if (n <= 0) break;
    rxLen_ += n;
  }
  // Parse as many complete frames as are buffered.
  while (rxLen_ >= 2) {
    const uint8_t b0 = rx_[0], b1 = rx_[1];
    const uint8_t opcode = b0 & 0x0F;
    const bool masked = b1 & 0x80;
    uint64_t len = b1 & 0x7F;
    size_t h = 2;
    if (len == 126) {
      if (rxLen_ < 4) return;
      len = ((uint16_t)rx_[2] << 8) | rx_[3];
      h = 4;
    } else if (len == 127) {
      if (rxLen_ < 10) return;
      len = 0;
      for (int i = 0; i < 8; i++) len = (len << 8) | rx_[2 + i];
      h = 10;
    }
    const size_t maskAt = h;
    if (masked) h += 4;
    if (len > RX_MAX - h) {
      Serial.printf("ws: incoming message too big (%llu bytes), closing\n", (unsigned long long)len);
      close();
      return;
    }
    if (rxLen_ < h + len) return;  // wait for the rest
    uint8_t *payload = rx_ + h;
    if (masked)
      for (size_t i = 0; i < len; i++) payload[i] ^= rx_[maskAt + (i & 3)];

    if (!(b0 & 0x80) || opcode == 0x0) {
      Serial.println("ws: fragmented message not supported, ignored");
    } else if (opcode == 0x2) {
      handler(payload, (size_t)len);
    } else if (opcode == 0x8) {
      Serial.println("ws: server closed");
      close();
      return;
    } else if (opcode == 0x9) {  // ping -> pong with same payload
      const uint8_t *parts[1] = {payload};
      const size_t lens[1] = {(size_t)len};
      sendFrame(0xA, parts, lens, 1);
    }  // text (0x1) and pong (0xA): ignored
    memmove(rx_, rx_ + h + len, rxLen_ - (h + len));
    rxLen_ -= h + len;
  }
}
