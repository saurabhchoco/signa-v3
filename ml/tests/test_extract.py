"""Extraction output format (task R1 §7). Uses a small generated video, not the dataset."""
import json
import sys
from pathlib import Path

import cv2
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import extract_landmarks as ex  # noqa: E402

# Keys of a `frame` line, as written by the app's SessionLogFormat.frame (signa.session/1).
APP_FRAME_KEYS = ["type", "t_us", "src", "ts_quality", "w", "h", "hands", "face"]


def test_parse_member():
    assert ex.parse_member("Seasons/61. Summer/MVI_4565.MOV") == \
        {"category": "Seasons", "sign_no": 61, "sign": "Summer", "clip": "MVI_4565.MOV"}
    assert ex.parse_member("Days_and_Time/3.  Good Morning /a.mp4")["sign"] == "Good Morning"
    assert ex.parse_member("Seasons/61. Summer/") is None
    assert ex.parse_member("Seasons/61. Summer/._MVI_4565.MOV") is None  # macOS resource fork
    assert ex.parse_member("Seasons/readme.txt") is None
    assert ex.parse_member("Seasons/Summer/MVI_1.MOV") is None  # no sign number


def test_model_hash_matches_edl006():
    ex.check_model()  # exits if the bundled model is not the EDL-006 one


def test_video_to_jsonl(tmp_path):
    video = tmp_path / "blank.mp4"
    w = cv2.VideoWriter(str(video), cv2.VideoWriter_fourcc(*"mp4v"), 25.0, (320, 240))
    for i in range(10):
        w.write(np.full((240, 320, 3), 40 + i * 10, np.uint8))
    w.release()
    out = tmp_path / "out" / "blank.jsonl"
    res = ex.extract_video(video, out, {"type": "clip", "sign": "test"})
    lines = [json.loads(x) for x in out.read_text().splitlines()]
    assert not out.with_suffix(".jsonl.part").exists()
    assert lines[0]["type"] == "clip" and lines[0]["sign"] == "test"
    assert (lines[0]["w"], lines[0]["h"], lines[0]["frames"]) == (320, 240, 10)
    assert lines[-1] == {"type": "end", "frames": 10, "frames_with_hands": 0}
    frames = lines[1:-1]
    assert len(frames) == 10 == res["frames"]
    assert all(list(f) == APP_FRAME_KEYS for f in frames)
    ts = [f["t_us"] for f in frames]
    assert ts == sorted(set(ts)), "timestamps strictly increasing"
    assert all(f["hands"] == [] for f in frames)  # blank frames: no hands, nothing invented
