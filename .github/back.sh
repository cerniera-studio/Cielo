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
# Android 13's emulator flips its own taskbar in and out on the main screen, several times a second (build 133 and
# 142 alike, 25 Dec 2026), and screen reads time out there. A read given up on goes on running on the phone and
# slows what follows, so it is stopped first; and Cielo has 10 s to leave. A Back that doesn't work never leaves
idle() { adb shell pkill -f uiautomator >/dev/null 2>&1 </dev/null; sleep 1; }
left() { for t in $(seq 1 20); do up || return 0; sleep 0.5; done; return 1; }
up() { adb shell dumpsys activity activities </dev/null | grep -E "topResumedActivity|ResumedActivity:" | grep -q "$PKG"; }
# A dump can fail while something is still moving, and would then leave the last one to be read
look() { for t in 1 2 3 4 5 6; do adb shell rm -f /sdcard/ui.xml </dev/null; timeout 30 adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 </dev/null || idle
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
    idle; back; if ! left; then adb exec-out screencap -p > shots/back-$1-$name-second.png </dev/null; fail "$V $1 $name: a second Back didn't leave Cielo"; else note "$V $1 $name: Back closes the sheet, Back again leaves Cielo"; fi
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
# What TalkBack is given (Play audit, 25 Dec 2026): a page that scrolls, each tile's reading, Places and Settings
adb shell wm density 320; adb shell wm size 823x1920; sleep 2
adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity >/dev/null </dev/null; sleep 12
look > shots/back-spoken.xml
python3 - "$V" <<'PY' | tee -a $out
import re,sys
s=open('shots/back-spoken.xml',encoding='utf-8').read(); v=sys.argv[1]
d=re.findall(r'content-desc="([^"]*)"',s); page='scrollable="true"' in s
tiles=[x for x in d if re.match(r'(Wind|Feels like|Sunset|Sunrise|Rain|UV|Air quality|Visibility)\b.*, ',x)]
print(f"::notice::back {v}: TalkBack has a page that scrolls ({page}) and reads: "+' | '.join(tiles) if page else f"::error::back {v}: the page doesn't offer TalkBack a scroll")
PY
grep -q "doesn't offer TalkBack" $out && FAIL=1
# The tiles sit below the fold there; on the main screen they are in view, so what each says can be read
adb shell am force-stop $PKG; adb shell wm density 280; adb shell wm size 1503x1568; sleep 2
adb shell am start -W -n $PKG/.MainActivity >/dev/null </dev/null; sleep 12
look > shots/back-spoken-main.xml
t=$(grep -oE 'content-desc="(Wind|Feels like|Sunset|Sunrise|Rain today|UV|Air quality|Visibility)[^"]*, [^"]*"' shots/back-spoken-main.xml | cut -d'"' -f2 | paste -sd'|')
# Android 13's emulator often can't be read at all on this screen (its taskbar never settles: main did the same
# before this check, 25 Dec 2026). No reading is a warning; a page that was read with no tiles in it is a failure
if ! grep -q "<node" shots/back-spoken-main.xml; then echo "::warning::back $V: the main screen couldn't be read; the tiles' words are not checked here" | tee -a $out
elif [ -n "$t" ]; then note "$V: the tiles read: $t"; else fail "$V: the tiles say nothing to TalkBack: $(grep -oE 'content-desc="[^"]+"' shots/back-spoken-main.xml | cut -c1-60 | paste -sd' ' | cut -c1-600)"; fi
# "Settings" on a widget held down: the widget's sheet, and closing it goes back to where that was asked
adb shell am force-stop $PKG; adb shell input keyevent KEYCODE_HOME; sleep 1
adb shell am start -W -a android.appwidget.action.APPWIDGET_CONFIGURE -n $PKG/.MainActivity --ei appWidgetId 7 >/dev/null </dev/null; sleep 6
if opened "What it shows" || opened "WHAT IT SHOWS"; then adb exec-out screencap -p > shots/back-configure.png </dev/null; back
  up && fail "$V: closing the widget's settings stayed in Cielo" || note "$V: the widget's settings open from the launcher and close back to it"
else adb exec-out screencap -p > shots/back-configure.png </dev/null; fail "$V: the widget's settings didn't open from the launcher"; fi
# A crash report kept from the last run (Play audit, 25 Dec 2026): it must show, and stay up through a turn,
# not crash in its turn; Try again brings the sky back
adb shell am force-stop $PKG; echo "Cielo test report" | adb shell "run-as $PKG sh -c 'mkdir -p files; cat > files/crash.txt'"
adb shell am start -W -n $PKG/.MainActivity >/dev/null </dev/null; sleep 5
if up && opened "Closed unexpectedly"; then
  adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 4; adb exec-out screencap -p > shots/back-crash.png </dev/null
  up && shown "Closed unexpectedly" && note "$V: the crash report shows and survives a turn" || fail "$V: the crash report closed when the phone was turned"
  adb shell settings put system user_rotation 0; sleep 3
  b=$(look | python3 -c "
import re,sys
m=re.search(r'text=\"Try again\"[^>]*?bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]',sys.stdin.read())
if m: a,b,c,d=map(int,m.groups()); print((a+c)//2,(b+d)//2)")
  adb shell input tap $b; sleep 6
  up && ! shown "Closed unexpectedly" && note "$V: Try again brings the sky back" || fail "$V: Try again didn't bring the sky back"
else adb exec-out screencap -p > shots/back-crash.png </dev/null; fail "$V: the crash report didn't stay up"; fi
adb shell am force-stop $PKG; adb shell settings put secure show_ime_with_hard_keyboard 0
adb shell wm size reset; adb shell wm density reset
adb logcat -d | grep -A2 "FATAL EXCEPTION" | grep -q "Process: $PKG" && fail "$V: crashed"
exit $FAIL
