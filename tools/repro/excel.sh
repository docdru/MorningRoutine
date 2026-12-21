#!/bin/bash
# Check the crash card: exit reasons and recent events after the picker, and a forced stop.
set -x
PKG=app.morningroutine
T="python3 tools/repro/tap.py"
pin() { adb shell am start -W -n $PKG/.MainActivity --ez pin true; sleep 4; $T "Got it" || true; for d in 1 2 3 4; do $T $d; done; sleep 2; }
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n $PKG/.MainActivity; sleep 5; python3 tools/repro/tap.py "Got it"; adb shell am force-stop $PKG
echo '{"setupDone":true,"pin":"1234","municipality":"Männedorf"}' | adb shell "run-as $PKG sh -c 'cat > files/settings.json'"
mkdir -p out
pin
$T Calendar
$T "Import Excel file…" --scroll 6
sleep 4
adb shell dumpsys activity activities | grep -E "ResumedActivity" | head -2
# Simulate the app being killed while the picker is open.
adb shell am kill $PKG; adb shell am force-stop $PKG; sleep 2
pin
$T "The app was closed unexpectedly" && echo "CARD SHOWN"
python3 tools/repro/tap.py "__dump__" || true
adb shell run-as $PKG cat files/recent-events.txt
exit 0
