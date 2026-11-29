#!/usr/bin/env bash
# Builds the native render tool and regenerates protocol/render-vectors.json (+ ASCII previews in docs).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$(mktemp -d)"
g++ -std=c++11 -O1 -I"$ROOT/firmware/lib/edith_core" "$ROOT"/firmware/lib/edith_core/*.cpp \
    "$ROOT/firmware/tools/render_vectors.cpp" -o "$OUT/render_vectors"
"$OUT/render_vectors" > "$ROOT/protocol/render-vectors.json"
python3 "$ROOT/scripts/oled_preview.py" "$ROOT/protocol/render-vectors.json" > "$ROOT/docs/oled-screens.md"
echo "wrote protocol/render-vectors.json and docs/oled-screens.md"
