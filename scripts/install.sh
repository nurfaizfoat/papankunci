#!/usr/bin/env bash
# Build the debug APK and install it on the connected device or emulator.
set -eu

ROOT="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
# shellcheck source=android-env.sh
. "$ROOT/scripts/android-env.sh"

cd "$ROOT"
./gradlew :app:assembleDebug :app:testDebugUnitTest

APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
if ! adb get-state >/dev/null 2>&1; then
  printf 'No device connected. APK is ready at %s\n' "$APK"
  exit 0
fi

adb install -r "$APK"
cat <<'NEXT'

Installed. To enable the keyboard:
  1. Open Settings → System → Languages → On-screen keyboard → Manage keyboards
  2. Turn on "Scicom Keyboard"
  3. Open Scicom Keyboard once to allow the microphone, pick a dictation mode and download the model
  4. In any text field, switch to Scicom Keyboard and hold the Hold to talk button while speaking
NEXT
