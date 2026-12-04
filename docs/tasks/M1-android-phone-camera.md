# Task M1 — Android app, end to end with the phone's own camera

**Status:** Ready
**Milestone:** EP1 / M1
**Depends on:** nothing (no SIGNĀ hardware needed)
**Read first:** `AGENTS.md` (all of it)

---

## 1. Goal

Rebuild the browser PoC as a native Android app, using the **phone's own camera**, with the architecture that the glasses and wristband will plug into later.

At the end of M1, a person can:
1. Sign in front of the phone and see the recognized sign as text and hear it spoken.
2. Speak to the phone and see captions.
3. Record labelled landmark data for later training.

## 2. Out of scope

- Glasses streaming (M2), wristband BLE (M3), HUD/OLED rendering (phase 2)
- Learned/temporal ML models (later — but the interface must allow them)
- Cloud services of any kind

---

## 3. Work breakdown

Do these in order. Each step should build, pass tests and be committed separately.

### 3.1 Project setup
- New Android project in `android/`: Kotlin, Jetpack Compose, Coroutines/Flow, Gradle version catalog.
- **minSdk:** propose a value, then record it in `docs/decisions/` before using it. (Open decision — do not silently pick.)
- Pin every dependency version. No `+` or dynamic versions.
- Package structure exactly as `AGENTS.md` §5.

### 3.2 Camera source
- `CameraSource` interface emitting frames with a **capture timestamp** (not arrival time).
- `PhoneCameraSource` using CameraX (front and back camera selectable).
- Target 640×480 analysis resolution.

### 3.3 Perception
- MediaPipe Tasks Vision **Hand Landmarker**, `LIVE_STREAM` mode, `numHands = 2`.
- GPU delegate with CPU fallback.
- Model file (`hand_landmarker.task`) bundled in assets; record its source and version in `docs/decisions/`.
- Output: `LandmarkFrame(timestampUs, hands: List<Hand>)` where each `Hand` has 21 landmarks (x, y, z), handedness and score.
- **Also run MediaPipe Face Landmarker** behind a feature flag (off by default) so face data can be logged later. Keep it optional.

### 3.4 Normalization
- Port from the PoC: translate to wrist, scale by hand size.
- Do **not** remove rotation — orientation is a feature. Expose it separately (palm normal / wrist angle).
- Unit tests with fixed landmark inputs.

### 3.5 Gesture engine
- `GestureRecognizer` interface:
  - input: a window of `LandmarkFrame` (+ optional IMU samples, unused in M1)
  - output: `Recognition(label, confidence, startUs, endUs)` or `None`
- `TemplateRecognizer` (port of PoC nearest-neighbour matcher), **fixed**:
  - a sign is accepted only if it matches for **N consecutive frames** or a **majority within the window** (configurable), never a single frame
  - confidence from distance margin between best and second-best template
- Confidence policy (`AGENTS.md` rule 7): below threshold → show "Not sure — please repeat", never speak a guess.
- Template capture: record a sign, save as template, export/import as JSON.
- Unit tests for the windowing logic.

### 3.6 Language layer
- Interfaces: `SpeechRecognizer`, `Translator`, `TextToSpeech`.
- Implementations for M1:
  - Android `SpeechRecognizer` (prefer on-device where available) — en-IN, hi-IN, mr-IN
  - Android `TextToSpeech`
  - `Translator`: start with a pass-through (no translation). On-device translation (e.g. ML Kit) is a separate task — verify Hindi/Marathi support first.
- No unofficial or scraped endpoints.

### 3.7 Data logging
- Log landmark sequences (and later IMU) with capture timestamps to local storage.
- Format: JSON Lines, one session per file. Schema:
  ```json
  {"t_us": 123456789, "src": "phone_cam", "hands": [{"side": "Right", "score": 0.97, "lm": [[x,y,z], ...21]}], "face": null}
  ```
  Session header line: app version, device model, camera, resolution, protocol/schema version, consent flag.
- **No raw video** is saved (`AGENTS.md` §7).
- After each recognition, show **✓ Correct / ✗ Wrong (pick the right sign)**. Store the result as a label on that time window.
- Export a session via Android share sheet.

### 3.8 UI (Compose)
- Camera preview with live hand skeleton overlay.
- Current recognition + confidence.
- Conversation timeline (DHH side / Hearing side).
- Mic button for speech → captions.
- Debug panel: fps, perception latency (ms), hands detected, recognizer state.
- Language selector: English / Hindi / Marathi.

---

## 4. Acceptance criteria

- [ ] `./gradlew build` and unit tests pass.
- [ ] Two hands tracked simultaneously with skeleton overlay.
- [ ] Debug panel shows ≥ 15 fps perception on the test phone (record the phone model and the number).
- [ ] A captured template sign is recognized only after the window rule is satisfied — a single matching frame does not trigger it.
- [ ] Low confidence shows a "please repeat" message and does not speak.
- [ ] Speech in English, Hindi and Marathi produces captions (where the phone supports the language).
- [ ] Recognized sign is spoken by TTS.
- [ ] A session log exports as JSONL with timestamps and confirm/correct labels; no video files are created.
- [ ] No unpinned dependencies; no network calls except platform speech services.

## 5. Notes for AI agents

- Keep `CameraSource` and `GestureRecognizer` interfaces stable — M2 and later models depend on them.
- If a library or API detail is uncertain (MediaPipe options, SpeechRecognizer on-device support), say so and check the official docs rather than guessing.
- Report measured fps and latency honestly, with the phone model.
