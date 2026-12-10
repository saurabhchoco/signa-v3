// LilyGO T-SIMCAM pin map (EDL-003 rev 2).
// Source: Xinyuan-LilyGO/T-SimCam @ e6c939b, examples/*/config.h. Same on V1.3 and V1.4
// except the microphone. Do not carry this map into the custom PCB (EDL-003).
#pragma once

#ifndef T_SIMCAM_BOARD_VERSION
#error "Set -DT_SIMCAM_BOARD_VERSION=13 or 14 in platformio.ini"
#endif

#if T_SIMCAM_BOARD_VERSION == 13
#define BOARD_NAME "T-SimCam V1.3"
#elif T_SIMCAM_BOARD_VERSION == 14
#define BOARD_NAME "T-SimCam V1.4"
#else
#error "T_SIMCAM_BOARD_VERSION must be 13 or 14"
#endif

// Camera (OV2640 expected). -1 = not connected.
#define CAM_PIN_PWDN   -1
#define CAM_PIN_RESET  -1
#define CAM_PIN_XCLK   14
#define CAM_PIN_SIOD    4
#define CAM_PIN_SIOC    5
#define CAM_PIN_Y9     15
#define CAM_PIN_Y8     16
#define CAM_PIN_Y7     17
#define CAM_PIN_Y6     12
#define CAM_PIN_Y5     10
#define CAM_PIN_Y4      8
#define CAM_PIN_Y3      9
#define CAM_PIN_Y2     11
#define CAM_PIN_VSYNC   6
#define CAM_PIN_HREF    7
#define CAM_PIN_PCLK   13

// IR-cut filter switch. Which level means "day" is not yet confirmed (task M2.0 §4.2.3).
#define IR_CUT_PIN     18

// Must be driven HIGH to power the camera (LilyGO MinimalCameraExample); wait ~1.5 s before init.
#define BOARD_POWER_ON_PIN 1
#define BATTERY_ADC_PIN    3
#define USER_BUTTON_PIN    0
