// Copy to secrets.h (which git ignores) and fill in your phone hotspot's details.
// Never commit secrets.h (AGENTS.md §7).
#pragma once
#define WIFI_SSID     "your-hotspot-name"
#define WIFI_PASSWORD "your-hotspot-password"

// Optional, debug only (task M2.1 §3 option B): connect to this IP instead of the hotspot gateway,
// e.g. a Mac running the app in the emulator. Leave commented out for the normal phone setup.
// #define APP_HOST "192.168.43.10"

// Optional second and third known networks (glasses firmware only). At start, and after Wi-Fi has
// been down for 30 s, the glasses scan and join the strongest known network. APP_HOST_2 works like APP_HOST.
// #define WIFI_SSID_2     "second-network"
// #define WIFI_PASSWORD_2 "second-password"
// #define APP_HOST_2      "10.0.0.20"
// #define WIFI_SSID_3     "third-network"
// #define WIFI_PASSWORD_3 "third-password"
// #define APP_HOST_3      "10.0.0.30"
// #define WIFI_SSID_4     "fourth-network"
// #define WIFI_PASSWORD_4 "fourth-password"
// #define APP_HOST_4      "10.0.0.40"
// _5 and _6 work the same way (up to six networks).
// The ESP32-S3 has 2.4 GHz Wi-Fi only: a 5 GHz-only network is never found by the scan.
