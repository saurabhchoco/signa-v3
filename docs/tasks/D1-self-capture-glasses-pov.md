# Task D1 — Self-capture of signs from the glasses' point of view

**Status:** Approved 2026-12-14 (rev 1: emulator on the Mac as the primary capture setup), with the §8 answers as proposed
**Milestone:** Pilot 1 (`docs/pilot/P1-pilot-definition.md` §8 "Data"); prerequisite for the glasses recogniser
**Depends on:** M1 §3.7 (done: session log, consent), M1 §3.5 (done: `RecognitionStream`), M2.1 (done: glasses stream into the app, including the Mac relay + emulator setup, `tools/glasses_relay.py`), R1 (clip format `signa.clip/1`, `ml/` pipeline)
**Read first:** `AGENTS.md` (rule 3, §6, §7), `docs/tasks/R1-learned-recognizer-public-data.md` §2 and §10, `docs/tasks/M1-android-phone-camera.md` §3.7

---

## 1. Goal

Let **one person, alone**, record labelled sign clips from the glasses' point of view, quickly and consistently, so a glasses recogniser can be built and tested before outside signers are involved.

Until the prototype is ready, the project lead is the only signer and the only operator (decided 2026-12-14). Teachers, coaches, NGOs and other institutions come later, with a separate consent flow (§9).

Done means: the lead can run a 20-minute session with the glasses on, signing from a word list without touching the phone between signs. The session produces labelled clips that `ml/` reads with the same tools as INCLUDE, plus the raw glasses frames for re-extraction later.

## 2. What one person's data can and can't show

- **Can show:** what the glasses camera sees (coverage, two-hand detection, left/right reliability from behind the hands), whether the capture pipeline works end to end, and how well a recogniser works **for the lead**.
- **Can't show:** that recognition works for other signers. Every accuracy number from this data is reported as "single signer, optimistic". The numbers are measured again on unseen signers once the sites take part.
- **Sign versions:** if the lead learns signs from references (e.g. INCLUDE clips), local fluent signers may sign some of them differently. Expect retraining once they record.

## 3. Out of scope

- Recording anyone other than the lead (needs §9 first).
- Training or shipping a glasses recogniser (separate task, after data exists).
- Upload to any server (rule 10; export is manual).
- Glasses firmware or protocol changes. None are needed: the glasses already send JPEG frames with capture timestamps (M2.1).
- Continuous sentences (L1 testing may reuse this screen later).

## 4. Design

### 4.1 Physical setup

**Primary while capturing alone: the app in the Android emulator on the Mac.** Same app code, same hand model and log format as on the phone. The phone stays the pilot's target device; the capture screen runs on both (rule 3).

```
 Glasses (LilyGO on the temple arm)
   │ Wi-Fi (home/office network): JPEG + capture time
   ▼
 Mac: tools/glasses_relay.py :8765 ──emulator port redirect──► SIGNĀ app in the emulator
   • Mac display (1–1.5 m in front, at eye level) shows the emulator window: word to sign, large
   • the app runs hand detection on the glasses frames, saves clips, landmarks, raw JPEGs
   • remote or clicker paired with the Mac sends a key (Enter / Space / arrows / Page Down)
```

Measured 2026-12-11 with this setup (M2.1 relay, emulator, CPU delegate, VGA): glasses 14.0 fps received, perception 12.7 fps, capture→result 125 ms, time sync ±4.4 ms. That is about the same as the Galaxy A12.

Requirements of the emulator setup:
- The glasses join a Wi-Fi network the Mac is on, and `secrets.h` has the Mac's address on it (`APP_HOST_n`). If the router gives the Mac a new address, the glasses are reflashed (or the Mac gets a fixed address in the router).
- `tools/glasses_relay.py` runs, and the emulator has the port redirect `adb emu redir add tcp:18766:8765`.
- The Mac stays awake with the lid open for the whole session (plugged in, and `caffeinate -i -s` running; idle-sleep prevention can't stop a closed lid).
- The emulator window is the focused window, so the remote's keys reach the app.

**Phone setup (pilot, and the final measurement):** glasses on the phone's hotspot, the phone on a stand 1–1.5 m in front as the prompt screen.

- The prompt screen (Mac display or phone) stands at about eye level in front of the signer.
- Rest position between signs: **hands down, out of the glasses' view**. From the wearer's viewpoint, a sign then starts when the hands enter the picture and ends when they leave, which gives clean clip boundaries (§4.3).
- The camera side, tilt and lens follow the coverage test (to be done with the board). D1 records whatever they are; it doesn't fix them.

### 4.2 Guided capture screen (new, `ui/`)

1. **Session start dialog.** Consent (§4.6) and session details (§4.7), with the last session's values filled in. Word list: typed or pasted (one sign per line) or imported from a `.txt` file; repeats per sign (default 5); order shuffled within each round, so every sign is done once per round.
2. **Prompt.** The sign's name in large text, then a visual 3-2-1 countdown (no sound: the signers may be Deaf). The glasses preview is shown small in a corner, so the signer can see the hands are in view.
3. **Recording.** The clip is cut automatically (§4.3). A clip that never starts within 6 s is marked `missed` and the prompt is shown again later in the round.
4. **After each clip,** a 1.5 s "kept" screen. The remote can mark the clip `redo` (it's repeated later) or pause the session. With no input, the clip is kept and the next prompt starts. Hands-free by default.
5. **Breaks.** A pause screen after each round, with a count of signs done and left.
6. **Review screen** (after the session or any time): list of clips per sign with landmark-trace thumbnails; tap to mark `bad`. Nothing is deleted from the log; marks are added as lines (§4.5).

The screen works with any camera source (rule 3). With the phone camera only, it records front-view sessions; the glasses view is the main target.

### 4.3 Automatic clip cutting (`gesture/` or `data/`, pure logic, unit-tested)

From the landmark frames, after the countdown ends:
- **Start:** first frame where at least one hand is present, if hands then stay present for at least 0.3 s in total. A pre-roll of 0.3 s before the start is kept in the clip.
- **End:** hands absent for 0.5 s, or 6 s since the start (timeout, marked `too_long`).
- **Hands already in view when the countdown ends:** the clip is marked `not_at_rest` and redone.
- The thresholds are configurable. Their defaults are first guesses, to be tuned on the first sessions and recorded in this doc's revision.

This only finds **when** a sign happened. **Which** sign it is comes from the prompt. The recogniser never labels capture data (rule 7).

### 4.4 Remote control

- The capture screen accepts **Enter, Space, the arrow keys, Page Up/Down and volume-up** as its control key: 1 press = `redo` (the last clip), a 1 s hold = pause/resume. Outside the capture screen, these keys behave as usual.
- **On the Mac (emulator):** the remote pairs with the Mac. A Bluetooth selfie remote that sends volume-up changes the Mac's volume and never reaches the emulator, so it only works if it can send Enter. A presentation clicker (sends Page Down/arrows) works reliably. The emulator window must be focused.
- **On the phone:** a Bluetooth selfie remote pairs with the phone and its volume-up reaches the app.
- No new software dependency: Android delivers these as key events to the foreground activity.
- **Untested:** which keys a given remote or clicker sends. The screen shows the last key code received. Cost about ₹200–500 (not bought yet).

### 4.5 What gets saved (one folder per session)

Location: the app-specific external folder `Android/data/com.signa/files/capture/<session_id>/` (emulator or phone), copied to the Mac's git-ignored `ml/data/capture/` with `adb pull`. No root and no storage permission needed. Deleted when the app is uninstalled or the emulator is wiped, so pull after every session.

- Emulator: the session folder is pulled right after the session; the emulator's disk must have room for it (checked in the session dialog: free space shown, warning under 2 GB).
- `tools/pull_capture.sh` (new): pulls all sessions not yet on the Mac and checks each one's file sizes against its log.

| File | Content |
|---|---|
| `session.jsonl` | Session log, schema **`signa.session/2`** (also needed by L1 for its `utterance` line). Existing line types unchanged. New lines: `prompt` (sign, round, repeat, shown_us), `clip` (sign, start_us, end_us, status `kept`/`redo`/`missed`/`too_long`/`not_at_rest`, prompt reference), `mark` (clip reference, `bad`, at_us), `jpeg` (index of raw frames, below). |
| `glasses.jpgs` | Raw glasses JPEGs exactly as received, appended one after another (no re-encoding). Only with frames consent (§4.6). |
| `front.mp4` | Phase 2 only (§4.8). |

- `jpeg` lines: `{"type":"jpeg","t_us":…,"seq":…,"src":"glasses_cam","off":…,"len":…}`. Each JPEG's byte range in `glasses.jpgs`, with the same capture time as its `frame` line. Writes are append-only, so a crash loses at most the last unflushed second.
- **Interface change:** `CameraFrame` gains an optional `jpeg: ByteArray?` (the original encoded bytes when the source has them; `null` for the phone camera). `CameraSource` itself is unchanged. This is the only change to a key interface, listed here as AGENTS.md §5 requires.
- **Size estimate (to be measured):** at VGA about 30–50 KB per JPEG × 14 fps is about 25–40 MB per minute of glasses frames. Landmarks add a few MB. A 20-minute session is about 0.5–1 GB without phase 2.

### 4.6 Consent (AGENTS.md §7)

- Every session starts with the existing consent dialog plus one new, unticked-by-default box: **"Save raw camera frames for this session"**. The log's `consent.video` field (hard-coded `false` today) records the answer.
- Without that tick, only landmarks are saved, as now.
- `minor = true` blocks the frames option completely until `docs/spec.md` has a data policy for minors.
- Participant is a pseudonym (e.g. `lead`). The lead's sessions use the lead's own consent; nobody else is recorded under D1 (§3).

### 4.7 Session details (recorded in the `session` line)

`signer` (pseudonym), `dominant_hand` (L/R), `camera_side` (left/right temple), `camera_tilt_deg` (estimate), `lens` (standard/wide), `resolution` (VGA/QVGA), glasses `fw_version` (from hello), `lighting` (daylight/tube/dim/mixed), `posture` (sitting/standing), `sleeves` (short/long), `place` (free text, e.g. home/office), `remounted` (glasses taken off and put back since the last session: yes/no), and a free-text note.

These matter because one signer's only source of variety is conditions. The evaluation split (§5) uses them.

### 4.8 Phase 2: front view at the same time

- With the emulator setup, the front camera is the Mac's webcam. Options to test then: the emulator using the webcam as its front camera (`-camera-front webcam0`), or a separate recorder on the Mac with its start time aligned to the session. Video recording inside the emulator may be too heavy; decided in phase 2.
- With the phone setup, the phone's front camera records the signer during the same session, using the hardware video encoder (CameraX `VideoCapture`, already part of CameraX; no new library). Hand detection is **not** run on it live, so the A12 stays on the glasses perception. It is extracted later on the Mac with `ml/extract_landmarks.py`.
- Time alignment: the video's start time on the app clock is logged; alignment accuracy is **unknown until measured** (e.g. clap test: a sharp hand movement seen in both views).
- Use: paired views of the same sign. Also R1's first test on a signer the INCLUDE model has never seen (R1 §6).
- Risk: running the camera, encoder and glasses perception together may lower the glasses perception fps on the A12. It is measured; if the drop is too big, phase 2 stays off on that phone.
- Phase 2 starts only after phase 1 works.

### 4.9 `ml/` side

- `ml/import_capture.py`: session folder → one `signa.clip/1` file per kept clip (the same layout as the INCLUDE extraction), labelled from the prompt. `bad`-marked clips and clips that weren't kept are skipped and counted. Optional `--reextract`: run `extract_landmarks.py` logic on the raw JPEGs instead of using the phone's landmarks, to compare phone and Mac hand detection.
- Then the evaluation split and models from R1 work unchanged on glasses data.

## 5. Evaluation rules for single-signer data

- Split **by session**, never by clip. Clips from one session are all train or all test.
- At least one test session recorded on a different day, with the glasses remounted, and preferably different lighting.
- Reports state "single signer" next to every number.

## 6. Work breakdown

**Phase 1**
1. `CameraFrame.jpeg` (optional), filled by `GlassesCameraSource`. Tests.
2. Session log v2 line types (`prompt`, `clip`, `mark`, `jpeg`) and `glasses.jpgs` writer. Encode tests; writer/reader round-trip with a Python reader test in `ml/` (protocol-style "both sides" rule, AGENTS.md §8.5).
3. Clip cutter (§4.3), pure logic. Unit tests with synthetic frame sequences: normal sign, never starts, too long, hands already in view, brief dropout mid-sign (must not end the clip early).
4. Capture screen, session dialog, consent box, remote key mapping, review screen.
5. `ml/import_capture.py` and its tests.
6. `tools/pull_capture.sh`.
7. **In the emulator (no phone needed):** a 10-minute session with 10 signs × 3 repeats. Measure perception fps, storage per minute, and clips cut correctly (checked by watching the raw frames for a sample). After this, capture sessions can start.
8. **On the phone, last:** one short session on the Galaxy A12 to measure perception fps and storage speed during capture. Only needed for the pilot, not for collecting data.

**Phase 2**
9. Front-view recording and the alignment measurement.

## 7. Acceptance criteria

- [ ] A session runs hands-free: no screen touches between the session dialog and the end screen (remote only for redo/pause).
- [ ] Every kept clip in a test session contains the whole sign (checked on the raw frames for at least 30 clips); misses, timeouts and `not_at_rest` are labelled, never silently kept.
- [ ] Raw JPEGs are saved only with the consent tick; with `minor` set the option can't be enabled (test).
- [ ] `ml/import_capture.py` turns a session into `signa.clip/1` files that the R1 tools read.
- [ ] Measured and written in this doc's revision: perception fps during capture, MB per minute, clip-cutting error count, in the emulator setup; then perception fps and storage speed on the Galaxy A12.
- [ ] The same capture screen runs in the emulator and on the phone.
- [ ] `./gradlew build` passes; `ml` tests pass. No recordings committed.

## 8. Open questions (answered 2026-12-14: as proposed)

1. **Phase 2 now or later?** Proposed: later, after phase 1 works.
2. **Resolution:** VGA (more detail for re-extraction, 13.9 fps measured) or QVGA (15.0 fps)? Proposed: VGA.
3. **Word list for the first sessions:** proposed about 30 signs that are also in INCLUDE (so the phase 2 front view tests R1), chosen with a bias towards pilot needs (greetings, water, toilet, help, yes/no, numbers 1–10).
4. **Remote:** for the emulator setup, buy a presentation clicker (Page Down/arrows, about ₹400–500), or a selfie remote only if it can send Enter. Without one, sessions still run hands-free; only redo/pause need a click or tap.
5. Camera side, tilt and lens: from the coverage test.
6. **Mac address:** give the Mac a fixed address in the home router (once), so the glasses don't need reflashing when it changes?

Decisions from the answers: phase 2 after phase 1 works; VGA; about 30 first-session signs that are also in INCLUDE, weighted to pilot needs; buy a presentation clicker (the user buys it); camera side, tilt and lens from the coverage test (still to do, needs the board); give the Mac a fixed address in the home router (the user sets it; then `APP_HOST` in `secrets.h` is updated once).

## 9. Before recording anyone else (not part of D1)

A data policy in `docs/spec.md` (storage, retention, deletion on request, minors and guardians), a consent text people can read in their language, and a per-person pseudonym scheme. Write these before the first session at a school or NGO.

## 10. Revision 2 (2026-12-14): phase 1 built, changes from the plan

**Changes from §4–§6, found while building:**
- **No change to `CameraFrame`** (replaces §4.5 "Interface change" and §6 step 1). The raw-JPEG saver listens to `GlassesServer.frames` directly. That is simpler, and it saves **every** received frame, including frames perception skips when it falls behind (the camera source passes on only the newest frame). No key interface changes at all.
- **Auto-pause:** 3 missed prompts in a row pause the session (the signer has probably stepped away), instead of prompting forever. `CaptureSettings.autoPauseAfterMisses`.
- **Key hold time** is measured with the app's own clock on arrival. Seen in the emulator: an injected key-up event carried its key-down time as its event time, so a hold looked like 0 ms.
- **Review list** is text (sign, round, status, duration, marks) with a "Bad" button, not landmark thumbnails. Thumbnails can be added if the text list isn't enough.
- **End line:** written when the session is finished in the app. A session the app didn't finish (crash, force stop) has no `end` line; `tools/pull_capture.sh` and `ml/import_capture.py` warn about it and still import its kept clips.
- Checkbox rows in the session dialog toggle when the label is tapped, not only the small box (found in the emulator test).

**Built:**
- `gesture/ClipCutter.kt`: automatic clip cutting (§4.3), 11 tests (normal sign, pre/post-roll, end timing, mid-sign dropout, flicker, alternating flicker, never starts, frames stop, hands already up, too long, frames before arming).
- `data/CaptureMachine.kt`: prompts in shuffled rounds, countdown, redo, pause, round breaks, auto-pause, 7 tests.
- `data/SessionLog.kt`: schema `signa.session/2`, `prompt`/`clip`/`mark`/`jpeg`/`end` lines, `Consent.frames` (never allowed for a minor), capture details in the `session` line. `data/JpegStore.kt`. 5 tests in `CaptureLogTest.kt`, including the shared fixture `ml/tests/fixtures/capture_v2/` written by the Kotlin writers and read by `ml/tests/test_import_capture.py`.
- `ui/CaptureController.kt`, `ui/CaptureScreen.kt`: session dialog (consent, §4.7 details remembered between sessions, word list, repeats, free space), prompt screen with silent countdown and small preview, remote keys (Enter, Space, arrows, Page Up/Down, volume-up; press = redo, hold 1 s = pause), review list. "Capture…" button on the debug screen.
- `ml/import_capture.py` (6 tests), `tools/pull_capture.sh`.
- `./gradlew build` passes (124 unit tests); `ml` tests pass (111).

**Checked in the emulator (2026-12-14, phone camera source, no hands in view):** dialog, countdown, "sign now", every prompt ended as `missed` exactly 9 s after it appeared (3 s countdown + 6 s), missed signs re-asked, Page Down and Enter received, 1 s hold pauses and resumes, auto-pause after 3 misses, End writes the `end` line, `tools/pull_capture.sh` pulled and checked a session and skipped it on the second run.

**Not checked yet (needs the glasses and you):** a real session with hands (clip boundaries on real signs), raw JPEG saving from the glasses stream (`glasses.jpgs`, gap count), MB per minute, `--reextract` on real JPEGs, a real remote or clicker, the Galaxy A12 measurement (§6 step 8).
