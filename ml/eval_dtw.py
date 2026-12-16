"""Test the DTW baseline (signa_ml/dtw.py) on clip files: how often does it name the right sign?

    .venv/bin/python -I eval_dtw.py data/capture_clips
    .venv/bin/python -I eval_dtw.py data/include/landmarks --signs "Doctor,Time,Hour,Today,Key"

Reads every signa.clip/1 file under the given folders (INCLUDE extraction or import_capture.py
output). Each clip is held out in turn and matched against the others; it never sees itself.

Split: clips from the same capture session are never used to match each other ("session") when
there are at least two sessions, so a sign is always recognised from a different session. With one
session, or for INCLUDE (no signer IDs, R1 §6), it falls back to leave-one-clip-out ("clip"): then
the same signer and setup can be on both sides and the number is **optimistic**. The output says
which split was used.
"""
from __future__ import annotations

import argparse
import json
import statistics
import sys
from collections import Counter, defaultdict
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from signa_ml.dtw import DtwConfig, Sequence, classify, sequence  # noqa: E402


def load(roots: list[Path], signs: set[str] | None, config: DtwConfig) -> list[tuple[str, str, str, Sequence]]:
    """(sign, group, file name, sequence) for every clip; group is the session ID or the file itself."""
    clips = []
    for root in roots:
        for f in sorted(root.rglob("*.jsonl")):
            with f.open() as fh:
                lines = [json.loads(x) for x in fh if x.strip()]
            if not lines or lines[0].get("type") != "clip":
                continue
            sign = lines[0]["sign"]
            if signs and sign.lower() not in signs:
                continue
            group = lines[0].get("session_id") or str(f)
            clips.append((sign, group, f.name, sequence([x for x in lines if x.get("type") == "frame"], config)))
    return clips


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("roots", nargs="+", type=Path)
    ap.add_argument("--signs", help="comma-separated sign names to keep (default: all)")
    ap.add_argument("--split", choices=["auto", "session", "clip"], default="auto")
    ap.add_argument("--max-fps", type=float, default=DtwConfig().max_fps)
    args = ap.parse_args()

    config = DtwConfig(max_fps=args.max_fps)
    signs = {s.strip().lower() for s in args.signs.split(",")} if args.signs else None
    clips = load(args.roots, signs, config)
    empty = [c for c in clips if len(c[3]) == 0]
    clips = [c for c in clips if len(c[3]) > 0]
    groups = {c[1] for c in clips}
    split = args.split if args.split != "auto" else ("session" if len(groups) >= 2 and len(groups) < len(clips) else "clip")

    per_sign = Counter(c[0] for c in clips)
    print(f"{len(clips)} clips, {len(per_sign)} signs, {len(groups)} groups; split: {split}"
          + ("  (optimistic: same signer/setup on both sides)" if split == "clip" else ""))
    if empty:
        print(f"skipped {len(empty)} clips with no hand in any frame")
    lonely = [s for s, n in per_sign.items() if n < 2]
    if lonely:
        print(f"WARNING only 1 clip for: {', '.join(sorted(lonely))}; they can never be matched correctly")
    if len(per_sign) < 2:
        print("Need at least 2 signs to test anything.")
        return

    right = top3 = 0
    by_sign: dict[str, list[bool]] = defaultdict(list)
    confusions: Counter = Counter()
    conf_ok, conf_bad = [], []
    for i, (sign, group, name, seq) in enumerate(clips):
        refs = [(s, q) for j, (s, g, _, q) in enumerate(clips) if j != i and (split == "clip" or g != group)]
        m = classify(seq, refs, config)
        ok = m.label == sign
        right += ok
        top3 += sign in [lab for lab, _ in m.ranking[:3]]
        by_sign[sign].append(ok)
        (conf_ok if ok else conf_bad).append(m.confidence)
        if not ok:
            confusions[(sign, m.label)] += 1

    n = len(clips)
    print(f"\ntop-1 correct: {right}/{n} = {right / n:.0%}    top-3: {top3}/{n} = {top3 / n:.0%}    chance: {1 / len(per_sign):.0%}")
    if conf_ok:
        print(f"confidence when right: median {statistics.median(conf_ok):.2f}")
    if conf_bad:
        print(f"confidence when wrong: median {statistics.median(conf_bad):.2f}, max {max(conf_bad):.2f}")
    print("\nper sign:")
    for s in sorted(by_sign):
        r = by_sign[s]
        print(f"  {s:<20} {sum(r)}/{len(r)}")
    if confusions:
        print("\nmistakes (true -> guessed):")
        for (t, g), k in confusions.most_common(15):
            print(f"  {t} -> {g}: {k}")


if __name__ == "__main__":
    main()
