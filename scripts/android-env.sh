#!/usr/bin/env bash
# Source this file in Bash. It changes only the current shell's environment.
if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
  printf 'Use: source scripts/android-env.sh\n' >&2
  exit 1
fi

if [[ ! -x "${SCICOM_JAVA_HOME:-$HOME/.local/opt/temurin-21-jdk}/bin/javac" ]]; then
  printf 'This project needs JDK 21. Set SCICOM_JAVA_HOME to its installation directory.\n' >&2
  return 1
fi

if [[ ! -x "${SCICOM_ANDROID_HOME:-$HOME/Android/Sdk}/cmdline-tools/22.0/bin/sdkmanager" ]]; then
  printf 'Android SDK command-line tools 22.0 are missing. Set SCICOM_ANDROID_HOME if needed.\n' >&2
  return 1
fi

export JAVA_HOME="${SCICOM_JAVA_HOME:-$HOME/.local/opt/temurin-21-jdk}"
export ANDROID_HOME="${SCICOM_ANDROID_HOME:-$HOME/Android/Sdk}"
if [[ -v ANDROID_SDK_ROOT ]]; then
  export ANDROID_SDK_ROOT="$ANDROID_HOME"
fi

case ":$PATH:" in
  *":$ANDROID_HOME/cmdline-tools/22.0/bin:"*) ;;
  *) export PATH="$ANDROID_HOME/cmdline-tools/22.0/bin:$PATH" ;;
esac
case ":$PATH:" in
  *":$JAVA_HOME/bin:"*) ;;
  *) export PATH="$JAVA_HOME/bin:$PATH" ;;
esac
