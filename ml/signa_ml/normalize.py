"""Python port of the app's HandNormalizer v1 (android/.../gesture/HandNormalizer.kt, M1 §3.4).

Must give the same output as the Kotlin version: tests/test_normalize.py checks both against the
shared fixture tests/fixtures/hand_normalizer_v1.json (task R1 §4.2, agreement within 1e-4).
Change this only together with the Kotlin version, and bump VERSION in both.

Input is a `frame` line of the signa.session/1 log format (a dict): "w", "h", and "hands", each hand
{"side": "Left"|"Right"|"Unknown", "score": float, "lm": 21 × [x, y, z]} in MediaPipe coordinates.
"""
from __future__ import annotations

import math
from dataclasses import dataclass

VERSION = 1

WRIST, INDEX_MCP, MIDDLE_MCP, PINKY_MCP = 0, 5, 9, 17
MIN_PALM_SIZE = 1e-4  # below this palm size (image-height units) the hand is degenerate

Vec = tuple[float, float, float]


def _sub(a: Vec, b: Vec) -> Vec:
    return (a[0] - b[0], a[1] - b[1], a[2] - b[2])


def _len(a: Vec) -> float:
    return math.sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2])


def _cross(a: Vec, b: Vec) -> Vec:
    return (a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])


@dataclass(frozen=True)
class NormalizedHand:
    """Same fields and meaning as the Kotlin NormalizedHand (see its KDoc)."""
    side: str
    score: float
    points: list[Vec]  # 21 points, wrist at origin, divided by palm_size, rotation kept
    palm_size: float
    wrist: Vec  # image-height units
    palm_normal: Vec  # (0, 0, 0) if the palm is edge-on
    wrist_angle_rad: float  # 0 = fingers up, positive = towards image right


@dataclass(frozen=True)
class NormalizedFrame:
    t_us: int
    right: NormalizedHand | None
    left: NormalizedHand | None


def normalize_hand(hand: dict, image_width: int, image_height: int) -> NormalizedHand | None:
    """Returns None if the hand is degenerate or the image size is invalid."""
    if image_width <= 0 or image_height <= 0:
        return None
    aspect = image_width / image_height
    p = [(x * aspect, y, z * aspect) for x, y, z in hand["lm"]]
    wrist = p[WRIST]
    palm = (_len(_sub(p[INDEX_MCP], wrist)) + _len(_sub(p[MIDDLE_MCP], wrist)) + _len(_sub(p[PINKY_MCP], wrist))) / 3
    if not palm > MIN_PALM_SIZE:
        return None
    # Right hand: (index - wrist) x (pinky - wrist) points out of the palm; a left hand is mirrored.
    cross = _cross(_sub(p[INDEX_MCP], wrist), _sub(p[PINKY_MCP], wrist))
    n = _len(cross)
    side = hand["side"]
    if n <= 1e-9:
        normal: Vec = (0.0, 0.0, 0.0)
    elif side == "Left":
        normal = (-cross[0] / n, -cross[1] / n, -cross[2] / n)
    else:
        normal = (cross[0] / n, cross[1] / n, cross[2] / n)
    up = _sub(p[MIDDLE_MCP], wrist)
    return NormalizedHand(
        side=side,
        score=hand["score"],
        points=[((q[0] - wrist[0]) / palm, (q[1] - wrist[1]) / palm, (q[2] - wrist[2]) / palm) for q in p],
        palm_size=palm,
        wrist=wrist,
        palm_normal=normal,
        wrist_angle_rad=math.atan2(up[0], -up[1]),
    )


def normalize_frame(frame: dict) -> NormalizedFrame:
    """Normalizes every hand and assigns right/left slots exactly as the Kotlin version: by score,
    a second hand with an already-taken side (or an Unknown hand) takes the free slot."""
    hands = [h for h in (normalize_hand(x, frame["w"], frame["h"]) for x in frame["hands"]) if h is not None]
    hands.sort(key=lambda h: h.score, reverse=True)  # stable, like Kotlin's sortedByDescending
    right = left = None
    rest = []
    for h in hands:
        if h.side == "Right" and right is None:
            right = h
        elif h.side == "Left" and left is None:
            left = h
        else:
            rest.append(h)
    for h in rest:
        if right is None:
            right = h
        elif left is None:
            left = h
    return NormalizedFrame(frame.get("t_us", 0), right, left)
