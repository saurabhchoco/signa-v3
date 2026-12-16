import math
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from signa_ml.dtw import DtwConfig, classify, dtw_distance, frame_costs, sequence  # noqa: E402

# A plausible right hand: 21 points around the wrist (image units), fingers pointing up.
TEMPLATE = [(0.0, 0.0)] + [(dx * 0.01, -0.03 - k * 0.015) for dx in (2, 1, 0, -1, -2) for k in range(4)]


def hand(x: float, y: float, side: str = "Right", spread: float = 1.0) -> dict:
    return {"side": side, "score": 0.9, "lm": [[x + px * spread, y + py, 0.0] for px, py in TEMPLATE]}


def frame(t_s: float, *hands: dict) -> dict:
    return {"type": "frame", "t_us": int(t_s * 1e6), "w": 640, "h": 480, "hands": list(hands)}


def path(points: list[tuple[float, float]], fps: float = 8.0, **kw) -> list[dict]:
    return [frame(i / fps, hand(x, y, **kw)) for i, (x, y) in enumerate(points)]


DOWN = [(0.5, 0.3 + 0.05 * i) for i in range(8)]
RIGHT = [(0.3 + 0.05 * i, 0.5) for i in range(8)]


def test_same_clip_has_zero_distance():
    s = sequence(path(DOWN))
    assert len(s) == 8
    assert dtw_distance(s, s) == 0.0


def test_slower_signing_still_matches():
    slow = [p for p in DOWN for _ in range(2)]  # every position held twice as long
    assert dtw_distance(sequence(path(DOWN)), sequence(path(slow, fps=16.0), DtwConfig(max_fps=0))) == 0.0


def test_movement_counts_even_with_the_same_hand_shape():
    down, right = sequence(path(DOWN)), sequence(path(RIGHT))
    assert dtw_distance(down, right) > 0.5
    refs = [("down", down), ("right", right)]
    query = sequence(path([(x + 0.01, y) for x, y in DOWN]))  # slightly shifted copy of DOWN
    m = classify(query, refs)
    assert m.label == "down"
    assert 0 < m.confidence <= 1
    assert [lab for lab, _ in m.ranking] == ["down", "right"]


def test_hand_shape_counts_when_the_movement_is_the_same():
    a, b = sequence(path(DOWN)), sequence(path(DOWN, spread=2.0))
    assert dtw_distance(a, b) > 0.1


def test_a_missing_hand_costs_missing_cost():
    one = sequence([frame(0, hand(0.5, 0.5))])
    two = sequence([frame(0, hand(0.5, 0.5), hand(0.3, 0.5, side="Left"))])
    c = frame_costs(one, two)
    assert math.isclose(c[0, 0], DtwConfig().missing_cost)


def test_frames_without_hands_at_the_ends_are_trimmed_and_fps_is_capped():
    frames = [frame(0.0)] + path(DOWN, fps=25.0) + [frame(1.0)]
    # shift the hand frames by 0.04 s so the empty first frame comes first
    for f in frames[1:-1]:
        f["t_us"] += 40_000
    s = sequence(frames, DtwConfig(max_fps=8.0))
    assert s.present.any(axis=1).all()  # no empty frame left at either end
    assert len(s) < len(DOWN)  # 25 fps thinned to about 8 fps


def test_clip_without_hands_is_empty_and_never_matches():
    empty = sequence([frame(0.0), frame(0.2)])
    assert len(empty) == 0
    assert dtw_distance(empty, sequence(path(DOWN))) == float("inf")
    assert classify(empty, [("down", sequence(path(DOWN)))]).label is None


def test_a_lone_sign_gets_full_confidence():
    s = sequence(path(DOWN))
    assert classify(s, [("down", s)]).confidence == 1.0
