"""Reads a capture session written by the app's own writers (task D1 §6 step 2, AGENTS.md §8.5).

The fixture ml/tests/fixtures/capture_v2/ is written by CaptureLogTest.kt (SessionRecorder + JpegStore),
so this checks the Python reader against the real Kotlin output.
"""
import json
import shutil
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import import_capture as ic  # noqa: E402

FIXTURE = Path(__file__).parent / "fixtures" / "capture_v2"


def test_reads_kotlin_session():
    s = ic.read_session(FIXTURE)
    assert s.header["schema"] == "signa.session/2"
    assert s.header["consent"]["video"] is True
    assert s.header["details"]["camera_side"] == "right"
    assert sorted(s.prompts) == [1, 2, 3]
    assert [c["status"] for c in s.clips] == ["kept", "missed"]
    assert s.marks == {1: {"redo"}}
    assert len(s.frames) == 10 and len(s.jpegs) == 10
    assert s.end["jpeg_frames"] == 10 and s.end["jpeg_bytes"] == 50


def test_jpeg_ranges_match_file():
    s = ic.read_session(FIXTURE)
    assert ic.check_jpegs(s) == []
    for i, j in enumerate(s.jpegs):
        assert ic.read_jpeg(s, j) == bytes([0xFF, 0xD8, i, 0xFF, 0xD9])


def test_truncated_jpeg_file_is_reported(tmp_path):
    d = tmp_path / "s"
    shutil.copytree(FIXTURE, d)
    p = d / "glasses.jpgs"
    p.write_bytes(p.read_bytes()[:-3])
    problems = ic.check_jpegs(ic.read_session(d))
    assert any("47 bytes" in x for x in problems)


def test_redo_marked_and_missed_clips_are_skipped(tmp_path):
    r = ic.write_clips(ic.read_session(FIXTURE), tmp_path)
    assert r == {"written": 0, "skipped": {"missed": 1, "marked redo": 1}}


def test_kept_clip_is_written_in_clip_format(tmp_path):
    d = tmp_path / "s"
    shutil.copytree(FIXTURE, d)
    log = d / "session.jsonl"
    log.write_text("".join(x + "\n" for x in log.read_text().splitlines() if '"type":"mark"' not in x))
    r = ic.write_clips(ic.read_session(d), tmp_path / "out")
    assert r["written"] == 1
    path = tmp_path / "out" / "water" / "20261214-120000_0001.jsonl"
    lines = [json.loads(x) for x in path.read_text().splitlines()]
    head, frames, end = lines[0], lines[1:-1], lines[-1]
    assert head["schema"] == "signa.clip/1" and head["sign"] == "water" and head["dataset"] == "SIGNA-capture"
    assert all(head["start_us"] <= f["t_us"] <= head["end_us"] for f in frames)
    assert [f["t_us"] for f in frames] == [4_000_000 + i * 80_000 for i in range(10) if 3_940_000 <= 4_000_000 + i * 80_000 <= 4_760_000]
    assert end == {"type": "end", "frames": len(frames), "frames_with_hands": sum(bool(f["hands"]) for f in frames)}
    assert head["frames"] == len(frames) and (head["w"], head["h"]) == (640, 480)


def test_reextract_needs_raw_frames(tmp_path):
    d = tmp_path / "s"
    shutil.copytree(FIXTURE, d)
    log = d / "session.jsonl"
    log.write_text("".join(x + "\n" for x in log.read_text().splitlines() if '"type":"jpeg"' not in x))
    (d / "glasses.jpgs").unlink()
    with pytest.raises(ValueError):
        ic.write_clips(ic.read_session(d), tmp_path / "out", reextract=True)
