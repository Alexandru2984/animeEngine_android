#!/usr/bin/env bash
# Run the app's instrumented tests on the one device adb sees: the APKs as
# they were built, installed and run with `am instrument`, no Gradle.
#
#   scripts/android-instrument.sh APP.apk TESTS.apk [OUT]
#
# Writes to OUT (default build/instrumented): instrumentation.txt, the
# runner's own report of every test; and, when a test fails, the device's
# log, the screenshot each failing test took as it failed
# (ScreenshotOnFailure), and one of the screen at the end. Exits 1 if any
# test failed or the run did not finish.
#
# It grants nothing: whatever a test needs from the user (drawing over other
# apps) it finds as the device has it, and checks the refusal when absent.
set -euo pipefail

app=${1:?the app APK}
tests=${2:?the test APK}
out=${3:-build/instrumented}
package=eu.animaengine.android
mkdir -p "$out"

adb install -r "$app"
adb install -r "$tests"
adb shell rm -rf "/sdcard/Android/data/$package/files/test-screenshots"

status=0
adb shell am instrument -w -r "$package.test/androidx.test.runner.AndroidJUnitRunner" \
  > "$out/instrumentation.txt" 2>&1 || status=$?
# `am instrument` exits 0 when tests fail too: its report's last lines say.
grep -q '^OK (' "$out/instrumentation.txt" || status=1

grep -E '^(OK \(|Tests run:|FAILURES|Time:)' "$out/instrumentation.txt" || true
if [ "$status" -ne 0 ]; then
  echo "--- failures"
  grep -A15 'INSTRUMENTATION_STATUS: stack=' "$out/instrumentation.txt" \
    | grep -v 'AssumptionViolatedException' | head -150 || true
  tail -5 "$out/instrumentation.txt"
  adb pull "/sdcard/Android/data/$package/files/test-screenshots" "$out/" > /dev/null 2>&1 || true
  adb exec-out screencap -p > "$out/screen-at-end.png" || true
  adb logcat -d -v threadtime > "$out/logcat.txt" || true
fi
exit "$status"
