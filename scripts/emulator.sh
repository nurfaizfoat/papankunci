#!/usr/bin/env bash
# Boot an API 36 emulator, build the debug APK for x86_64 and install it.
#
# The emulator window is shown on screen by default, so you can watch the
# keyboard while developing. Set HEADLESS=1 to hide it (CI, remote shells).
#
# Play requires targetSdk 36, and an API 35/36 phone is not always at hand, so
# this is the cheapest way to exercise edge-to-edge, predictive back and the
# keyboard's window insets on the version Play will judge. The sherpa-onnx AAR
# ships x86_64, so the recogniser runs in the emulator too.
#
# Set AVD=<name> to use a different virtual device, ADB_SERIAL=<serial> to
# reuse an emulator that is already booted, or EMULATOR_GPU=<mode> to override
# the emulator's GPU backend (host when windowed, swiftshader_indirect when
# headless).
set -eu

ROOT="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
# shellcheck source=android-env.sh
. "$ROOT/scripts/android-env.sh"

AVD="${AVD:-papankunci-api36}"
IMAGE="system-images;android-36;google_apis;x86_64"
# avdmanager and the emulator both honour ANDROID_AVD_HOME; newer cmdline-tools
# default to ~/.config/.android/avd while the emulator defaults to ~/.android/avd,
# so pin both to the same place.
AVD_HOME="${ANDROID_AVD_HOME:-$HOME/.android/avd}"
mkdir -p "$AVD_HOME"
export ANDROID_AVD_HOME="$AVD_HOME"

if [ ! -x "$ANDROID_HOME/emulator/emulator" ] \
    || [ ! -d "$ANDROID_HOME/system-images/android-36/google_apis/x86_64" ]; then
  printf 'Installing the emulator and the API 36 system image (about 2 GB)...\n'
  yes | sdkmanager --install emulator "$IMAGE"
fi

if ! avdmanager list avd 2>/dev/null | grep -q "Name: $AVD$"; then
  printf 'Creating %s\n' "$AVD"
  # Newer system images ship no devices.xml, so avdmanager prints a harmless
  # warning while it falls back to its bundled device profiles.
  echo no | avdmanager create avd -n "$AVD" -k "$IMAGE" -d pixel_6 2>/dev/null
  CONFIG="$AVD_HOME/$AVD.avd/config.ini"
  if [ ! -f "$CONFIG" ]; then
    printf 'avdmanager did not create %s\n' "$CONFIG" >&2
    exit 1
  fi
  # A hardware keyboard suppresses the on-screen keyboard, so turn it off.
  if grep -q '^hw.keyboard=' "$CONFIG"; then
    sed -i 's/^hw.keyboard=.*/hw.keyboard=no/' "$CONFIG"
  else
    printf 'hw.keyboard=no\n' >>"$CONFIG"
  fi
fi

SERIAL="${ADB_SERIAL:-$(adb devices | awk '$2 == "device" && $1 ~ /^emulator-/ {print $1; exit}')}"
if [ -z "$SERIAL" ]; then
  HEADLESS="${HEADLESS:-0}"
  if [ "$HEADLESS" = 1 ]; then
    printf 'Booting %s (headless)...\n' "$AVD"
    WINDOW=(-no-window)
    GPU="${EMULATOR_GPU:-swiftshader_indirect}"
  else
    printf 'Booting %s (window)...\n' "$AVD"
    WINDOW=()
    GPU="${EMULATOR_GPU:-host}"
  fi
  "$ANDROID_HOME/emulator/emulator" -avd "$AVD" \
    "${WINDOW[@]}" -no-snapshot -no-boot-anim -allow-host-audio \
    -gpu "$GPU" >"${TMPDIR:-/tmp}/papankunci-emulator.log" 2>&1 &
  until [ -n "$SERIAL" ]; do
    sleep 1
    SERIAL="$(adb devices | awk '$2 == "device" && $1 ~ /^emulator-/ {print $1; exit}')"
  done
fi

printf 'Waiting for %s to finish booting...\n' "$SERIAL"
until [ "$(adb -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do
  sleep 2
done

cd "$ROOT"
./gradlew :app:assembleDebug -PemulatorAbi
adb -s "$SERIAL" install -r app/build/outputs/apk/debug/app-debug.apk

IME=com.nurfaizfoat.papankunci/.PapankunciImeService
# A fresh install can take a moment to appear in the IME list.
for _ in 1 2 3; do
  adb -s "$SERIAL" shell ime enable "$IME" >/dev/null 2>&1 && break
  sleep 2
done
adb -s "$SERIAL" shell ime set "$IME" >/dev/null

cat <<NEXT

Ready on $SERIAL.
  Settings screen:  adb -s $SERIAL shell am start -n com.nurfaizfoat.papankunci/.SettingsActivity
  Screenshot:       adb -s $SERIAL exec-out screencap -p > shot.png
  Logs:             adb -s $SERIAL logcat
  Stop:             adb -s $SERIAL emu kill

Grant the microphone permission and open a text field to try the keyboard. The
host microphone is passed through where the emulator supports it, and the 52 MB
model downloads inside the emulator on first use.
NEXT
