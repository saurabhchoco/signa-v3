"""DTW nearest-neighbour baseline (task R1 §4, step 1): no training, numpy only.

A clip becomes a sequence of frames. Each frame keeps, for the right and the left hand slot (as
assigned by normalize_frame), whether the hand is there, its normalised shape (21 points, wrist at
the origin, in palm sizes) and where its wrist is in the image (image-height units, from the image
centre). The wrist position is what carries the movement: the shape alone ignores where the hand goes.

Two clips are compared with dynamic time warping (DTW), so the same sign signed faster or slower
still lines up. A new clip gets the label of the nearest stored clip. Confidence is the margin to the
nearest clip of a *different* sign, (d2 - d1) / d2, as in the app's TemplateRecognizer.
"""
from __future__ import annotations

from dataclasses import dataclass

import numpy as np

from .normalize import normalize_frame


@dataclass(frozen=True)
class DtwConfig:
    """Starting values, **not tuned on data**."""
    pos_weight: float = 5.0  # wrist distance of 0.2 image heights costs as much as 1 palm size of shape
    missing_cost: float = 1.5  # one clip has the hand in this slot, the other doesn't
    max_fps: float = 8.0  # frames closer together than this are dropped (INCLUDE is 25 fps, glasses ~7)


@dataclass(frozen=True)
class Sequence:
    """One clip as arrays. T = frames kept."""
    present: np.ndarray  # (T, 2) bool, slot 0 = right, 1 = left
    shape: np.ndarray  # (T, 2, 21, 3) normalised points, zeros where absent
    wrist: np.ndarray  # (T, 2, 2) wrist x, y from the image centre, zeros where absent

    def __len__(self) -> int:
        return self.present.shape[0]


def sequence(frames: list[dict], config: DtwConfig = DtwConfig()) -> Sequence:
    """Frame lines (signa.session/1) of one clip to a Sequence.

    Frames are thinned to at most config.max_fps, then leading and trailing frames without any hand
    are dropped. A clip with no hand at all gives an empty Sequence.
    """
    kept: list[dict] = []
    min_gap_us = 1e6 / config.max_fps * 0.9 if config.max_fps > 0 else 0
    for f in frames:
        if not kept or f["t_us"] - kept[-1]["t_us"] >= min_gap_us:
            kept.append(f)
    t = len(kept)
    present = np.zeros((t, 2), bool)
    shape = np.zeros((t, 2, 21, 3))
    wrist = np.zeros((t, 2, 2))
    for i, f in enumerate(kept):
        n = normalize_frame(f)
        half_width = f["w"] / f["h"] / 2
        for slot, hand in enumerate((n.right, n.left)):
            if hand is None:
                continue
            present[i, slot] = True
            shape[i, slot] = hand.points
            wrist[i, slot] = (hand.wrist[0] - half_width, hand.wrist[1] - 0.5)
    any_hand = present.any(axis=1)
    if not any_hand.any():
        return Sequence(present[:0], shape[:0], wrist[:0])
    first, last = int(np.argmax(any_hand)), t - int(np.argmax(any_hand[::-1]))
    return Sequence(present[first:last], shape[first:last], wrist[first:last])


def frame_costs(a: Sequence, b: Sequence, config: DtwConfig = DtwConfig()) -> np.ndarray:
    """(len(a), len(b)) cost of matching each frame of a with each frame of b."""
    both = a.present[:, None, :] & b.present[None, :, :]  # (Ta, Tb, 2)
    one = a.present[:, None, :] ^ b.present[None, :, :]
    shape = np.linalg.norm(a.shape[:, None] - b.shape[None], axis=-1).mean(axis=-1)  # (Ta, Tb, 2)
    pos = np.linalg.norm(a.wrist[:, None] - b.wrist[None], axis=-1)
    per_slot = np.where(both, shape + config.pos_weight * pos, 0.0) + np.where(one, config.missing_cost, 0.0)
    return per_slot.sum(axis=-1)


def dtw_distance(a: Sequence, b: Sequence, config: DtwConfig = DtwConfig()) -> float:
    """DTW over frame_costs, divided by the warping path length so long and short clips compare.
    Infinite if either clip is empty."""
    if len(a) == 0 or len(b) == 0:
        return float("inf")
    c = frame_costs(a, b, config)
    ta, tb = c.shape
    cost = np.full((ta + 1, tb + 1), np.inf)
    steps = np.zeros((ta + 1, tb + 1), int)
    cost[0, 0] = 0.0
    for i in range(1, ta + 1):
        for j in range(1, tb + 1):
            # predecessors: match (diagonal), repeat a frame of b, repeat a frame of a
            options = ((cost[i - 1, j - 1], steps[i - 1, j - 1]), (cost[i - 1, j], steps[i - 1, j]), (cost[i, j - 1], steps[i, j - 1]))
            best, n = min(options, key=lambda o: o[0])
            cost[i, j] = best + c[i - 1, j - 1]
            steps[i, j] = n + 1
    return float(cost[ta, tb] / steps[ta, tb])


@dataclass(frozen=True)
class Match:
    label: str | None  # None when there is nothing to compare with
    confidence: float  # margin to the nearest other sign, 0..1
    distance: float
    ranking: list[tuple[str, float]]  # every sign by its nearest clip, nearest first


def classify(query: Sequence, references: list[tuple[str, Sequence]], config: DtwConfig = DtwConfig()) -> Match:
    """Nearest-neighbour over references (label, sequence)."""
    best: dict[str, float] = {}
    for label, ref in references:
        d = dtw_distance(query, ref, config)
        if d < best.get(label, float("inf")):
            best[label] = d
    ranking = sorted(((lab, d) for lab, d in best.items() if np.isfinite(d)), key=lambda x: x[1])
    if not ranking:
        return Match(None, 0.0, float("inf"), [])
    label, d1 = ranking[0]
    if len(ranking) == 1:
        return Match(label, 1.0, d1, ranking)  # a lone sign: nothing to be confused with
    d2 = ranking[1][1]
    return Match(label, (d2 - d1) / d2 if d2 > 0 else 0.0, d1, ranking)
