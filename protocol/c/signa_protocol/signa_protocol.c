#include "signa_protocol.h"

// Explicit byte order: little-endian on the wire regardless of the host (spec §3).
static void put_u16(uint8_t *p, uint16_t v) {
  p[0] = (uint8_t)v;
  p[1] = (uint8_t)(v >> 8);
}
static void put_u32(uint8_t *p, uint32_t v) {
  for (int i = 0; i < 4; i++) p[i] = (uint8_t)(v >> (8 * i));
}
static void put_u64(uint8_t *p, uint64_t v) {
  for (int i = 0; i < 8; i++) p[i] = (uint8_t)(v >> (8 * i));
}
static uint16_t get_u16(const uint8_t *p) { return (uint16_t)(p[0] | (p[1] << 8)); }
static uint32_t get_u32(const uint8_t *p) {
  uint32_t v = 0;
  for (int i = 3; i >= 0; i--) v = (v << 8) | p[i];
  return v;
}
static uint64_t get_u64(const uint8_t *p) {
  uint64_t v = 0;
  for (int i = 7; i >= 0; i--) v = (v << 8) | p[i];
  return v;
}

size_t sg_encode_header(uint8_t *out, uint8_t type, uint32_t seq, uint64_t t_us) {
  out[0] = 'S';
  out[1] = 'G';
  out[2] = SG_VERSION;
  out[3] = type;
  put_u32(out + 4, seq);
  put_u64(out + 8, t_us);
  return SG_HEADER_LEN;
}

sg_result sg_decode_header(const uint8_t *msg, size_t len, sg_header *out) {
  if (len < SG_HEADER_LEN) return SG_ERR_SHORT;
  if (msg[0] != 'S' || msg[1] != 'G') return SG_ERR_MAGIC;
  if (msg[2] != SG_VERSION) return SG_ERR_VERSION;
  out->version = msg[2];
  out->type = msg[3];
  out->seq = get_u32(msg + 4);
  out->t_us = get_u64(msg + 8);
  out->payload = msg + SG_HEADER_LEN;
  out->payload_len = len - SG_HEADER_LEN;
  return SG_OK;
}

size_t sg_encode_frame_info(uint8_t *out, uint16_t width, uint16_t height, uint8_t format) {
  put_u16(out, width);
  put_u16(out + 2, height);
  out[4] = format;
  return SG_FRAME_INFO_LEN;
}

sg_result sg_decode_frame_info(const uint8_t *payload, size_t len, sg_frame_info *out) {
  if (len < SG_FRAME_INFO_LEN) return SG_ERR_SHORT;
  out->width = get_u16(payload);
  out->height = get_u16(payload + 2);
  out->format = payload[4];
  out->image = payload + SG_FRAME_INFO_LEN;
  out->image_len = len - SG_FRAME_INFO_LEN;
  return SG_OK;
}

size_t sg_encode_time_sync_req(uint8_t *out, uint64_t app_t_us) {
  put_u64(out, app_t_us);
  return SG_TIME_SYNC_REQ_LEN;
}

sg_result sg_decode_time_sync_req(const uint8_t *payload, size_t len, uint64_t *app_t_us) {
  if (len < SG_TIME_SYNC_REQ_LEN) return SG_ERR_SHORT;
  *app_t_us = get_u64(payload);
  return SG_OK;
}

size_t sg_encode_time_sync_resp(uint8_t *out, uint64_t app_t_us, uint64_t dev_t_us) {
  put_u64(out, app_t_us);
  put_u64(out + 8, dev_t_us);
  return SG_TIME_SYNC_RESP_LEN;
}

sg_result sg_decode_time_sync_resp(const uint8_t *payload, size_t len, uint64_t *app_t_us, uint64_t *dev_t_us) {
  if (len < SG_TIME_SYNC_RESP_LEN) return SG_ERR_SHORT;
  *app_t_us = get_u64(payload);
  *dev_t_us = get_u64(payload + 8);
  return SG_OK;
}
