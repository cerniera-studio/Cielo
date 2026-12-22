#!/usr/bin/env bash
# Back closes what is open, not Cielo (22 Dec 2026: on Android 16 it closed Cielo from Places, seen on
# the Fold and the S22 Ultra). Places and Settings, on the cover and the main screen: Back closes the
# sheet with Cielo still up; Back again leaves Cielo. Then with the keyboard up in Places: the
# keyboard goes, then the sheet, then Cielo. Runs on Android 13 and Android 16.
set +e
PKG=com.fergusonconsultancy.cielo; FAIL=0
mkdir -p shots; out=shots/back.txt; : > $out
note() { echo "::notice::back $*" | tee -a $out; }
fail() { echo "::error::back $*" | tee -a $out; FAIL=1; }
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done; sleep 30
adb install -r "$(ls app/build/outputs/apk/debug/*.apk | head -1)"
adb shell settings put global hide_error_dialogs 1
# At home in Leeds: with no place Cielo would open on Esordio, which esordio.sh tests
adb shell am force-stop $PKG; adb shell run-as $PKG mkdir -p shared_prefs
adb exec-in run-as $PKG sh -c "cat > shared_prefs/cielo.xml" <<'XML'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="places">[{&quot;id&quot;:&quot;53.800,-1.549&quot;,&quot;name&quot;:&quot;Leeds&quot;,&quot;detail&quot;:&quot;England, United Kingdom&quot;,&quot;lat&quot;:53.7997,&quot;lon&quot;:-1.5492,&quot;here&quot;:false}]</string>
</map>
XML
adb shell settings put secure show_ime_with_hard_keyboard 1
V="Android $(adb shell getprop ro.build.version.release | tr -d '\r')"
up() { adb shell dumpsys activity activities </dev/null | grep -E "topResumedActivity|ResumedActivity:" | grep -q "$PKG"; }
# A dump can fail while something is still moving, and would then leave the last one to be read
look() { for t in 1 2 3 4 5 6; do adb shell rm -f /sdcard/ui.xml </dev/null; timeout 30 adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 </dev/null
  x=$(adb shell cat /sdcard/ui.xml 2>/dev/null </dev/null); [ -n "$x" ] && { echo "$x"; return; }; sleep 1; done; }
shown() { look | grep -qF "$1"; }
opened() { for t in 1 2 3 4 5; do shown "$1" && return 0; sleep 2; done; return 1; }
ime() { adb shell dumpsys input_method </dev/null | grep -q "mInputShown=true"; }
back() { adb shell input keyevent KEYCODE_BACK </dev/null; sleep 2; }
open() { adb shell am force-stop $PKG </dev/null; adb shell am start -W -n $PKG/.MainActivity --es open $1 >/dev/null </dev/null; sleep 6; }
for screen in "cover 823x1920 320" "main 1503x1568 280"; do
  set -- $screen; adb shell wm density $3; adb shell wm size $2; sleep 3
  for s in "places|text=\"Done\"" "settings|text=\"Done\""; do
    name=${s%%|*}; word=${s##*|}; open $name
    opened "$word" || { adb exec-out screencap -p > shots/back-$1-$name.png; fail "$V $1 $name: didn't open"; continue; }
    back; adb exec-out screencap -p > shots/back-$1-$name.png </dev/null
    if ! up; then fail "$V $1 $name: Back closed Cielo"; continue; fi
    if shown "$word"; then fail "$V $1 $name: Back left it open"; continue; fi
    back; if up; then fail "$V $1 $name: a second Back didn't leave Cielo"; else note "$V $1 $name: Back closes the sheet, Back again leaves Cielo"; fi
  done
done
open places
opened "Add a town or city"
b=$(look | python3 -c "
import re,sys
m=re.search(r'Add a town or city\"[^>]*?bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]',sys.stdin.read())
if m: a,b,c,d=map(int,m.groups()); print((a+c)//2,(b+d)//2)")
adb shell input tap $b; for t in 1 2 3 4 5; do sleep 2; ime && break; done
adb exec-out screencap -p > shots/back-keyboard.png </dev/null
if ime; then
  back; if up && ! ime && shown "Use my location"; then back; up && ! shown "Use my location" && note "$V: the keyboard goes first, then Places" || fail "$V: after the keyboard, Back didn't just close Places"
  else fail "$V: with the keyboard up, Back closed more than the keyboard"; fi
else echo "::warning::back $V: the keyboard didn't come up; skipped" | tee -a $out; fi
adb shell am force-stop $PKG; adb shell settings put secure show_ime_with_hard_keyboard 0
adb shell wm size reset; adb shell wm density reset
adb logcat -d | grep -A2 "FATAL EXCEPTION" | grep -q "Process: $PKG" && fail "$V: crashed"
exit $FAIL
