#!/usr/bin/env bash
# Temporary (25 Dec 2026): 558857b against this commit on one emulator, turn and turn about
set +e
PKG=com.fergusonconsultancy.cielo; mkdir -p shots
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done; sleep 40
adb shell settings put global hide_error_dialogs 1; adb shell settings put secure show_ime_with_hard_keyboard 1
adb shell wm density 280; adb shell wm size 1503x1568; sleep 5
up() { adb shell dumpsys activity activities </dev/null | grep -E "topResumedActivity|ResumedActivity:" | grep -q "$PKG"; }
ms() { date +%s%3N; }
gone() { local a=$(ms); for t in $(seq 1 60); do up || { echo $(( $(ms) - a )); return; }; sleep 0.3; done; echo NEVER; }
frames() { adb shell dumpsys gfxinfo $PKG reset >/dev/null </dev/null; sleep 5; adb shell dumpsys gfxinfo $PKG </dev/null | sed -n 's/Total frames rendered: //p' | head -1 | tr -d '\r'; }
for n in 1 2 3 4; do for w in old new; do
  adb install -r -d $w.apk >/dev/null 2>&1 </dev/null || echo "::error::ab $w didn't install"
  adb shell am force-stop $PKG </dev/null; adb shell run-as $PKG mkdir -p shared_prefs </dev/null
  adb exec-in run-as $PKG sh -c "cat > shared_prefs/cielo.xml" < ab-prefs.xml
  for s in places settings; do
    adb logcat -c </dev/null; adb shell am force-stop $PKG </dev/null; adb shell am start -W -n $PKG/.MainActivity --es open $s >/dev/null </dev/null; sleep 8
    adb logcat -c </dev/null; f1=$(frames); L=$(adb logcat -d -s ABINS ABSET ABREF </dev/null); Q="ins $(echo "$L" | grep -c ABINS) set $(echo "$L" | grep -c ABSET) ref $(echo "$L" | grep -c ABREF) [$(echo "$L" | grep ABINS | sed 's/.*ABINS *: //' | sort | uniq -c | sort -rn | head -3 | paste -sd';')]"; a=$(ms); timeout 30 adb shell uiautomator dump /sdcard/ui.xml </dev/null 2>&1 | grep -q dumped && d1=$(( $(ms) - a )) || d1=FAIL
    adb shell input keyevent KEYCODE_BACK </dev/null; sleep 2; st=$(up && echo up || echo LEFT)
    f2=$(frames); a=$(ms); timeout 30 adb shell uiautomator dump /sdcard/ui.xml </dev/null 2>&1 | grep -q dumped && d2=$(( $(ms) - a )) || d2=FAIL
    adb shell input keyevent KEYCODE_BACK </dev/null; g=$(gone)
    echo "::notice::ab $n $w $s | sheet up: $f1 frames in 5 s, read $d1 | $Q | after Back: $st, $f2 frames, read $d2 | second Back left in $g ms | $(adb logcat -d </dev/null | grep -c 'ANR in') ANR, load $(adb shell cat /proc/loadavg </dev/null | cut -d' ' -f1)"
  done; done; done
exit 0
