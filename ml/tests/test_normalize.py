"""The Python normaliser must match the app's Kotlin HandNormalizer (task R1 §4.2).

Expected outputs in the fixture were written by the Kotlin code (see HandNormalizerFixtureTest.kt);
the Kotlin test checks the same file, so passing both means the two agree within the tolerance.
"""
import json
from pathlib import Path

import pytest

from signa_ml.normalize import VERSION, normalize_frame

FIXTURE = json.loads((Path(__file__).parent / "fixtures" / "hand_normalizer_v1.json").read_text())
TOL = FIXTURE["tolerance"]


def close_vec(want, got):
    assert len(want) == len(got) == 3
    for a, b in zip(want, got):
        assert b == pytest.approx(a, abs=TOL)


def check(want, got):
    if want is None:
        assert got is None
        return
    assert got is not None
    assert got.side == want["side"]
    assert got.palm_size == pytest.approx(want["palm_size"], abs=TOL)
    assert got.wrist_angle_rad == pytest.approx(want["wrist_angle_rad"], abs=TOL)
    close_vec(want["wrist"], got.wrist)
    close_vec(want["palm_normal"], got.palm_normal)
    assert len(got.points) == 21
    for w, g in zip(want["points"], got.points):
        close_vec(w, g)


def test_version_matches_fixture():
    assert VERSION == FIXTURE["normalizer_version"]


def test_fixture_has_kotlin_outputs():
    assert FIXTURE["expected"] is not None and len(FIXTURE["expected"]) == len(FIXTURE["frames"])


@pytest.mark.parametrize("i", range(len(FIXTURE["frames"])), ids=lambda i: f"{i}-{FIXTURE['frames'][i]['note']}")
def test_matches_kotlin(i):
    out = normalize_frame(FIXTURE["frames"][i])
    want = FIXTURE["expected"][i]
    check(want["right"], out.right)
    check(want["left"], out.left)
