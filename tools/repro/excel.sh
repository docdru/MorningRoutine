#!/bin/bash
# Reproduce the holiday Excel import crash on an emulator and print the crash log.
set -x
PKG=app.morningroutine
T="python3 tools/repro/tap.py"
crash() { echo "===== CRASH BUFFER ($1) ====="; adb logcat -b crash -d; echo "===== AndroidRuntime/HolidayImport ($1) ====="; adb logcat -d -s AndroidRuntime:E HolidayImport:W ActivityTaskManager:W; }
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n $PKG/.MainActivity; sleep 5; python3 tools/repro/tap.py "Got it"; adb shell am force-stop $PKG
echo '{"setupDone":true,"pin":"1234"}' | adb shell "run-as $PKG sh -c 'cat > files/settings.json'"
adb shell run-as $PKG cat files/settings.json
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
adb logcat -c; adb logcat -b crash -c
adb shell am start -W -n $PKG/.MainActivity --ez pin true; sleep 4
mkdir -p out
$T "Got it"
for d in 1 2 3 4; do $T $d; done
adb exec-out screencap -p > out/1-after-pin.png
$T Calendar
adb exec-out screencap -p > out/2-calendar.png
$T "Import Excel file…" --scroll 6
sleep 6
adb exec-out screencap -p > out/3-after-import-tap.png
adb shell dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity|ResumedActivity" | head
crash "after tap"
adb shell input keyevent KEYCODE_BACK; sleep 5
adb exec-out screencap -p > out/4-after-back.png
adb shell dumpsys activity activities | grep -E "ResumedActivity" | head
crash "after cancel"
# Second attempt: pick a real file from Downloads.
printf 'x' > /tmp/x.txt
$T "Import Excel file…" --scroll 6
sleep 5
adb exec-out screencap -p > out/5-picker-again.png
crash "second tap"
adb logcat -d > out/logcat.txt
exit 0
