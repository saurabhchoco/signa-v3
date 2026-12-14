"""Extract hand landmarks from the INCLUDE videos with the app's own hand model (task R1 §4.1 option A).

Reads videos straight out of the downloaded zips (each video is copied to a temporary file, processed
and deleted, so the zips never need unpacking). Writes one JSONL file per video:

  line 1      {"type": "clip", ...}   source, sign label, video size/fps, model hash, versions
  lines 2..   {"type": "frame", ...}  signa.session/1 frame lines (raw MediaPipe coordinates, 5 decimals)
  last line   {"type": "end", "frames": N, "frames_with_hands": M}

A file without the "end" line is incomplete; files are written to *.part and renamed when done, so
an interrupted run can simply be started again (finished clips are skipped).

Usage:
  .venv/bin/python -I extract_landmarks.py data/include/raw data/include/landmarks [--workers 6] [--limit N]
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import sys
import tempfile
import time
import zipfile
from concurrent.futures import ProcessPoolExecutor, as_completed
from pathlib import Path

EXTRACTOR_VERSION = 1
VIDEO_EXT = (".mov", ".mp4")
REPO = Path(__file__).resolve().parent.parent
MODEL = REPO / "android/app/src/main/assets/hand_landmarker.task"
MODEL_SHA256 = "fbc2a30080c3c557093b5ddfc334698132eb341044ccee322ccf8bcf3607cde1"  # EDL-006
SIGN_DIR = re.compile(r"^\s*(\d+)\.\s*(.+?)\s*$")  # "61. Summer" -> (61, "Summer")


def check_model() -> None:
    h = hashlib.sha256(MODEL.read_bytes()).hexdigest()
    if h != MODEL_SHA256:
        sys.exit(f"{MODEL} has SHA-256 {h}, expected {MODEL_SHA256} (EDL-006)")


def parse_member(name: str) -> dict | None:
    """'Seasons/61. Summer/MVI_4565.MOV' -> category, sign number, sign, clip. None if not a video."""
    parts = name.split("/")
    if len(parts) != 3 or not parts[2].lower().endswith(VIDEO_EXT) or parts[2].startswith("."):
        return None
    m = SIGN_DIR.match(parts[1])
    if not m:
        return None
    return {"category": parts[0].strip(), "sign_no": int(m.group(1)), "sign": m.group(2), "clip": parts[2]}


def r5(v: float) -> float:
    return round(float(v), 5)


def frame_line(t_us: int, w: int, h: int, result) -> dict:
    """One signa.session/1 `frame` line from a MediaPipe HandLandmarkerResult (same fields as the app)."""
    hands = []
    for lms, handed in zip(result.hand_landmarks, result.handedness):
        cat = handed[0] if handed else None
        side = cat.category_name if cat and cat.category_name in ("Left", "Right") else "Unknown"
        hands.append({"side": side, "score": r5(cat.score) if cat else 0.0,
                      "lm": [[r5(p.x), r5(p.y), r5(p.z)] for p in lms]})
    return {"type": "frame", "t_us": t_us, "src": "include", "ts_quality": "FILE_PTS", "w": w, "h": h,
            "hands": hands, "face": None}


def extract_video(video: Path, out: Path, header: dict) -> dict:
    """Runs the Hand Landmarker (VIDEO mode, settings as EDL-006) over one video file."""
    import cv2
    import mediapipe as mp
    from mediapipe.tasks.python import BaseOptions
    from mediapipe.tasks.python.vision import HandLandmarker, HandLandmarkerOptions, RunningMode

    cap = cv2.VideoCapture(str(video))
    if not cap.isOpened():
        raise RuntimeError("video won't open")
    fps = cap.get(cv2.CAP_PROP_FPS) or 0.0
    opts = HandLandmarkerOptions(
        base_options=BaseOptions(model_asset_path=str(MODEL)),
        running_mode=RunningMode.VIDEO, num_hands=2,
        min_hand_detection_confidence=0.5, min_hand_presence_confidence=0.5, min_tracking_confidence=0.5)
    n = with_hands = 0
    last_ms = -1
    part = out.with_suffix(out.suffix + ".part")
    out.parent.mkdir(parents=True, exist_ok=True)
    with HandLandmarker.create_from_options(opts) as lm, open(part, "w") as f:
        w = h = 0
        lines = []
        while True:
            ok, bgr = cap.read()
            if not ok:
                break
            h, w = bgr.shape[:2]
            pos = cap.get(cv2.CAP_PROP_POS_MSEC)
            ms = int(round(pos)) if pos and pos > 0 else int(round(n * 1000 / fps)) if fps > 0 else n * 33
            ms = max(ms, last_ms + 1)  # VIDEO mode needs strictly increasing timestamps
            last_ms = ms
            rgb = cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB)  # never mirrored (EDL-006)
            res = lm.detect_for_video(mp.Image(image_format=mp.ImageFormat.SRGB, data=rgb), ms)
            line = frame_line(ms * 1000, w, h, res)
            with_hands += bool(line["hands"])
            lines.append(line)
            n += 1
        cap.release()
        if n == 0:
            raise RuntimeError("no frames decoded")
        f.write(json.dumps({**header, "w": w, "h": h, "fps": round(fps, 3), "frames": n}) + "\n")
        for line in lines:
            f.write(json.dumps(line, separators=(",", ":")) + "\n")
        f.write(json.dumps({"type": "end", "frames": n, "frames_with_hands": with_hands}) + "\n")
    os.replace(part, out)
    return {"frames": n, "with_hands": with_hands}


def job(zip_path: str, member: str, out: str, header: dict, tmp_dir: str) -> tuple[str, dict | str]:
    try:
        with zipfile.ZipFile(zip_path) as z, z.open(member) as src, \
                tempfile.NamedTemporaryFile(suffix=Path(member).suffix, dir=tmp_dir, delete=True) as tmp:
            while chunk := src.read(1 << 22):
                tmp.write(chunk)
            tmp.flush()
            return member, extract_video(Path(tmp.name), Path(out), header)
    except Exception as e:  # report and carry on; a rerun retries failed clips
        return member, f"ERROR {type(e).__name__}: {e}"


def plan(raw: Path, out_root: Path) -> list[tuple[str, str, str, dict]]:
    import mediapipe as mp
    jobs = []
    for zp in sorted(raw.glob("*.zip")):
        with zipfile.ZipFile(zp) as z:
            for name in z.namelist():
                info = parse_member(name)
                if not info:
                    continue
                out = out_root / info["category"] / f"{info['sign_no']:03d}_{info['sign']}" / (Path(info["clip"]).stem + ".jsonl")
                header = {"type": "clip", "schema": "signa.clip/1", "frame_schema": "signa.session/1",
                          "dataset": "INCLUDE", "source_zip": zp.name, "source_path": name, **info,
                          "extractor_version": EXTRACTOR_VERSION, "mediapipe": mp.__version__,
                          "model": MODEL.name, "model_sha256": MODEL_SHA256,
                          "settings": {"mode": "VIDEO", "num_hands": 2, "min_conf": 0.5, "mirrored": False}}
                jobs.append((str(zp), name, str(out), header))
    return jobs


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("raw", type=Path)
    ap.add_argument("out", type=Path)
    ap.add_argument("--workers", type=int, default=6)
    ap.add_argument("--limit", type=int, default=0, help="process only the first N pending clips (testing)")
    a = ap.parse_args()
    check_model()
    jobs = plan(a.raw, a.out)
    pending = [j for j in jobs if not Path(j[2]).exists()]
    already = len(jobs) - len(pending)
    if a.limit:
        pending = pending[: a.limit]
    print(f"{len(jobs)} videos, {already} already done, {len(pending)} to do", flush=True)
    tmp_dir = a.out / ".tmp"
    tmp_dir.mkdir(parents=True, exist_ok=True)
    t0 = time.time()
    done = errors = 0
    with ProcessPoolExecutor(a.workers) as ex:
        futs = [ex.submit(job, *j, str(tmp_dir)) for j in pending]
        for fut in as_completed(futs):
            member, res = fut.result()
            done += 1
            if isinstance(res, str):
                errors += 1
                print(f"{member}: {res}", flush=True)
            if done % 50 == 0 or done == len(pending):
                el = time.time() - t0
                print(f"{done}/{len(pending)} done, {errors} errors, {el / 60:.1f} min, "
                      f"about {el / done * (len(pending) - done) / 60:.0f} min left", flush=True)
    print(f"FINISHED: {done - errors} ok, {errors} errors", flush=True)


if __name__ == "__main__":
    main()
