#!/usr/bin/env bash
# Copy guided capture sessions (task D1) from the app to the Mac and check each one.
#
#   tools/pull_capture.sh            # the only connected device/emulator
#   ANDROID_SERIAL=emulator-5554 tools/pull_capture.sh
#
# Sessions go to ml/data/capture/<session_id>/ (git-ignored). Sessions already on the Mac with the
# same file sizes are skipped. Each pulled session is checked with ml/import_capture.py's checks
# (raw-frame byte ranges, end line). Nothing is deleted on the device: delete there by hand once
# the Mac copy is checked and backed up.
set -euo pipefail

REPO="$(cd "$(dirname "$0")/.." && pwd)"
REMOTE=/sdcard/Android/data/com.signa/files/capture
LOCAL="$REPO/ml/data/capture"
PY="$REPO/ml/.venv/bin/python"
mkdir -p "$LOCAL"

sessions=$(adb shell "ls $REMOTE 2>/dev/null" | tr -d '\r' || true)
if [ -z "$sessions" ]; then
  echo "No capture sessions on the device ($REMOTE)."
  exit 0
fi

# A missing file (glasses.jpgs in a landmarks-only session) gives "" on both sides, not an error.
remote_size() { adb shell "stat -c %s '$REMOTE/$1/$2' 2>/dev/null" | tr -d '\r' || true; }
local_size() { [ -f "$LOCAL/$1/$2" ] && stat -f %z "$LOCAL/$1/$2" || echo ""; }

status=0
for s in $sessions; do
  [[ "$s" =~ ^[0-9]{8}-[0-9]{6}$ ]] || { echo "$s: skipped (not a session folder)"; continue; }
  same=1
  for f in session.jsonl glasses.jpgs; do
    r=$(remote_size "$s" "$f"); l=$(local_size "$s" "$f")
    [ "$r" = "$l" ] || same=0
  done
  if [ $same = 1 ]; then
    echo "$s: already on the Mac"
    continue
  fi
  echo "$s: pulling..."
  rm -rf "$LOCAL/$s.part"
  adb pull "$REMOTE/$s" "$LOCAL/$s.part" >/dev/null
  rm -rf "$LOCAL/$s"
  mv "$LOCAL/$s.part" "$LOCAL/$s"
  for f in session.jsonl glasses.jpgs; do
    r=$(remote_size "$s" "$f"); l=$(local_size "$s" "$f")
    if [ "$r" != "$l" ]; then echo "$s: SIZE MISMATCH $f (device $r, Mac $l)"; status=1; fi
  done
  if ! "$PY" -I - "$REPO/ml" "$LOCAL/$s" <<'PYEOF'
import sys
sys.path.insert(0, sys.argv[1])
from pathlib import Path
import import_capture as ic
s = ic.read_session(Path(sys.argv[2]))
problems = ic.check_jpegs(s) + ([] if s.end else ["no end line (session not finished in the app)"])
keep, skipped = ic.usable_clips(s)
for p in problems:
    print(f"  WARNING {p}")
mb = (Path(sys.argv[2]) / ic.JPEG_FILE).stat().st_size / 1e6 if s.jpegs else 0
print(f"  {len(s.prompts)} prompts, {len(keep)} usable clips, skipped {skipped or 'none'}, {len(s.frames)} landmark frames, {len(s.jpegs)} raw frames ({mb:.0f} MB)")
sys.exit(1 if problems else 0)
PYEOF
  then status=1; fi
done
exit $status
