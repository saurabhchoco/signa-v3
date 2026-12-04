# EDL-005 — Android minSdk: 26 (Android 8.0)

**Status:** Locked (approved 2026-12-04)
**Date:** 2026-12-04
**Closes open decision:** "Android min SDK" (`AGENTS.md` §10)

## Decision
`minSdk = 26` (Android 8.0 Oreo).
`targetSdk = 37`, `compileSdk = 37.2` (set in `android/app/build.gradle.kts`, M1 §3.1). Compose 1.13 requires compileSdk ≥ 37.1; compileSdk does not change which phones can install the app.

## Why 26

| Constraint | Needs | Notes |
|---|---|---|
| MediaPipe Tasks Vision (Hand / Face Landmarker) | 24 | Hard floor. Confirmed when the project first builds: Gradle's manifest merger fails if any dependency needs a higher minSdk. |
| CameraX, Jetpack Compose, AndroidX | ≤ 24 | Not a constraint at 26. |
| Wristband link (BLE 5, EDL-004) | 26 | API 26 adds the BLE 5 calls (`setPreferredPhy`, extended advertising, LE 2M PHY). Below 26 the wristband would be limited to BLE 4.x features. |
| `java.time`, `AudioFocusRequest`, notification channels | 26 | Built in from 26, so no desugaring or compatibility code needed. |

- **24 or 25** would add Android 7.x support for very little reach, plus BLE 5 workarounds and desugaring.
- **29 or higher** would shut out older, cheaper phones that are still in use in India, which goes against "affordable" (§1).

## What 26 does *not* give us (handled at runtime, not by raising minSdk)
- **On-device speech recognition** (`SpeechRecognizer.createOnDeviceSpeechRecognizer`) needs API 31+. On 26–30 the app uses the platform recognizer with `EXTRA_PREFER_OFFLINE` and must show whether recognition is on-device or using the network.
- Hindi/Marathi recognition and TTS voices depend on the phone and its installed language packs, not on the API level. Check at runtime and tell the user when a language isn't available (rule 3: degrade, never break).
- MediaPipe's GPU delegate depends on the phone's GPU and driver, not the API level. Fall back to CPU (M1 §3.3).

## Not yet verified
- **Phone reach:** no Android-version data has been collected from target users' phones. If a field survey shows many phones below Android 8, reopen this decision.
- **Test phone:** not yet chosen. M1 needs one phone with API ≥ 31 to exercise on-device speech, and ideally one low-end phone on API 26–30 to check perception fps (M1 acceptance: ≥ 15 fps).

## Reopen if
- A required library raises its floor above 26.
- Target-user data shows meaningful use of Android 7.x or older.
