# AGENTS.md — SIGNĀ

Context for every AI coding tool working in this repository (Claude Code, Antigravity, ChatGPT, others).
Read this file fully before making changes. If something here conflicts with a request, stop and ask.

---

## 1. What SIGNĀ is

SIGNĀ is an affordable communication platform for Deaf and hard-of-hearing (DHH) people in India.
It supports two-way, face-to-face conversation:

- **Hearing → DHH:** speech → speech recognition → (translation) → captions on the glasses HUD / screen
- **DHH → Hearing:** sign (camera + optional IMU) → sign recognition → text → speech

Languages: English, Hindi, Marathi (more later). Sign language: Indian Sign Language (ISL).

The system is made of independent nodes that all connect to the **Android app**:

| Node | Hardware | Link to app | Role |
|---|---|---|---|
| Glasses | ESP32-S3 + OV2640 camera (EP1: LilyGO T-SIMCAM, see EDL-003). Display (SSD1315 0.49" OLED, 64×32) is **phase 2** | Wi-Fi | Capture, transport, (later) display. **No AI.** |
| Wristband | ESP32-C3 + IMU (EP1: XIAO ESP32-C3 + MPU-6050, see EDL-004) | BLE | Motion data. Optional. |
| Counter camera (later) | Webcam + tablet/PC | Local | Front view of signer. Optional. |
| Android app | Phone | — | **All intelligence**: perception, recognition, language, rendering, logging. |

---

## 2. Architecture rules (do not break)

1. **The glasses never run AI inference.** Firmware captures, streams, displays, reports status. Nothing else.
2. **The phone is the brain.** Perception, recognition, fusion, language, and HUD rendering happen in the app.
3. **Every node works on its own.** The app must work with any subset of nodes connected (phone camera only, glasses only, glasses + wristband…). Missing nodes degrade quality, never break the app.
4. **MediaPipe is the perception layer, not the product.** SIGNĀ owns normalization, temporal features, segmentation, classification, confidence, fusion.
5. **The gesture engine is model-agnostic.** Recognizers implement one interface. Never hard-code a specific model family (e.g. LSTM) into the pipeline.
6. **The language layer is swappable.** Speech recognition, translation and TTS sit behind interfaces. Demo/cloud services must be replaceable by on-device ones without touching other code.
7. **Never guess.** Low-confidence recognition asks for clarification; it never fills gaps with plausible output. Numbers, names, prices and medical terms need higher confidence.
8. **Captions are never altered in meaning.** Allowed: punctuation, segmentation, filler removal. Forbidden: changing meaning, facts, numbers, names.
9. **The phone renders the HUD.** The app draws text into a 64×32 1-bit bitmap and sends it; firmware only blits it. (Handles Devanagari and fonts on the phone.)
10. **Cloud is optional, never required.**

---

## 3. Repository layout

```
signa/
├── AGENTS.md              this file
├── CLAUDE.md              points here
├── docs/
│   ├── spec.md            product + system spec (source of truth for requirements)
│   ├── decisions/         EDL-xxx.md — one locked decision per file
│   ├── protocols/         glasses-app.md, wristband-app.md
│   └── tasks/             one file per feature/task before implementation
├── protocol/              shared message definitions used by firmware AND app
├── android/               Kotlin app
├── firmware/
│   ├── glasses/           ESP32-S3 (PlatformIO)
│   └── wristband/         ESP32-C3 (PlatformIO)
├── tools/                 log viewer, replay, test scripts
└── ml/                    training / evaluation (later)
```

---

## 4. Tech stack

**Android**
- Kotlin, Jetpack Compose, Coroutines/Flow
- MediaPipe Tasks Vision (Hand Landmarker, LIVE_STREAM mode, `numHands = 2`). Library and bundled models: EDL-006
- Min SDK: **28** (Android 9). See `docs/decisions/EDL-005-android-min-sdk.md`; MediaPipe Tasks Vision 1.3.0 sets the floor
- Gradle version catalog; all dependency versions pinned

**Firmware**
- PlatformIO, Arduino-ESP32 framework (EP1). Move to ESP-IDF only with a recorded decision.
- `esp32-camera` driver for OV2640
- Framework and library versions pinned in `platformio.ini`

**Never use `latest`, `+`, or unpinned versions anywhere.**

---

## 5. Android app module structure

```
android/app/src/main/java/.../signa/
├── device/        GlassesClient (Wi-Fi), WristbandClient (BLE), connection state, heartbeat
├── camera/        CameraSource interface + PhoneCameraSource, GlassesCameraSource, (CounterCameraSource)
├── perception/    MediaPipe wrapper → timestamped landmark frames
├── gesture/       GestureRecognizer interface + implementations (template, temporal…)
├── fusion/        camera + IMU time alignment and fusion (works with IMU absent)
├── language/      SpeechRecognizer, Translator, TextToSpeech interfaces + implementations
├── hud/           text → 64×32 bitmap renderer, caption lifecycle
├── data/          landmark/IMU logging, confirm/correct labels, export
└── ui/            Compose screens
```

Key interfaces (keep stable; change only with a task doc):
- `CameraSource` — emits frames with **capture** timestamps
- `GestureRecognizer` — input: window of landmark frames (+ optional IMU); output: label + confidence
- `SpeechRecognizer`, `Translator`, `TextToSpeech`
- `HudRenderer` — text → 64×32 bitmap

---

## 6. Protocol rules

- All glasses↔app and wristband↔app messages are defined **once** in `protocol/` and documented in `docs/protocols/`.
- Firmware and app must both be updated in the same change when a message changes. Bump the protocol version.
- Every sensor sample/frame carries a **capture timestamp from the device**, not arrival time.
- Every link has a heartbeat and reconnect behaviour.

---

## 7. Data and privacy

- Default logging stores **landmarks and IMU data, not raw video**.
- Raw video is recorded only with explicit, recorded consent for that session.
- Uploads are opt-in. Processing is on-device by default.
- Data involving minors requires guardian consent and follows docs/spec.md data policy.
- Never commit real user data, recordings, keys or credentials to the repo.

---

## 8. How to work in this repo (for AI agents)

1. **Spec first.** For any non-trivial change, there must be a task file in `docs/tasks/`. If none exists, write one and ask for approval before coding.
2. **Small changes.** One feature per change. Don't refactor unrelated code.
3. **Don't reopen locked decisions.** Anything in `docs/decisions/` marked Locked stays unless the user says "Reopen EDL-xxx".
4. **Don't add dependencies** without stating why; pin the version.
5. **Tests.** Add or update unit tests for logic (normalization, protocol encode/decode, renderer, recognizers). Protocol encode/decode must have tests on both sides.
6. **Hardware honesty.** Firmware that hasn't been run on a board is "untested". Say so. Don't claim pins, timings, frame rates or current draw without measurement.
7. **Build must pass** before you say a task is done:
   - Android: `./gradlew build` (and tests)
   - Firmware: `pio run` in each firmware folder
8. If a request conflicts with the rules in section 2, stop and explain the conflict.

---

## 9. Current phase

**EP1 — bench prototype.** Milestones:

- **M1** App works end to end with the phone's own camera (port of the browser PoC to Android).
- **M2** Glasses stream into the app (protocol: `docs/protocols/glasses-app.md`). Captions show on the phone screen; OLED output is phase 2.
- **M3** Wristband connects; IMU data logged and time-aligned with frames.
- **M4** Measurement report: latency, fps, current draw, two-hand detection rate from the bridge viewpoint.

Mechanical packaging is **not** frozen until M4 numbers exist.

---

## 10. Open decisions (do not assume)

- Wi-Fi topology (EP1 default: phone hotspot, glasses join it)
- Final display technology and optics
- Battery capacity and camera wake strategy
- Production IMU part (MPU6050 is breadboard-only)
- First learned recognition model (choose from measured data)

---

## 11. Glossary

- **DHH** — Deaf and hard-of-hearing
- **ISL** — Indian Sign Language
- **HUD** — the glasses display (OLED + optics)
- **EP1–EP4** — engineering prototype stages
- **EDL** — engineering decision log entry
- **Landmarks** — MediaPipe's 21 points per hand
