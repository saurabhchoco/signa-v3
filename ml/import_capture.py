"""Turn guided capture sessions (task D1) into signa.clip/1 files, the same format as the INCLUDE extraction.

A session folder (pulled from the app with tools/pull_capture.sh) holds:
  session.jsonl   signa.session/2 log: session, prompt, frame, jpeg, clip, mark, end lines
  glasses.jpgs    raw JPEG frames back to back (only with frames consent); byte ranges in the jpeg lines

For every clip with status "kept" and no "redo"/"bad" mark, writes
  <out>/<sign>/<session_id>_<prompt_id>.jsonl
with a "clip" header line, the frame lines between start_us and end_us, and an "end" line.

--reextract runs the Hand Landmarker on the raw JPEGs (same model and settings as extract_landmarks.py)
instead of using the phone's landmarks, to compare the two.

Usage:
  .venv/bin/python -I import_capture.py data/capture/<session_id> [more sessions...] --out data/capture_clips [--reextract]
"""
from __future__ import annotations

import argparse
import json
import os
import re
import sys
from dataclasses import dataclass, field
from pathlib import Path

SESSION_FILE = "session.jsonl"
JPEG_FILE = "glasses.jpgs"
EXCLUDING_MARKS = {"redo", "bad"}
SAFE = re.compile(r"[^A-Za-z0-9 _-]+")


@dataclass
class Session:
    dir: Path
    header: dict
    prompts: dict[int, dict] = field(default_factory=dict)
    clips: list[dict] = field(default_factory=list)
    marks: dict[int, set[str]] = field(default_factory=dict)
    frames: list[dict] = field(default_factory=list)
    jpegs: list[dict] = field(default_factory=list)
    end: dict | None = None
    unknown_lines: int = 0

    @property
    def session_id(self) -> str:
        return self.header["session_id"]


def read_session(d: Path) -> Session:
    lines = (d / SESSION_FILE).read_text().splitlines()
    head = json.loads(lines[0])
    if head.get("type") != "session" or not str(head.get("schema", "")).startswith("signa.session/"):
        raise ValueError(f"{d}: not a SIGNA session log")
    s = Session(d, head)
    for raw in lines[1:]:
        if not raw.strip():
            continue
        x = json.loads(raw)
        t = x.get("type")
        if t == "frame":
            s.frames.append(x)
        elif t == "jpeg":
            s.jpegs.append(x)
        elif t == "prompt":
            s.prompts[x["id"]] = x
        elif t == "clip":
            s.clips.append(x)
        elif t == "mark":
            s.marks.setdefault(x["prompt"], set()).add(x["mark"])
        elif t == "end":
            s.end = x
        else:
            s.unknown_lines += 1  # recognition/label lines etc.: not needed here
    return s


def check_jpegs(s: Session) -> list[str]:
    """Problems with glasses.jpgs against the log (sizes, ranges, the end line). Empty list = fine."""
    problems = []
    path = s.dir / JPEG_FILE
    if not s.jpegs:
        if path.exists() and path.stat().st_size:
            problems.append("glasses.jpgs has data but the log has no jpeg lines")
        return problems
    if not path.exists():
        return ["jpeg lines in the log but no glasses.jpgs"]
    size = path.stat().st_size
    expect = 0
    for j in s.jpegs:
        if j["off"] != expect:
            problems.append(f"jpeg seq {j['seq']}: offset {j['off']}, expected {expect}")
            break
        expect += j["len"]
    if expect != size:
        problems.append(f"glasses.jpgs is {size} bytes, the log describes {expect}")
    if s.end and s.end.get("jpeg_bytes") not in (None, size):
        problems.append(f"end line says {s.end['jpeg_bytes']} bytes, file has {size}")
    return problems


def read_jpeg(s: Session, j: dict) -> bytes:
    with open(s.dir / JPEG_FILE, "rb") as f:
        f.seek(j["off"])
        return f.read(j["len"])


def usable_clips(s: Session) -> tuple[list[dict], dict[str, int]]:
    """Kept clips without a redo/bad mark, and counts of what was skipped and why."""
    keep, skipped = [], {}
    for c in s.clips:
        why = None
        if c["status"] != "kept":
            why = c["status"]
        elif s.marks.get(c["prompt"], set()) & EXCLUDING_MARKS:
            why = "marked " + "/".join(sorted(s.marks[c["prompt"]] & EXCLUDING_MARKS))
        if why:
            skipped[why] = skipped.get(why, 0) + 1
        else:
            keep.append(c)
    return keep, skipped


def reextract_frames(s: Session, start_us: int, end_us: int) -> list[dict]:
    """Hand Landmarker over the clip's raw JPEGs (VIDEO mode, EDL-006 settings), as frame lines."""
    import cv2
    import mediapipe as mp
    import numpy as np
    from mediapipe.tasks.python import BaseOptions
    from mediapipe.tasks.python.vision import HandLandmarker, HandLandmarkerOptions, RunningMode

    import extract_landmarks as ex
    ex.check_model()
    opts = HandLandmarkerOptions(
        base_options=BaseOptions(model_asset_path=str(ex.MODEL)), running_mode=RunningMode.VIDEO, num_hands=2,
        min_hand_detection_confidence=0.5, min_hand_presence_confidence=0.5, min_tracking_confidence=0.5)
    out, last_ms = [], -1
    with HandLandmarker.create_from_options(opts) as lm:
        for j in s.jpegs:
            if not start_us <= j["t_us"] <= end_us:
                continue
            bgr = cv2.imdecode(np.frombuffer(read_jpeg(s, j), np.uint8), cv2.IMREAD_COLOR)
            if bgr is None:
                continue
            ms = max(j["t_us"] // 1000, last_ms + 1)
            last_ms = ms
            h, w = bgr.shape[:2]
            res = lm.detect_for_video(mp.Image(image_format=mp.ImageFormat.SRGB, data=cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB)), ms)
            line = ex.frame_line(j["t_us"], w, h, res)
            line["src"] = j["src"]
            line["ts_quality"] = "DEVICE_SYNCED"
            out.append(line)
    return out


def write_clips(s: Session, out_root: Path, reextract: bool = False) -> dict:
    keep, skipped = usable_clips(s)
    if reextract and not s.jpegs:
        raise ValueError(f"{s.dir}: --reextract needs raw frames, this session has none")
    written = 0
    for c in keep:
        frames = reextract_frames(s, c["start_us"], c["end_us"]) if reextract else \
            [f for f in s.frames if c["start_us"] <= f["t_us"] <= c["end_us"]]
        prompt = s.prompts.get(c["prompt"], {})
        header = {
            "type": "clip", "schema": "signa.clip/1", "frame_schema": "signa.session/1",
            "dataset": "SIGNA-capture", "session_id": s.session_id, "prompt": c["prompt"],
            "sign": c["sign"], "round": prompt.get("round"), "repeat": prompt.get("repeat"),
            "start_us": c["start_us"], "end_us": c["end_us"],
            "landmarks": "reextracted" if reextract else "phone",
            "consent": s.header.get("consent"), "details": s.header.get("details", {}),
            "app_version": s.header.get("app_version"), "device_model": s.header.get("device_model"),
            "frames": len(frames),
        }
        if frames:
            header["w"], header["h"] = frames[0]["w"], frames[0]["h"]
        d = out_root / SAFE.sub("_", c["sign"]).strip()
        d.mkdir(parents=True, exist_ok=True)
        path = d / f"{s.session_id}_{c['prompt']:04d}.jsonl"
        part = path.with_suffix(".jsonl.part")
        with open(part, "w") as f:
            f.write(json.dumps(header) + "\n")
            for fr in frames:
                f.write(json.dumps(fr, separators=(",", ":")) + "\n")
            f.write(json.dumps({"type": "end", "frames": len(frames),
                                "frames_with_hands": sum(bool(fr["hands"]) for fr in frames)}) + "\n")
        os.replace(part, path)
        written += 1
    return {"written": written, "skipped": skipped}


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("sessions", type=Path, nargs="+")
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--reextract", action="store_true")
    a = ap.parse_args()
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    bad = 0
    for d in a.sessions:
        s = read_session(d)
        problems = check_jpegs(s)
        if s.end is None:
            problems.append("no end line (session not finished in the app)")
        for p in problems:
            print(f"{d.name}: WARNING {p}")
        r = write_clips(s, a.out, a.reextract)
        print(f"{d.name}: {r['written']} clips written, skipped {r['skipped'] or 'none'}")
        bad += bool(problems)
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main()
