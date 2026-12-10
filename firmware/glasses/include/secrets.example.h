// Copy to secrets.h (which git ignores) and fill in your phone hotspot's details.
// Never commit secrets.h (AGENTS.md §7).
#pragma once
#define WIFI_SSID     "your-hotspot-name"
#define WIFI_PASSWORD "your-hotspot-password"

// Optional, debug only (task M2.1 §3 option B): connect to this IP instead of the hotspot gateway,
// e.g. a Mac running the app in the emulator. Leave commented out for the normal phone setup.
// #define APP_HOST "192.168.43.10"
