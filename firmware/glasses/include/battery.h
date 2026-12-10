// Battery voltage on BATTERY_ADC_PIN (EDL-003). Measurement only.
// Method copied from LilyGO's Factory example (T-SimCam @ e6c939b): 11 dB attenuation,
// average of 16 calibrated readings, x2 for the on-board resistor divider.
// The divider ratio and ADC accuracy have NOT been checked against a multimeter.
#pragma once
#include <Arduino.h>
#include "board_pins.h"

inline uint32_t readBatteryMillivolts() {
  static bool configured = false;
  if (!configured) {
    pinMode(BATTERY_ADC_PIN, INPUT);
    analogSetPinAttenuation(BATTERY_ADC_PIN, ADC_11db);
    configured = true;
  }
  uint32_t sum = 0;
  for (int i = 0; i < 16; i++) sum += analogReadMilliVolts(BATTERY_ADC_PIN);
  return (sum / 16) * 2;
}
