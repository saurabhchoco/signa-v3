# EDL-003 — EP1 glasses board: LilyGO T-SIMCAM (ESP32-S3)

**Status:** Locked for EP1 (bench prototype only)
**Date:** 2026-12-04

## Decision
Use the **LilyGO T-SIMCAM (H574)** as the EP1 glasses board.

## Why
- ESP32-S3R8: 8 MB PSRAM, 16 MB flash — enough for camera frame buffers
- OV2640 on a ribbon connector (wide-angle lens can be swapped in for testing)
- Battery connector (JST PH 2.0) and USB-C
- I2S microphone on board (lets us test glasses-side speech capture)
- No soldering needed for EP1

## Not representative of production
- Larger than a temple PCB; most cost is the unused mPCIe/SIM slot
- Differs from EDL-001 (ESP32-S3-WROOM-1-N16R8). Do not carry its pin map into the custom PCB.
- Battery charging is assumed but **not yet confirmed** — verify on first use.

## Pin map (from LilyGO pin diagram — verify against LilyGO's official repo before relying on it)

**Camera (OV2640)**

| Signal | GPIO |
|---|---|
| CAM_PWDN | not connected |
| CAM_RESET | 18 |
| CAM_XCLK | 14 |
| CAM_SIOD (SDA) | 4 |
| CAM_SIOC (SCL) | 5 |
| CAM_Y9 | 15 |
| CAM_Y8 | 16 |
| CAM_Y7 | 17 |
| CAM_Y6 | 12 |
| CAM_Y5 | 10 |
| CAM_Y4 | 11 |
| CAM_Y3 | 9 |
| CAM_Y2 | 8 |
| CAM_VSYNC | 6 |
| CAM_HREF | 7 |
| CAM_PCLK | 13 |

**Microphone (I2S)**

| Signal | GPIO |
|---|---|
| MIC_WS | 42 |
| MIC_SCK | 41 |
| MIC_DATA | 2 |

**microSD (SPI)**

| Signal | GPIO |
|---|---|
| SD_MISO | 40 |
| SD_MOSI | 38 |
| SD_SCLK | 39 |
| SD_CS | 47 |

**Other**

| Signal | GPIO |
|---|---|
| POWER_ON | 1 |
| Serial RX / TX | 44 / 43 |
| mPCIe PWR / TX / RX / LED | 48 / 45 / 46 / 21 (unused) |
| Header pins | 31, 46, 45, 21 (shared with mPCIe — check before use) |

Antenna: built-in by default; external selectable on board.
