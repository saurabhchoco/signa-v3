"""Writes the INPUT frames of tests/fixtures/hand_normalizer_v1.json (deterministic).

The expected outputs are then written by the Kotlin normaliser, so the fixture is the app's truth:
  SIGNA_WRITE_NORMALIZER_FIXTURE=1 ./gradlew :app:testDebugUnitTest --tests '*HandNormalizerFixtureTest*'
(run in android/). Both the Kotlin and the Python tests then check against this one file.
"""
import json
import math
import random
from pathlib import Path

OUT = Path(__file__).parent / "fixtures" / "hand_normalizer_v1.json"

# A rough open right hand, palm to camera, in image fractions (wrist at bottom).
BASE = [(0.50, 0.80, 0.0), (0.44, 0.76, -0.01), (0.40, 0.70, -0.02), (0.37, 0.65, -0.03), (0.35, 0.61, -0.04),
        (0.45, 0.62, -0.01), (0.44, 0.54, -0.02), (0.44, 0.49, -0.03), (0.44, 0.45, -0.04),
        (0.50, 0.61, -0.01), (0.50, 0.52, -0.02), (0.50, 0.47, -0.03), (0.50, 0.43, -0.04),
        (0.55, 0.62, -0.01), (0.56, 0.54, -0.02), (0.56, 0.49, -0.03), (0.56, 0.46, -0.04),
        (0.59, 0.65, -0.01), (0.61, 0.59, -0.02), (0.62, 0.55, -0.03), (0.63, 0.52, -0.04)]


def r5(v):
    return round(v, 5)


def hand(rng, side, score=None, mirror=False, angle=None, scale=None, shift=None, jitter=0.01):
    a = rng.uniform(-math.pi, math.pi) if angle is None else angle
    s = rng.uniform(0.4, 1.6) if scale is None else scale
    dx, dy = (rng.uniform(-0.2, 0.2), rng.uniform(-0.2, 0.2)) if shift is None else shift
    pts = []
    for x, y, z in BASE:
        x, y = x - 0.5, y - 0.8
        if mirror:
            x = -x
        x, y = x * math.cos(a) - y * math.sin(a), x * math.sin(a) + y * math.cos(a)
        pts.append([r5(0.5 + dx + s * x + rng.gauss(0, jitter)), r5(0.6 + dy + s * y + rng.gauss(0, jitter)),
                    r5(s * z + rng.gauss(0, jitter / 2))])
    return {"side": side, "score": r5(rng.uniform(0.5, 1.0) if score is None else score), "lm": pts}


def main():
    rng = random.Random(20261214)
    frames = []
    t = 0

    def add(w, h, hands, note):
        nonlocal t
        t += 33_333
        frames.append({"note": note, "t_us": t, "w": w, "h": h, "hands": hands})

    for w, h in [(640, 480), (480, 640), (1280, 720), (320, 240), (100, 100)]:
        for _ in range(6):
            add(w, h, [hand(rng, "Right")], "one right hand")
            add(w, h, [hand(rng, "Left", mirror=True)], "one left hand")
            add(w, h, [hand(rng, "Right"), hand(rng, "Left", mirror=True)], "two hands")
    add(640, 480, [], "no hands")
    add(640, 480, [hand(rng, "Unknown")], "unknown side takes the right slot")
    add(640, 480, [hand(rng, "Right", score=0.9), hand(rng, "Right", score=0.7)], "two rights: lower score takes left slot")
    add(640, 480, [hand(rng, "Left", score=0.6, mirror=True), hand(rng, "Left", score=0.95, mirror=True)], "two lefts")
    add(640, 480, [hand(rng, "Left", score=0.8, mirror=True), hand(rng, "Unknown", score=0.9)], "unknown fills right")
    add(640, 480, [hand(rng, "Right", score=0.8), hand(rng, "Right", score=0.8)], "equal scores: input order kept")
    add(640, 480, [{"side": "Right", "score": 0.9, "lm": [[0.5, 0.5, 0.0]] * 21}], "degenerate hand dropped")
    add(640, 480, [{"side": "Right", "score": 0.9, "lm": [[0.5, 0.5, 0.0]] * 21}, hand(rng, "Left", mirror=True)],
        "degenerate right dropped, left kept")
    add(0, 480, [hand(rng, "Right")], "invalid image size: hand dropped")
    flat = hand(rng, "Right", angle=0.0, scale=1.0, shift=(0, 0), jitter=0.0)
    for i in (5, 17):  # index and pinky knuckles in line with the wrist -> palm edge-on
        flat["lm"][i] = [0.5, r5(0.8 - 0.18 * (1 if i == 5 else 2) / 2), 0.0]
    add(640, 480, [flat], "edge-on palm: zero normal")
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps({"normalizer_version": 1, "tolerance": 1e-4, "frames": frames, "expected": None}, indent=1) + "\n")
    print(f"wrote {len(frames)} frames to {OUT}")


if __name__ == "__main__":
    main()
