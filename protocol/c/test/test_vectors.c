// Host-side test: checks signa_protocol.c against protocol/test-vectors/v1.txt.
// Run: protocol/c/test/run.sh   (plain cc, no PlatformIO needed)
#include <inttypes.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../signa_protocol/signa_protocol.h"

static int failures = 0, checks = 0;
#define CHECK(cond, name, what)                                   \
  do {                                                            \
    checks++;                                                     \
    if (!(cond)) {                                                \
      failures++;                                                 \
      fprintf(stderr, "FAIL %s: %s\n", name, what);               \
    }                                                             \
  } while (0)

static const char *field(char *line, const char *key, char *buf, size_t n) {
  char pat[32];
  snprintf(pat, sizeof(pat), " %s=", key);
  char tmp[4096];
  snprintf(tmp, sizeof(tmp), " %s", line);
  char *p = strstr(tmp, pat);
  if (!p) return NULL;
  p += strlen(pat);
  size_t i = 0;
  while (p[i] && p[i] != ' ' && p[i] != '\n' && i + 1 < n) { buf[i] = p[i]; i++; }
  buf[i] = 0;
  return buf;
}
static uint64_t num(char *line, const char *key) {
  char b[64];
  return field(line, key, b, sizeof b) ? strtoull(b, NULL, 10) : 0;
}
static size_t hex(char *line, const char *key, uint8_t *out) {
  char b[4096];
  if (!field(line, key, b, sizeof b) || strcmp(b, "-") == 0) return 0;
  size_t n = strlen(b) / 2;
  for (size_t i = 0; i < n; i++) sscanf(b + 2 * i, "%2hhx", &out[i]);
  return n;
}

int main(int argc, char **argv) {
  FILE *f = fopen(argc > 1 ? argv[1] : "protocol/test-vectors/v1.txt", "r");
  if (!f) { perror("vectors"); return 2; }
  char line[4096], kind[32], name[64], result[16];
  int vectors = 0;
  while (fgets(line, sizeof line, f)) {
    if (line[0] == '#' || line[0] == '\n') continue;
    vectors++;
    field(line, "kind", kind, sizeof kind);
    field(line, "name", name, sizeof name);
    uint8_t msg[2048], enc[2048], exp_payload[2048];
    size_t len = hex(line, "hex", msg);
    if (strcmp(kind, "header") == 0) {
      sg_header h;
      sg_result r = sg_decode_header(msg, len, &h);
      field(line, "result", result, sizeof result);
      if (strcmp(result, "ok") != 0) {
        sg_result want = strcmp(result, "short") == 0 ? SG_ERR_SHORT : strcmp(result, "magic") == 0 ? SG_ERR_MAGIC : SG_ERR_VERSION;
        CHECK(r == want, name, "expected decode error");
        continue;
      }
      CHECK(r == SG_OK, name, "decode failed");
      CHECK(h.type == num(line, "type"), name, "type");
      CHECK(h.seq == num(line, "seq"), name, "seq");
      CHECK(h.t_us == num(line, "t_us"), name, "t_us");
      size_t plen = hex(line, "payload", exp_payload);
      CHECK(h.payload_len == plen && memcmp(h.payload, exp_payload, plen) == 0, name, "payload");
      size_t n = sg_encode_header(enc, h.type, h.seq, h.t_us);
      memcpy(enc + n, exp_payload, plen);
      CHECK(n + plen == len && memcmp(enc, msg, len) == 0, name, "encode round trip");
    } else if (strcmp(kind, "frame_info") == 0) {
      sg_frame_info fi;
      CHECK(sg_decode_frame_info(msg, len, &fi) == SG_OK, name, "decode");
      CHECK(fi.width == num(line, "width") && fi.height == num(line, "height") && fi.format == num(line, "format"), name, "fields");
      size_t ilen = hex(line, "image", exp_payload);
      CHECK(fi.image_len == ilen && memcmp(fi.image, exp_payload, ilen) == 0, name, "image");
      CHECK(sg_encode_frame_info(enc, fi.width, fi.height, fi.format) == SG_FRAME_INFO_LEN && memcmp(enc, msg, SG_FRAME_INFO_LEN) == 0, name, "encode");
      CHECK(sg_decode_frame_info(msg, SG_FRAME_INFO_LEN - 1, &fi) == SG_ERR_SHORT, name, "short");
    } else if (strcmp(kind, "time_sync_req") == 0) {
      uint64_t a;
      CHECK(sg_decode_time_sync_req(msg, len, &a) == SG_OK && a == num(line, "app_t_us"), name, "decode");
      CHECK(sg_encode_time_sync_req(enc, a) == len && memcmp(enc, msg, len) == 0, name, "encode");
      CHECK(sg_decode_time_sync_req(msg, len - 1, &a) == SG_ERR_SHORT, name, "short");
    } else if (strcmp(kind, "time_sync_resp") == 0) {
      uint64_t a, d;
      CHECK(sg_decode_time_sync_resp(msg, len, &a, &d) == SG_OK && a == num(line, "app_t_us") && d == num(line, "dev_t_us"), name, "decode");
      CHECK(sg_encode_time_sync_resp(enc, a, d) == len && memcmp(enc, msg, len) == 0, name, "encode");
      CHECK(sg_decode_time_sync_resp(msg, len - 1, &a, &d) == SG_ERR_SHORT, name, "short");
    } else {
      CHECK(0, name, "unknown vector kind");
    }
  }
  fclose(f);
  CHECK(vectors >= 12, "file", "too few vectors");
  printf("%d vectors, %d checks, %d failures\n", vectors, checks, failures);
  return failures ? 1 : 0;
}
