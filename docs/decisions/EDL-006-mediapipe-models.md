# EDL-006 — MediaPipe perception library and bundled models

**Status:** Locked for EP1 (rev 2: delegate)
**Date:** 2026-12-04, rev 2 2026-12-14
**Task:** M1 §3.3

## Decision
- Library: **`com.google.mediapipe:tasks-vision:1.3.0`** (Google Maven). Requires minSdk 28 (see EDL-005 rev 2).
- Models are bundled in `android/app/src/main/assets/` and loaded from there. Nothing is downloaded at runtime (rule 10: cloud optional).

| Asset | Source (official MediaPipe model bucket) | Size (bytes) | SHA-256 |
|---|---|---|---|
| `hand_landmarker.task` | `https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task` | 7,819,105 | `fbc2a30080c3c557093b5ddfc334698132eb341044ccee322ccf8bcf3607cde1` |
| `face_landmarker.task` | `https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task` | 3,758,596 | `64184e229b263107bc2b804c6625db1341ff2bb731874b0bcc2fe6544e0bc9ff` |

- Version: the pinned `float16/1` path. On 2026-12-04 it was byte-identical to the bucket's `latest` path (same MD5 in the server headers). Server last-modified: hand 2023-04-26, face 2023-05-03.
- Downloaded 2026-12-04. The server's MD5 header matched the downloaded files.
- `ModelFilesTest` checks these hashes, so a model can't change silently.
- Licence: these are Google's published MediaPipe models. **Check the model cards' licence terms before any public release.** (Not done yet.)

## Settings used (M1 §3.3)
- Hand Landmarker: `LIVE_STREAM`, `numHands = 2`, detection/presence/tracking confidence 0.5 (MediaPipe defaults). SIGNĀ's own confidence policy is applied later, in the gesture engine.
- Face Landmarker: `LIVE_STREAM`, 1 face, behind `PerceptionConfig.faceEnabled` (off by default).
- Delegate (rev 2): **CPU by default** (`PerceptionConfig.preferGpu = false`). With `preferGpu = true`: GPU first, CPU if the GPU delegate can't be created.
- Frames are rotated upright before inference and **never mirrored**. MediaPipe docs: handedness refers to the subject's hands, and a horizontally mirrored image inverts it.

## Not yet verified
- Handedness, two-hand tracking and fps with real hands on a real phone.
- A GPU delegate that fails *after* creation (during inference) is reported as an error, not retried on CPU.

## Reopen if
- A model update is needed (new version path or new hash), or a different/learned perception model is evaluated.

## Revision history
- **Rev 1 (2026-12-04):** as above, with the delegate "GPU first; CPU if the GPU delegate can't be created".
- **Rev 2 (2026-12-14): CPU by default.** Reopened by the project lead. Measured on the pilot phone (Galaxy A12, SM-A125F, Android 12) on 2026-12-11, glasses stream at QVGA, **no hands in view**, 5 readings each:

  | Delegate | Perception fps | MediaPipe time per frame | Capture → result |
  |---|---|---|---|
  | GPU | 9.3–10.6 | 110–190 ms | 161–258 ms |
  | CPU | 11.4–12.5 | 80–122 ms | 130–199 ms |

  The CPU was faster on every number. Both stay below the pilot's 15 fps target. `preferGpu` stays as a setting, so the GPU path can be re-measured.
  **Not measured yet:** with hands in view (hand tracking adds work; the result could change), at VGA, and on any other phone. Reopen if a measurement with hands, or a different pilot phone, shows the GPU faster.

