#!/usr/bin/env bash
# Schiarita: an invented showery day (debug builds only) in the phone's four shapes, at rest and with
# a finger in the dry hours, then the other cases on the cover. The line must be the one expected, the
# dry hours lit, and the whole week still in view. Shots go to shots/schiarita-*.png.
set +e
PKG=com.fergusonconsultancy.cielo
mkdir -p shots; FAIL=0
# The emulator's own launcher sometimes stops responding: keep its dialog off the pictures
adb shell settings put global hide_error_dialogs 1
adb shell input keyevent KEYCODE_HOME; sleep 1
alive() { [ "$(adb get-state 2>/dev/null)" = "device" ] || { echo "::error::the emulator went offline at schiarita: $1"; exit 1; }; }
shot() { adb exec-out screencap -p > "shots/schiarita-$1.png" </dev/null; alive "$1"; }
lay() { adb shell run-as $PKG cat files/layout.json 2>/dev/null </dev/null; }
open_with() {
  adb shell am force-stop $PKG </dev/null; adb shell run-as $PKG rm -f files/layout.json </dev/null
  adb shell am start -W -n $PKG/.MainActivity --es showers "'$1'" >/dev/null </dev/null
  for i in $(seq 1 15); do sleep 1; lay | grep -q '"line"' && break; done; sleep 3
}
check() {  # name expected-start lit(yes/no)
  python3 - "$1" "$2" "$3" "$(lay)" <<'PY' || FAIL=1
import sys,json
name,want,lit=sys.argv[1:4]; d=json.loads(sys.argv[4]); lim=d["view"]-d["bottomInset"]; bad=[]
if not d["line"].startswith(want) or (want=="" and "ry " in d["line"]): bad.append(f"line reads '{d['line']}'")
if bool(d["lit"])!=(lit=="yes"): bad.append(f"lit is {d['lit']}")
if len(d["rows"])<7 or d["rows"][-1][3]>lim or d["curve"][3]>lim: bad.append("the week or the curve is not whole")
print(("::error::" if bad else "::notice::")+f"schiarita {name}: "+("; ".join(bad) if bad else f"'{d['line']}' lit {d['lit']}"))
sys.exit(bool(bad))
PY
}
DAY="now=9;10-11:80,12-15:8,16-19:80"
for spec in "cover-portrait 823x1920 320 0" "cover-landscape 823x1920 320 1" "main-portrait 1503x1568 280 0" "main-landscape 1503x1568 280 1"; do
  set -- $spec
  adb shell wm density $3; adb shell wm size $2; adb shell settings put system user_rotation $4; sleep 2
  open_with "$DAY"; shot $1; check $1 "Dry 12:00 to 16:00" yes
  # A finger resting at 14:00, in the light
  read X Y <<< "$(lay | python3 -c "import sys,json;d=json.load(sys.stdin);l,t,r,b=d['plot'];print(int(l+(r-l)*14/23),(t+b)//2, int(l+(r-l)*8/23))" | cut -d' ' -f1,2)"
  X0=$((X - 120))
  adb shell "input motionevent DOWN $X0 $Y; input motionevent MOVE $((X - 60)) $Y; input motionevent MOVE $X $Y" </dev/null; sleep 1.5
  shot $1-finger
  adb shell input motionevent UP $X $Y </dev/null
done
adb shell settings put system user_rotation 0; adb shell wm density 320; adb shell wm size 823x1920; sleep 2
while IFS='|' read -r -u 3 name day want lit; do
  open_with "$day"; shot "$name"; check "$name" "$want" $lit
done 3<<'LIST'
inside|now=13;10-11:80,16-19:80|Dry 12:00 to 16:00|yes
mostly|now=9;10-11:80,14-14:25,16-19:80|Mostly dry 12:00 to 16:00|yes
midnight|now=20;21-21:80,26-27:80|Dry 22:00 to 02:00|yes
tomorrow|now=22;23-24:80,27-28:80|Dry 01:00 to 03:00 tomorrow|no
showers|now=9;8-10:80,13-13:80,17-19:80|Dry 14:00 to 17:00|yes
onespell|now=9;14-16:80||no
steady|now=9;9-30:80||no
dry|now=9;0-0:5||no
LIST
# Fog, in every shape: the tile says it in a word, whole, with the distance beneath
for spec in "cover-portrait 823x1920 320 0" "cover-landscape 823x1920 320 1" "main-portrait 1503x1568 280 0" "main-landscape 1503x1568 280 1"; do
  set -- $spec
  adb shell wm density $3 </dev/null; adb shell wm size $2 </dev/null; adb shell settings put system user_rotation $4 </dev/null; sleep 2
  open_with "now=9;0-0:5;vis=200"; shot fog-$1
  adb shell input swipe 400 700 400 100 300 </dev/null; sleep 2; shot fog-$1-down
done
adb shell run-as $PKG cat files/cuts.txt 2>/dev/null </dev/null | grep "^VIS" && { echo "::error::fog: the visibility tile is cut"; FAIL=1; }
adb shell settings put system user_rotation 0; adb shell wm density 320; adb shell wm size 823x1920; sleep 2
# Tomorrow's curve carries the part after midnight
open_with "now=20;21-21:80,26-27:80"
read X Y <<< "$(lay | python3 -c "import sys,json;l,t,r,b=json.load(sys.stdin)['rows'][1];print((l+r)//2,(t+b)//2)")"
adb shell input tap $X $Y </dev/null; sleep 2; shot midnight-tomorrow
# The arrival, held as the light comes up behind the line
adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity --es showers "'$DAY'" --es freeze 430 >/dev/null; sleep 3; shot arrival-430ms
adb shell wm size reset; adb shell wm density reset; adb shell am force-stop $PKG
adb logcat -d > schiarita-logcat.txt
if grep -q "FATAL EXCEPTION" schiarita-logcat.txt; then
  grep -A 30 "FATAL EXCEPTION" schiarita-logcat.txt | grep AndroidRuntime | head -30 | sed 's/^.*AndroidRuntime: //' | while IFS= read -r l; do echo "::error::$l"; done
  exit 1
fi
exit $FAIL
