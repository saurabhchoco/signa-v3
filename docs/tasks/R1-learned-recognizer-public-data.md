# Task R1 — First learned sign recogniser, trained on public ISL data (phone-camera mode)

**Status:** Approved 2026-12-11. Option A chosen and the full INCLUDE set downloaded (rev 1, §10)
**Milestone:** Pilot 1 (`docs/pilot/P1-pilot-definition.md` §8 "Data")
**Depends on:** M1 §3.4 (done: `HandNormalizer`), M1 §3.5 (done: `GestureRecognizer` interface), EDL-006 (hand model)
**Read first:** `AGENTS.md` (rules 4, 5, 7; §7 data; §10 "first learned recognition model: choose from measured data")

---

## 1. Goal

Train a recogniser for **moving** ISL signs without anyone on the team recording signs, using a public dataset, and measure honestly how well it works on signers it has never seen.

Done means: a model that plugs into the existing `GestureRecognizer` interface, runs on the pilot phone, and has a written report with its measured accuracy, "not sure" rate and wrong-but-confident rate on unseen signers. Whether it is good enough for the pilot is decided from those numbers, not assumed.

## 2. Scope and limits (read this first)

- **Phone-camera mode only.** All public ISL data is filmed from in front of the signer. The glasses see the wearer's own hands from above; no public ISL data exists from that view (checked 2026-12-11, §3). The glasses recogniser needs data recorded with the glasses at the pilot sites (separate task).
- **Words, not sentences.** This recognises single signs. Turning signs into sentences is task L1.
- **Regional variation.** The dataset was recorded at one school in Chennai. Signs at Maharashtra sites may differ. The pilot vocabulary must be checked against the dataset with the sites' interpreter before trusting it (§6).
- Not in scope: shipping the model in a release, the glasses viewpoint, the wristband, training on any user data.

## 3. Data: which public dataset (checked 2026-12-11, nothing downloaded)

| Dataset | Licence | Use for SIGNĀ |
|---|---|---|
| **INCLUDE** (AI4Bharat): 263 isolated signs in 15 categories, ~4,287 videos, signers from St. Louis School for the Deaf, Chennai | **CC BY 4.0** (commercial use allowed with attribution). Zenodo 4010759 | **Use** |
| OpenHands pose data for INCLUDE | CC BY 4.0 for the INCLUDE part (Zenodo 6674324); other parts follow their source datasets | Possible shortcut, see §4.1 |
| ISL-CSLTR | CC BY 4.0 | Continuous sentences, not isolated signs. Maybe later for L1 testing |
| CISLR, iSign, ISLTranslate | Non-commercial / research only | **Don't use** (pilot may become commercial) |
| ISLRTC dictionary videos | No open licence; reuse needs ISLRTC's permission | **Don't use** unless ISLRTC grants permission in writing |
| FDMSE-ISL | Research only, not released | Don't use |

Sources: INCLUDE https://zenodo.org/records/4010759, OpenHands poses https://zenodo.org/records/6674324, ISLRTC policy https://islrtc.nic.in/copyright-policy/. Licences must be rechecked at download time and recorded in `ml/DATA_SOURCES.md` with the download date and file hashes.

Attribution required by CC BY 4.0: credit INCLUDE (Sridhar et al., 2020) in `ml/DATA_SOURCES.md` and in the app's About screen if the model ships.

## 4. Plan

### 4.1 Get landmarks (decision needed)

The app's recogniser sees landmarks from **our** hand model (EDL-006 `hand_landmarker.task`). Training data must look the same.

- **Option A (recommended): run our own hand model over the INCLUDE videos** on the Mac. Same model, same normaliser as the app, so no mismatch. Cost: **56.8 GB download** and a few hours of processing. Videos are deleted after extraction; only landmarks are kept.
- Option B: use OpenHands' pre-extracted poses (0.66 GB). Much smaller, but they come from a different MediaPipe model (Holistic, older version) with a different point layout. Training on one and running on the other may lose accuracy we can't predict. Useful only as a quick first experiment.

Either way, **nothing is downloaded until you approve the exact files and sizes**.

### 4.2 Tools (`ml/`, Python)

- `ml/extract_landmarks.py`: video → `signa.session/1`-style JSONL of landmark frames, using the MediaPipe Python package with the **same** `hand_landmarker.task` file (hash checked against EDL-006).
- `ml/normalize.py`: Python port of `HandNormalizer` v1, with a cross-check test against the Kotlin output on the same frames (they must agree within 1e-4).
- `ml/train.py`, `ml/evaluate.py`.
- All Python packages pinned in `ml/requirements.txt` (exact versions, AGENTS.md §4). New dependencies (MediaPipe Python, a training library, a model converter) are listed with reasons in this doc's revision before installing.
- Data, videos and models are **git-ignored** (`ml/data/`, `ml/models/`). Only code, configs and reports are committed.

### 4.3 Model candidates (AGENTS.md §10: choose from measured data)

Train and compare at least two, all small enough for the phone:
1. **Baseline:** nearest-neighbour with time alignment (DTW) over normalised landmarks. No training library needed; shows how far simple methods go.
2. **Small temporal network** (e.g. 1D convolutions or a GRU over a fixed window of normalised frames).

Pick the one with the best unseen-signer results that also meets the phone budget (§5). The engine stays model-agnostic (rule 5): the winner is one `GestureRecognizer` implementation among others.

### 4.4 On the phone

- Convert the chosen model to an on-device format and add one inference library to the app (to be named and pinned in the revision, with its size impact).
- `LearnedRecognizer : GestureRecognizer`, using the same window and `ConfidencePolicy` as `TemplateRecognizer`. Low confidence → "Not sure — please repeat" (rule 7).
- Debug-screen switch between template and learned recogniser.

## 5. Evaluation (what gets reported)

- **Split by signer**: test signers never appear in training. If INCLUDE's metadata doesn't identify signers, say so in the report and use its official split, noting the limit.
- Report per category and overall: top-1 accuracy, "not sure" rate, **wrong-but-confident rate** (spoken wrong answers), at the confidence threshold chosen on validation data only.
- Compare with the P1 proposed targets (≥85% accuracy on unseen signers, ≤3% wrong-and-spoken, ≤25% "not sure").
- Measure on the pilot phone (Galaxy A12 for now): model size, inference time per window, effect on perception fps.
- Report: `docs/reports/R1-learned-recognizer.md`, numbers measured, nothing estimated.

## 6. Vocabulary check

List the INCLUDE signs that match the pilot vocabulary (P1 §4). For each match, the sites' interpreter confirms the INCLUDE version is the one used locally. Pilot words with no match, or a different local sign, need data from the sites.

## 7. Acceptance criteria

- [ ] Licences rechecked and recorded with hashes in `ml/DATA_SOURCES.md`.
- [ ] Python normaliser matches the Kotlin one (test).
- [ ] At least two candidates trained and evaluated on unseen signers; report written.
- [ ] Chosen model runs on the phone through `GestureRecognizer`; perception fps impact measured.
- [ ] `./gradlew build` passes; `ml/` scripts have tests for extraction format and normalisation.
- [ ] No dataset files, videos or models committed.

## 8. Open questions

1. §4.1: Option A (56.8 GB, same model) or start with Option B (0.66 GB)?
2. Disk space: the Mac had 200 GB free on 2026-12-11, enough for the 56.8 GB of videos during extraction.
3. Is commercial use a real possibility? It decides whether non-commercial datasets stay excluded (assumed yes).
4. Who at the sites can check the vocabulary against INCLUDE (§6)?

## 10. Revision 1 (2026-12-14): download done, Python dependencies

**Download.** Option A. All 46 files of Zenodo 4010759 (44 zips, README, download script; 56.8 GB) downloaded 2026-12-11 to 2026-12-12; every file matched the record's MD5. `Train_Test_Split.zip`, named in the dataset's own download script, is **not** in the Zenodo record (HTTP 404). The zips hold **4,284 videos** (3,679 .MOV, 605 .MP4), laid out as `Category/NN. Sign/clip`. The README says 4,292; the difference is recorded in `ml/DATA_SOURCES.md`. R1 uses the 4,243 videos in numbered sign folders; 41 in `Extra` folders are left out.

**Signers.** File names carry no signer ID, only camera file numbers (`MVI_4565.MOV`). Until signers can be identified, the evaluation split groups clips by recording session (runs of consecutive camera numbers), so clips from one session never sit on both sides. The report will state this limit (§5). The official split (Google Drive link from the dataset authors) may be used for comparison with published results.

**Python dependencies** (`ml/requirements.txt`, exact versions, Python 3.12):

| Package | Version | Why |
|---|---|---|
| `mediapipe` | 1.3.0 | Hand Landmarker for extraction. Same version as the app's `tasks-vision` (EDL-006), run with the same `hand_landmarker.task` (SHA-256 checked), so training landmarks match the phone's. Apache 2.0. |
| `opencv-contrib-python` | 5.1.0.95 | Comes with mediapipe; used to decode the videos. No separate install. |
| `numpy` | 2.5.5 | Comes with mediapipe; normaliser and features. |
| `pytest` | 9.2.0 | Tests for the normaliser and extraction format (§7). |

The rest of `requirements.txt` are these packages' own dependencies, pinned as installed. A training library and a model converter are not added yet; they come in a later revision with reasons, once the DTW baseline (§4.3, no library) has numbers.

**Extraction settings.** Hand Landmarker in `VIDEO` mode (frames in order with real timestamps, like the app's tracking), `numHands = 2`, confidences 0.5 as in EDL-006. Frames are not mirrored. Output: one JSONL file per video, `frame` lines in the `signa.session/1` format, raw MediaPipe coordinates (normalisation is applied at training time). Videos are read straight from the zips (no unpacking) and stay in the git-ignored `ml/data/`; they are deleted only after extraction is checked. Tools: `ml/extract_landmarks.py`, `ml/signa_ml/normalize.py` (Python port of `HandNormalizer` v1, cross-checked with the Kotlin code through `ml/tests/fixtures/hand_normalizer_v1.json`).

**Progress (2026-12-14).**
- Done: licences rechecked and hashes recorded (`ml/DATA_SOURCES.md`). Python normaliser matches the Kotlin one on 100 shared fixture frames (`ml/tests/test_normalize.py`, `HandNormalizerFixtureTest.kt`). Extraction format tests (`ml/tests/test_extract.py`).
- Extraction run on the Mac (M2 Pro, 7 workers, CPU): 4,243 of 4,243 clips, 0 errors, 21 minutes, 307 MB of landmarks in `ml/data/include/landmarks/` (git-ignored).
- What came out: **261 signs** in 15 categories (the paper says 263), 4 to 22 clips per sign (median 15). All clips are 1920×1080 at 25 fps, 1.3 to 6.2 s long. Hands were found in a median 88% of frames; 35 clips have hands in under 30% of frames (to be looked at before training).
- Not done: the session-based split, the DTW baseline, the temporal network, the phone side, the report.

**Progress (2026-12-16): DTW baseline, first version.**
- `ml/signa_ml/dtw.py` (tests: `ml/tests/test_dtw.py`): per frame, each hand slot keeps presence, normalised shape and wrist position in the image (the position carries the movement). Frames thinned to ≤ 8 fps, empty frames at the ends dropped, DTW cost divided by path length, nearest neighbour, confidence = margin to the nearest other sign. Weights are starting values, not tuned.
- `ml/eval_dtw.py`: holds out each clip in turn. Split by capture session when there are ≥ 2 sessions; otherwise leave-one-clip-out, marked optimistic.
- First numbers, leave-one-clip-out (**optimistic**; not the signer split of §5, not a report):
  - INCLUDE, 10 signs with hands below the chin (Bicycle, Doctor, Hour, Key, Market, Store or Shop, Street or Road, Table, Time, Today): 165 clips, top-1 134/165 = 81%, top-3 95%, chance 10%. Most mistakes: Market → Store or Shop (5), Table → Market (3).
  - Own glasses capture (D1 session 20261216-121953): 5 clips, 1 per sign, so nothing can match (0/5). Needs ≥ 5 clips per sign and ≥ 2 sessions.
- Still not done: the session-based split for INCLUDE, the "not sure" threshold, the temporal network, the phone side, the report.
