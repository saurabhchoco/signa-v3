# EDL-003 — EP1 glasses board: LilyGO T-SIMCAM (ESP32-S3)

**Status:** Locked for EP1 (bench prototype only), revision 2
**Date:** 2026-12-04 (rev 2: 2026-12-10)

## Revision history
- **Rev 1 (2026-12-04):** pin map from LilyGO's pin diagram, unverified.
- **Rev 2 (2026-12-10):** reopened by the user. Pin map corrected against LilyGO's official `config.h` (repo `Xinyuan-LilyGO/T-SimCam`, commit `e6c939b83129738749aa74809b8500c4e6f28915`). Fixes: camera reset is not connected (GPIO 18 is the IR-cut filter); Y4 = GPIO 8 and Y2 = GPIO 11 (rev 1 had them swapped). Added: board revisions, IR-cut, battery ADC, BOOT button. Board received 2026-12-10; factory self-test boots over USB-C.

## Decision
Use the **LilyGO T-SIMCAM (H574)** as the EP1 glasses board.

## Why
- ESP32-S3R8: 8 MB PSRAM, 16 MB flash — enough for camera frame buffers
- OV2640 on a ribbon connector (wide-angle lens can be swapped in for testing)
- Battery connector (JST PH 2.0) and USB-C
- Microphone on board (lets us test glasses-side speech capture): I2S on V1.3, PDM on V1.4
- No soldering needed for EP1

## Not representative of production
- Larger than a temple PCB; most cost is the unused mPCIe/SIM slot
- Differs from EDL-001 (ESP32-S3-WROOM-1-N16R8). Do not carry its pin map into the custom PCB.
- Battery charging is assumed but **not yet confirmed** — verify on first use.

## Board revisions
LilyGO ships **V1.3** and **V1.4**. LilyGO builds them with `-DT_SIMCAM_BOARD_VERSION=13` / `14`. The known difference is the microphone (V1.3 I2S, V1.4 PDM). Our board appears to be **V1.3** from a photo of the silkscreen; confirm on the board (task M2.0).

## Pin map (source: LilyGO official `examples/*/config.h`, commit `e6c939b`; same on V1.3 and V1.4 unless noted)

**Camera (OV2640)**

| Signal | GPIO |
|---|---|
| CAM_PWDN | not connected |
| CAM_RESET | not connected |
| CAM_XCLK | 14 |
| CAM_SIOD (SDA) | 4 |
| CAM_SIOC (SCL) | 5 |
| CAM_Y9 | 15 |
| CAM_Y8 | 16 |
| CAM_Y7 | 17 |
| CAM_Y6 | 12 |
| CAM_Y5 | 10 |
| CAM_Y4 | 8 |
| CAM_Y3 | 9 |
| CAM_Y2 | 11 |
| CAM_VSYNC | 6 |
| CAM_HREF | 7 |
| CAM_PCLK | 13 |
| IR_CUT (IR filter switch) | 18 |

**Microphone**

| Signal | V1.3 (I2S) | V1.4 (PDM) |
|---|---|---|
| MIC_DATA | 2 | 2 |
| MIC_SCK / BCLK | 41 | — |
| MIC_WS / PDM CLK | 42 | 42 |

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
| BATTERY_ADC | 3 |
| USER_BUTTON (BOOT) | 0 |
| Serial RX / TX | 44 / 43 |
| mPCIe PWR KEY / TX / RX / STATUS | 48 / 45 / 46 / 21 (unused) |
| Header pins | 31, 46, 45, 21 (shared with mPCIe — check before use) |

Antenna: built-in by default; external selectable on board.
