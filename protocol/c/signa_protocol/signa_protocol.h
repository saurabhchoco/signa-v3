// SIGNĀ glasses <-> app protocol v1: message header and binary payloads.
// Spec: docs/protocols/glasses-app.md. Kotlin twin: protocol/kotlin/com/signa/protocol/Protocol.kt.
// Tests on both sides use protocol/test-vectors/v1.txt.
// Plain C, no allocation, no Arduino dependencies (also builds on the host for tests).
#pragma once

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define SG_VERSION 1
#define SG_HEADER_LEN 16
#define SG_FRAME_INFO_LEN 5
#define SG_TIME_SYNC_REQ_LEN 8
#define SG_TIME_SYNC_RESP_LEN 16

enum sg_type {
  SG_HELLO = 0x01,
  SG_HELLO_ACK = 0x02,
  SG_FRAME = 0x10,
  SG_HEARTBEAT = 0x20,
  SG_STATUS = 0x21,
  SG_CONFIG = 0x30,
  SG_CONFIG_ACK = 0x31,
  SG_TIME_SYNC_REQ = 0x40,
  SG_TIME_SYNC_RESP = 0x41,
  SG_HUD_FRAME = 0x50,  // reserved, phase 2
  SG_ERROR = 0x7F,
};

enum sg_format { SG_FORMAT_JPEG = 1 };

typedef enum {
  SG_OK = 0,
  SG_ERR_SHORT = -1,    // fewer bytes than the fixed part needs
  SG_ERR_MAGIC = -2,    // not "SG"
  SG_ERR_VERSION = -3,  // version != SG_VERSION
} sg_result;

typedef struct {
  uint8_t version;
  uint8_t type;  // may be a type this build doesn't know: ignore it, don't fail (spec §4)
  uint32_t seq;
  uint64_t t_us;
  const uint8_t *payload;  // points into the decoded buffer
  size_t payload_len;
} sg_header;

typedef struct {
  uint16_t width;
  uint16_t height;
  uint8_t format;
  const uint8_t *image;
  size_t image_len;
} sg_frame_info;

// Writes SG_HEADER_LEN bytes to out. Returns SG_HEADER_LEN.
size_t sg_encode_header(uint8_t *out, uint8_t type, uint32_t seq, uint64_t t_us);
sg_result sg_decode_header(const uint8_t *msg, size_t len, sg_header *out);

// FRAME payload prefix (width, height, format). The image bytes follow it.
size_t sg_encode_frame_info(uint8_t *out, uint16_t width, uint16_t height, uint8_t format);
sg_result sg_decode_frame_info(const uint8_t *payload, size_t len, sg_frame_info *out);

size_t sg_encode_time_sync_req(uint8_t *out, uint64_t app_t_us);
sg_result sg_decode_time_sync_req(const uint8_t *payload, size_t len, uint64_t *app_t_us);
size_t sg_encode_time_sync_resp(uint8_t *out, uint64_t app_t_us, uint64_t dev_t_us);
sg_result sg_decode_time_sync_resp(const uint8_t *payload, size_t len, uint64_t *app_t_us, uint64_t *dev_t_us);

#ifdef __cplusplus
}
#endif
