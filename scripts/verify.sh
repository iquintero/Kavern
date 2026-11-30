#!/usr/bin/env bash
# Runs the checks a change has to pass before it is committed.
#
#   scripts/verify.sh           the CI checks, then the instrumented tests on the connected emulator or device
#   scripts/verify.sh --fast    only the CI checks (spotless, detekt, unit tests)
#   scripts/verify.sh --ui      only the instrumented tests, optionally narrowed with --class com.iquintero.kavern.SomeTest
#
# The instrumented tests (app/src/androidTest) need an emulator or device. They run in the owner user (user 0), which has
# no Kavita data of its own, so they leave the sign-in of the other emulator users alone.
set -euo pipefail
cd "$(dirname "$0")/.."

export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk}"
export PATH="$PATH:${ANDROID_HOME:-/opt/android-sdk}/platform-tools"

mode=all
class=""
while [ $# -gt 0 ]; do
  case "$1" in
    --fast) mode=fast ;;
    --ui) mode=ui ;;
    --class) class="$2"; shift ;;
    *) echo "unknown option: $1" >&2; exit 2 ;;
  esac
  shift
done

if [ "$mode" != ui ]; then
  ./gradlew spotlessCheck detekt testDebugUnitTest
fi

if [ "$mode" != fast ]; then
  if ! adb devices | grep -q "device$"; then
    echo "No emulator or device is connected, so the instrumented tests were not run." >&2
    [ "$mode" = ui ] && exit 1
    exit 0
  fi
  adb shell am switch-user 0 >/dev/null 2>&1 || true
  args=()
  [ -n "$class" ] && args+=("-Pandroid.testInstrumentationRunnerArguments.class=$class")
  ./gradlew connectedDebugAndroidTest "${args[@]}"
fi
echo "All checks passed."
