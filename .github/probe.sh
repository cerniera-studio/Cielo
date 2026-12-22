#!/usr/bin/env bash
# Does the keyboard's height settle? Places (as on main) against Esordio, on the main screen.
set +e
PKG=com.fergusonconsultancy.cielo; mkdir -p shots; out=shots/probe.txt; : > $out
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done; sleep 30
adb install -r "$(ls app/build/outputs/apk/debug/*.apk | head -1)"
adb shell settings put secure show_ime_with_hard_keyboard 1; adb shell settings put system accelerometer_rotation 0
adb shell wm density 280; adb shell wm size 1503x1568; sleep 5
tapf() { for t in 1 2 3 4 5; do adb shell rm -f /sdcard/ui.xml; timeout 30 adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; b=$(adb shell cat /sdcard/ui.xml 2>/dev/null | python3 -c "
import re,sys
m=re.search(r'text=\"(?:Add|Search for) a town or city\"[^>]*?bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]',sys.stdin.read())
if m: a,b,c,d=map(int,m.groups()); print((a+c)//2,(b+d)//2)"); [ -n "$b" ] && break; sleep 1; done; adb shell input tap $b; }
ime() { adb shell dumpsys input_method </dev/null | grep -q "mInputShown=true"; }
keyboard() { for k in 1 2 3 4; do tapf; sleep 4; ime && return 0; done; return 1; }
count() { adb logcat -d -s CieloBars:D | grep -c "keyboard"; }
for who in places esordio places esordio; do
  adb shell am force-stop $PKG; adb shell pm clear $PKG >/dev/null
  if [ $who = places ]; then
    adb shell run-as $PKG mkdir -p shared_prefs
    printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"f_x\">{}</string></map>" | adb exec-in run-as $PKG sh -c "cat > shared_prefs/cielo.xml"
    adb shell am start -W -n $PKG/.MainActivity --es open places >/dev/null
  else adb shell am start -W -n $PKG/.MainActivity >/dev/null; fi
  sleep 12; adb logcat -c; sleep 10; r=$(count)
  keyboard && up=up || up="NOT up"; sleep 4; adb logcat -c; sleep 15; q=$(count); adb exec-out screencap -p > shots/probe-$who.png
  adb logcat -d -s CieloBars:D | tail -12 | sed "s/^/   $who /" >> $out
  adb logcat -c; adb shell input text Lisbon; sleep 15; t=$(count)
  echo "::notice::probe Android $(adb shell getprop ro.build.version.release | tr -d '\r') $who (keyboard $up): changes at rest $r in 10 s, keyboard up $q in 15 s, typing $t in 15 s" | tee -a $out
done
