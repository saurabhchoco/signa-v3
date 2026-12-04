# EDL-005 — Android minSdk: 28 (Android 9)

**Status:** Locked (revision 2, approved 2026-12-04)
**Date:** 2026-12-04
**Closes open decision:** "Android min SDK" (`AGENTS.md` §10)

## Decision
`minSdk = 28` (Android 9 Pie).
`targetSdk = 37`, `compileSdk = 37.2` (set in `android/app/build.gradle.kts`, M1 §3.1). Compose 1.13 requires compileSdk ≥ 37.1; compileSdk does not change which phones can install the app.

## Revision history
- **Rev 1 (2026-12-04): minSdk 26.** Assumed MediaPipe's floor was 24.
- **Rev 2 (2026-12-04): minSdk 28.** Reopened during M1 §3.3. MediaPipe Tasks Vision 1.3.0 (released 2026-12-03) raised its minSdk from 24 to 28 "to match the API 28 native JNI libraries" (MediaPipe v1.3.0 release notes). The manifest merger refuses minSdk 26. Pinning an older MediaPipe (1.2.3, manifest minSdk 24) was rejected: the release note suggests its native code may already need API 28, and there's no way to test API 26–27 here. This rule from rev 1 triggered it: "Reopen if a required library raises its floor above 26."

## Why 28

| Constraint | Needs | Notes |
|---|---|---|
| MediaPipe Tasks Vision 1.3.0 (Hand / Face Landmarker) | **28** | Hard floor (see revision history). |
| CameraX 1.7, Jetpack Compose, AndroidX | ≤ 28 | Not a constraint. |
| Wristband link (BLE 5, EDL-004) | 26 | Covered. |
| `java.time`, `AudioFocusRequest`, notification channels | 26 | Covered. |

- **Cost:** phones on Android 8.0/8.1 (API 26–27) can't install the app. How many target users that affects is **not measured**.
- **29 or higher** would shut out more older, cheaper phones, which goes against "affordable" (§1).

## What 28 does *not* give us (handled at runtime, not by raising minSdk)
- **On-device speech recognition** (`SpeechRecognizer.createOnDeviceSpeechRecognizer`) needs API 31+. On 28–30 the app uses the platform recognizer with `EXTRA_PREFER_OFFLINE` and must show whether recognition is on-device or using the network.
- Hindi/Marathi recognition and TTS voices depend on the phone and its installed language packs, not on the API level. Check at runtime and tell the user when a language isn't available (rule 3: degrade, never break).
- MediaPipe's GPU delegate depends on the phone's GPU and driver, not the API level. Fall back to CPU (M1 §3.3).

## Not yet verified
- **Phone reach:** no Android-version data has been collected from target users' phones. If a field survey shows many phones below Android 9, revisit (that would mean a different perception library or an older, untested MediaPipe).
- **Test phone:** not yet chosen. M1 needs one phone with API ≥ 31 to exercise on-device speech, and ideally one low-end phone on API 28–30 to check perception fps (M1 acceptance: ≥ 15 fps).

## Reopen if
- A required library raises its floor above 28.
- Target-user data shows meaningful use of Android 8.x or older.
