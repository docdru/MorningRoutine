#!/bin/bash
# Reproduce the holiday Excel import crash on an emulator and print the crash log.
set -x
PKG=app.morningroutine
T="python3 tools/repro/tap.py"
crash() { echo "===== CRASH BUFFER ($1) ====="; adb logcat -b crash -d; echo "===== AndroidRuntime/HolidayImport ($1) ====="; adb logcat -d -s AndroidRuntime:E HolidayImport:W ActivityTaskManager:W; }
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n $PKG/.MainActivity; sleep 5; python3 tools/repro/tap.py "Got it"; adb shell am force-stop $PKG
echo '{"setupDone":true,"pin":"1234","municipality":"Männedorf"}' | adb shell "run-as $PKG sh -c 'cat > files/settings.json'"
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
# Second attempt: pick the canton's real file from Downloads.
F=schulferien_ganzer_kanton_2026_2027.xlsx
curl -sSfL -o /tmp/$F "https://www.zh.ch/content/dam/zhweb/bilder-dokumente/themen/bildung/bildungssystem/schulferien/volksschulen/$F"
ls -l /tmp/$F; file /tmp/$F; unzip -l /tmp/$F | head -30
cp /tmp/$F out/
adb push /tmp/$F /sdcard/Download/$F
adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/$F
adb logcat -c; adb logcat -b crash -c
$T "Import Excel file…" --scroll 6
sleep 4
adb exec-out screencap -p > out/5-picker-again.png
$T "$F" || { $T "Show roots" ; $T "Downloads"; $T "$F"; }
sleep 8
adb exec-out screencap -p > out/6-after-pick.png
adb shell dumpsys activity activities | grep -E "ResumedActivity" | head
python3 tools/repro/tap.py "__none__" || true
crash "after pick"
# Crash report: force a crash, reopen Settings, the report card must show.
adb shell am crash app.morningroutine; sleep 4
adb shell am start -W -n $PKG/.MainActivity --ez pin true; sleep 4
$T "Got it" || true
for d in 1 2 3 4; do $T $d; done
sleep 2
adb exec-out screencap -p > out/7-crash-card.png
python3 tools/repro/tap.py "The app crashed last time" && echo "CRASH CARD SHOWN"
adb shell run-as $PKG cat files/last-crash.txt | head -12
adb logcat -d > out/logcat.txt
exit 0
