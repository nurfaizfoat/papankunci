#!/usr/bin/env bash
# Offline fallback for the sherpa-onnx Android AAR.
# Use this when JitPack is unreachable: it drops the release AAR into app/libs/,
# and app/build.gradle.kts picks it up instead of the JitPack artifact.
set -eu

ROOT="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
VERSION="${1:-2.0.3}"
URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/v${VERSION}/sherpa-onnx-${VERSION}.aar"
DEST="$ROOT/app/libs/sherpa-onnx.aar"

mkdir -p "$ROOT/app/libs"
printf 'Downloading %s\n' "$URL"
curl -fL --progress-bar -o "$DEST.tmp" "$URL"
mv "$DEST.tmp" "$DEST"
printf 'Wrote %s (%s MB)\n' "$DEST" "$(du -m "$DEST" | cut -f1)"
