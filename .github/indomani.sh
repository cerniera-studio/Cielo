#!/usr/bin/env bash
# Indomani: an invented evening (debug builds only) in the phone's four shapes and half open, alone and
# beside Ieri's line. Tomorrow's line must be there, read as expected, and cost nothing else its place:
# the week whole, and on the turned cover the two tiles still at the foot of the glance.
# By day it says nothing. Shots go to shots/indomani-*.png.
set +e
PKG=com.fergusonconsultancy.cielo
mkdir -p shots; FAIL=0
adb shell settings put global hide_error_dialogs 1
adb shell input keyevent KEYCODE_HOME; sleep 1
alive() { [ "$(adb get-state 2>/dev/null)" = "device" ] || { echo "::error::the emulator went offline at indomani: $1"; exit 1; }; }
shot() { adb exec-out screencap -p > "shots/indomani-$1.png" </dev/null; alive "$1"; }
lay() { adb shell run-as $PKG cat files/layout.json 2>/dev/null </dev/null; }
open_with() {  # showers, extras
  adb shell am force-stop $PKG </dev/null; adb shell run-as $PKG rm -f files/layout.json </dev/null
  adb shell am start -W -n $PKG/.MainActivity --es showers "'$1'" $2 >/dev/null </dev/null
  for i in $(seq 1 15); do sleep 1; lay | grep -q '"line"' && break; done; sleep 3
}
held() { lay | python3 -c "import sys,json;d=json.load(sys.stdin);print(sum(t[3]<=d['rows'][-1][3]+2 and t[0]<d['curve'][0] for t in d['tiles']) if d['wide'] else 0)" 2>/dev/null || echo 0; }
check() {  # name expected(empty for none) tiles-held-before
  python3 - "$1" "$2" "$3" "$(lay)" <<'PY' || FAIL=1
import sys,json
name,want,held=sys.argv[1:4]; d=json.loads(sys.argv[4]); lim=d["view"]-d["bottomInset"]; bad=[]
got=d.get("morrow"); at=d.get("morrowAt")
if not want:
    if got: bad.append(f"says '{got}' by day")
elif not got or not got.startswith(("Tomorrow","Tmrw")) or want not in got: bad.append(f"reads '{got}', not '{want}'")
elif "…" in got: bad.append(f"cut: '{got}'")
elif not at and not d["instead"]: bad.append("nowhere on the page")
if at and at[3]>d["verdict"][3]+1: bad.append("below the glance")
if at and d.get("ieri") and d["ieri"][3]>at[1]+1: bad.append("over Ieri's line")
if at and d.get("approdo") and at[3]>d["approdo"][1]+1: bad.append("over Approdo's line")
if not name.startswith("small") and (len(d["rows"])<7 or d["rows"][-1][3]>lim or d["curve"][3]>lim): bad.append("the week or the curve is not whole")
now=sum(t[3]<=d["rows"][-1][3]+2 and t[0]<d["curve"][0] for t in d["tiles"]) if d["wide"] else 0
if now<int(held): bad.append(f"{now} tiles at the foot of the glance, {held} before")
if d["flex"] and d["verdict"][3]>d["crease"][1]-18*d["density"]: bad.append("the glance runs to the crease")
print(("::error::" if bad else "::notice::")+f"indomani {name}: "+("; ".join(bad) if bad else f"'{got}' at {at}, instead {d.get('instead')}, ieri {bool(d.get('ieri'))}, {now} tiles held"))
sys.exit(bool(bad))
PY
}
WET="now=22;37-39:80"
for spec in "cover-portrait 823x1920 320 0" "cover-landscape 823x1920 320 1" "main-portrait 1503x1568 280 0" "main-landscape 1503x1568 280 1"; do
  set -- $spec
  adb shell wm density $3 </dev/null; adb shell wm size $2 </dev/null; adb shell settings put system user_rotation $4 </dev/null; sleep 2
  open_with "now=10;0-0:5" "--es ieri 0"; h=$(held); check $1-day "" 0
  open_with "$WET"; shot $1; check $1 "rain from 13:00" $h
  open_with "now=22;37-37:40"; shot $1-chance; check $1-chance "a chance of showers" $h
  open_with "$WET" "--es ieri -4"; shot $1-ieri; check $1-ieri "rain from 13:00" 0
done
# The turned cover at its fullest, the glance on two lines: the line still shows, and the tiles keep their place
adb shell wm density 320 </dev/null; adb shell wm size 823x1920 </dev/null; adb shell settings put system user_rotation 1 </dev/null; sleep 2
open_with "now=10;12-12:40" "--es ieri 0"; h=$(held); open_with "now=22;24-24:40,37-39:80"; shot cover-landscape-full; check cover-landscape-full "rain from 13:00" $h
# An ordinary phone (384 x 832dp; the emulator's glass stops at 1920px) and a small, short one (384 x 683dp,
# whose week already ran on below the glass before this line), both ways round (claude/every-phone.md)
for spec in "phone-portrait 886x1920 369 0" "phone-landscape 886x1920 369 1" "small-portrait 1080x1920 450 0" "small-landscape 1080x1920 450 1"; do
  set -- $spec
  adb shell wm density $3 </dev/null; adb shell wm size $2 </dev/null; adb shell settings put system user_rotation $4 </dev/null; sleep 2
  open_with "now=10;0-0:5" "--es ieri 0"; h=$(held)
  open_with "$WET"; shot $1; check $1 "rain from 13:00" $h
  open_with "now=22;37-37:40" "--es ieri -4"; shot $1-chance; check $1-chance "a chance of showers" 0
done
adb shell wm density 280 </dev/null; adb shell wm size 1503x1568 </dev/null; adb shell settings put system user_rotation 1 </dev/null; sleep 2
# Half open: the glance keeps clear of the crease
open_with "$WET" "--es ieri 0 --es flex half"; sleep 2; shot flex; check flex "rain from 13:00" 0
# Choosing tomorrow: the line steps out and the day speaks for itself
adb shell settings put system user_rotation 0; adb shell wm density 320; adb shell wm size 823x1920; sleep 2
open_with "now=22;0-0:5"; shot dry; check dry "dry" 0
open_with "$WET"
read X Y <<< "$(lay | python3 -c "import sys,json;l,t,r,b=json.load(sys.stdin)['rows'][1];print((l+r)//2,(t+b)//2)")"
adb shell input tap $X $Y </dev/null; sleep 2; shot tomorrow-chosen
adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity --es ieri none >/dev/null; sleep 2
adb shell wm size reset; adb shell wm density reset; adb shell am force-stop $PKG
adb logcat -d > indomani-logcat.txt
if grep -q "FATAL EXCEPTION" indomani-logcat.txt; then
  grep -A 30 "FATAL EXCEPTION" indomani-logcat.txt | grep AndroidRuntime | head -30 | sed 's/^.*AndroidRuntime: //' | while IFS= read -r l; do echo "::error::$l"; done
  exit 1
fi
exit $FAIL
