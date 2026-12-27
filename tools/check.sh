#!/bin/bash
# The one command before a commit: formatting, the unit tests and a debug build.
#
#   tools/check.sh                                  format check, unit tests, debug APK
#   ANDROID_SERIAL=emulator-5560 tools/check.sh     the same, then the on-device checks on that emulator
#
# The on-device checks (gestures, pages, homestate, touch, drawercells, search, now) change the layout and settings while they run
# and put them back afterwards, so they run on an emulator only, never on a phone you use.
set -eu
cd "$(dirname "$0")/.."
export JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}

tools/format.sh --check >/dev/null 2>&1 || { echo "Needs formatting: run tools/format.sh" >&2; exit 1; }
./gradlew -q testDebugUnitTest assembleDebug assembleDebugAndroidTest
echo "ok: formatting, unit tests, debug and androidTest builds"

s=${ANDROID_SERIAL:-}
[ -n "$s" ] || exit 0
case $s in emulator-*) ;; *) echo "$s isn't an emulator; not running the on-device checks there" >&2; exit 1 ;; esac
adb -s "$s" install -r app/build/outputs/apk/debug/app-debug.apk >/dev/null
adb -s "$s" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk >/dev/null
adb -s "$s" shell cmd package set-home-activity dev.vulcanlauncher/.MainActivity >/dev/null
# drawercells searches with the soft keyboard up, which an emulator with a hardware keyboard otherwise never shows.
adb -s "$s" shell settings put secure show_ime_with_hard_keyboard 1
bad=0
for check in gestures pages homestate touch drawercells search importer now; do
    adb -s "$s" shell input keyevent KEYCODE_HOME; sleep 3
    out=$(adb -s "$s" shell am instrument -w -r -e check "$check" dev.vulcanlauncher.test/dev.vulcanlauncher.DeviceCheck)
    if echo "$out" | grep -q "INSTRUMENTATION_CODE: -1"; then echo "ok: $check"
    else echo "FAILED: $check"; echo "$out" | grep -iE "fail|crash|exception" | head -20; bad=1; fi
done
exit $bad
