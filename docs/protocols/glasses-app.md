# Protocol — Glasses ↔ Android app

**Protocol version:** 1 (draft)
**Status:** Draft for EP1 — change only through a task doc, and update firmware and app together
**Applies to:** EP1 glasses board (LilyGO T-SIMCAM, ESP32-S3) and the Android app

---

## 1. Network setup (EP1)

- The **phone runs a Wi-Fi hotspot**. The glasses join it (SSID/password stored on the glasses, set at flash time for EP1).
- The **app is the server**, the **glasses are the client**.
- The glasses connect to their **default gateway IP** (the phone) on **TCP port 8765**. No discovery needed.
- The phone keeps its mobile data connection for internet.

> Open for later: provisioning without reflashing (BLE setup), pairing key, ESP32 soft-AP mode.

## 2. Transport

- One **WebSocket** connection (`ws://<gateway>:8765/signa`), binary messages only.
- EP1 choice for simplicity. If measured latency/jitter is poor, a UDP frame path may be added in a later protocol version.

## 3. Message format

Every message = **16-byte header** + payload. All integers **little-endian**.

| Offset | Size | Field | Notes |
|---|---|---|---|
| 0 | 2 | `magic` | `0x53 0x47` ("SG") |
| 2 | 1 | `version` | protocol version, `1` |
| 3 | 1 | `type` | see §4 |
| 4 | 4 | `seq` | per-sender counter, wraps |
| 8 | 8 | `t_us` | sender's monotonic clock, microseconds (for frames: **capture** time) |

Payload length is implied by the WebSocket message length.

## 4. Message types

| Type | Name | Direction | Payload |
|---|---|---|---|
| `0x01` | HELLO | glasses → app | JSON: `device_id`, `fw_version`, `protocol_version`, `board`, `capabilities` (e.g. `["camera","mic"]`) |
| `0x02` | HELLO_ACK | app → glasses | JSON: `accepted` (bool), `reason`, `app_version` |
| `0x10` | FRAME | glasses → app | `width` u16, `height` u16, `format` u8 (`1` = JPEG), then image bytes |
| `0x20` | HEARTBEAT | both | empty |
| `0x21` | STATUS | glasses → app | JSON: `battery_mv`, `battery_pct`, `charging`, `rssi_dbm`, `fps_actual`, `frames_dropped`, `heap_free`, `psram_free`, `temp_c` (if available) |
| `0x30` | CONFIG | app → glasses | JSON: `stream` (bool), `resolution` (`"QVGA"`, `"VGA"`, `"SVGA"`), `fps_target`, `jpeg_quality` (0–63, lower = better), `status_interval_ms` |
| `0x31` | CONFIG_ACK | glasses → app | JSON: config actually applied |
| `0x40` | TIME_SYNC_REQ | app → glasses | `app_t_us` u64 |
| `0x41` | TIME_SYNC_RESP | glasses → app | `app_t_us` u64 (echoed), `dev_t_us` u64 |
| `0x50` | HUD_FRAME | app → glasses | **Reserved for phase 2.** 64×32 1-bit bitmap, 256 bytes, row-major, MSB first |
| `0x7F` | ERROR | both | JSON: `code`, `message` |

Unknown types are ignored (logged), not fatal.

## 5. Connection lifecycle

1. Glasses join hotspot → open WebSocket → send `HELLO`.
2. App replies `HELLO_ACK`. If `version` major differs, app rejects with reason and closes.
3. App sends `CONFIG` (`stream: true`, defaults below). Glasses reply `CONFIG_ACK`.
4. App runs time sync (§6), then frames flow.
5. Heartbeat both ways every **1 s**. No message received for **3 s** → connection considered lost.
6. Glasses reconnect with backoff **0.5, 1, 2, 4, 5, 5… s**.

## 6. Time synchronization

Needed so frames (and later IMU samples) can be aligned on one timeline.

- App sends `TIME_SYNC_REQ` with its time `t0`; glasses reply with `t0` and their time `t1`; app receives at `t2`.
- `rtt = t2 − t0`; `offset = t1 − (t0 + rtt/2)`.
- Do 8 exchanges at connect, keep the offset from the **lowest-RTT** sample; repeat every **5 s** and track drift.
- App converts every frame's `t_us` to app time using the current offset.

## 7. Frame streaming rules

- Defaults: **VGA 640×480, JPEG quality 12, target 15 fps.**
- **Latest frame wins.** If the previous frame is still being sent, the glasses drop the new one (count it in `frames_dropped`). Never queue frames.
- `t_us` on FRAME is taken at **capture**, not at send.
- App decodes on a background thread and drops frames it can't process in time; perception always works on the newest frame.

## 8. Measurements this protocol must support (M4)

- Capture → app-received latency (via time sync).
- Actual fps and drop count per resolution/quality.
- Battery voltage over time while streaming vs idle.

## 9. Security (EP1)

- Protected only by the hotspot's WPA2 password.
- Not acceptable beyond EP1 — pairing and encryption are an open decision.

## 10. Implementation notes

- Header encode/decode lives in `protocol/` with matching C (firmware) and Kotlin (app) implementations and **tests on both sides** using shared test vectors.
- Any change to this document bumps `version` and updates firmware + app in the same change.
