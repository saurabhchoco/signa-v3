#!/bin/sh
# Builds and runs the C protocol test on the host. Usage: protocol/c/test/run.sh
set -e
ROOT="$(cd "$(dirname "$0")/../../.." && pwd)"
OUT="${TMPDIR:-/tmp}/signa_protocol_test"
cc -std=c99 -Wall -Wextra -Werror -o "$OUT" "$ROOT/protocol/c/test/test_vectors.c" "$ROOT/protocol/c/signa_protocol/signa_protocol.c"
"$OUT" "$ROOT/protocol/test-vectors/v1.txt"
