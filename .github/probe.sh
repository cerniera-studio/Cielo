#!/usr/bin/env bash
set +e
PKG=com.fergusonconsultancy.cielo; mkdir -p shots; out=shots/probe.txt; : > $out
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done; sleep 30
adb install -r "$(ls app/build/outputs/apk/debug/*.apk | head -1)"; adb shell settings put system accelerometer_rotation 0
frames() { adb shell dumpsys gfxinfo $PKG | grep -m1 "Total frames rendered" | grep -oE '[0-9]+'; }
for spec in "cover 823x1920 320 0" "main 1503x1568 280 0" "turned 1503x1568 280 1"; do set -- $spec
 adb shell wm density $3; adb shell wm size $2; adb shell settings put system user_rotation $4; sleep 5
 for who in cielo esordio cielo esordio; do
  adb shell am force-stop $PKG; adb shell pm clear $PKG >/dev/null
  [ $who = cielo ] && { adb shell run-as $PKG mkdir -p shared_prefs; printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"f_x\">{}</string></map>" | adb exec-in run-as $PKG sh -c "cat > shared_prefs/cielo.xml"; }
  adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 15; adb logcat -c; a=$(frames); sleep 15; b=$(frames)
  L=$(adb logcat -d -s EsordioAsk:D EsordioLaid:D EsordioDrew:D CieloBars:D)
  echo "::notice::probe $1 $who: $((b-a)) frames in 15 s at rest; asked $(grep -c EsordioAsk <<< "$L"), laid $(grep -c EsordioLaid <<< "$L"), drew $(grep -c EsordioDrew <<< "$L"), bars $(grep -c CieloBars <<< "$L")" | tee -a $out
  grep EsordioAsk <<< "$L" | sed 's/.*EsordioAsk: //' | sort | uniq -c | sort -rn | head -3 >> $out; grep EsordioDrew <<< "$L" | sed 's/.*EsordioDrew: //' | sort | uniq -c >> $out
 done; done
