# EDL-004 — EP1 wristband: Seeed XIAO ESP32-C3 + MPU-6050

**Status:** Locked for EP1 (bench prototype only)
**Date:** 2026-12-04

## Decision
EP1 wristband = **Seeed Studio XIAO ESP32-C3** + **MPU-6050** IMU module + 500 mAh LiPo.

## Why
- Lowest cost (~₹870 for board + IMU)
- BLE 5 for the phone link
- Built-in LiPo charging on the XIAO
- Assembled in-house (soldering kit available)

## Wiring

| MPU-6050 | XIAO ESP32-C3 |
|---|---|
| VCC | 3V3 |
| GND | GND |
| SDA | D4 (GPIO6) |
| SCL | D5 (GPIO7) |

Battery → BAT+ / BAT− pads on the XIAO underside. **Check polarity with a multimeter before connecting.**

## Not representative of production
- MPU-6050 is a legacy part — breadboard only. Production IMU is an open decision (e.g. BMI270, LSM6DSO).
- Alternatives considered: XIAO nRF52840 Sense (out of stock), M5StickS3 (₹3,779 — too expensive for EP1).
