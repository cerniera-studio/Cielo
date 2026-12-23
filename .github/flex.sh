#!/usr/bin/env bash
# Flex mode (23 Dec 2026): the phone half open, the crease across. First with a real hinge (an emulated
# foldable): held half open the page splits at the crease; flat again it goes back; a quick pass through
# half open changes nothing. Then the Fold's own main screen, turned, with a stand-in crease (--es flex
# half), through every state: nothing on the crease, nothing below the glass, no word cut.
set +e
PKG=com.fergusonconsultancy.cielo; FAIL=0
mkdir -p shots; out=shots/flex.txt; : > $out
note() { echo "::notice::flex $*" | tee -a $out; }
fail() { echo "::error::flex $*" | tee -a $out; FAIL=1; }
warn() { echo "::warning::flex $*" | tee -a $out; }
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done; sleep 45
adb install -r "$(ls app/build/outputs/apk/debug/*.apk | head -1)"
adb shell settings put global hide_error_dialogs 1
adb shell am force-stop com.google.android.apps.nexuslauncher; adb shell input keyevent KEYCODE_HOME; sleep 8
# Home in a place, as Places saves it. A device still settling can drop the write, so it is read back
seed() {  # id lat lon name detail
  for t in 1 2 3 4 5 6; do
    adb shell am force-stop $PKG </dev/null; adb shell run-as $PKG mkdir -p shared_prefs </dev/null
    printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"places\">[{&quot;id&quot;:&quot;$1&quot;,&quot;name&quot;:&quot;$4&quot;,&quot;detail&quot;:&quot;$5&quot;,&quot;lat&quot;:$2,&quot;lon&quot;:$3,&quot;here&quot;:false}]</string><boolean name=\"fahrenheit\" value=\"false\" /><string name=\"wind\">mph</string></map>" | adb exec-in run-as $PKG sh -c "cat > shared_prefs/cielo.xml"
    adb shell run-as $PKG cat shared_prefs/cielo.xml </dev/null | grep -q "$4" && return 0; sleep 5
  done; fail "couldn't write $4 in"; }
seed 53.800,-1.549 53.7997 -1.5492 Leeds "England, United Kingdom"
# A foldable has two displays, and screencap then prints a warning ahead of the picture
shot() { adb exec-out screencap -p </dev/null | python3 -c "import sys;b=sys.stdin.buffer.read();i=b.find(b'\\x89PNG');sys.stdout.buffer.write(b[max(i,0):])" > shots/$1.png; }
lay() { timeout 15 adb shell run-as $PKG cat files/layout.json 2>/dev/null </dev/null; }
get() { lay | python3 -c "import sys,json;d=json.load(sys.stdin);v=d$1;print(*v) if isinstance(v,list) else print(v)" 2>/dev/null; }
rows() { lay | python3 -c "import sys,json;print(len(json.load(sys.stdin)['rows']))" 2>/dev/null || echo 0; }
# After a change of posture the page is laid out again, so layout.json says which way it stands
becomes() { for i in $(seq 1 12); do [ "$(get "['flex']")" = "$1" ] && return 0; sleep 0.5; done; return 1; }
check() {
  python3 - "$1" "$(lay)" <<'PY' | tee -a $out
import sys,json
name=sys.argv[1]; bad=[]
try: d=json.loads(sys.argv[2])
except Exception: print(f"::error::flex {name}: no layout recorded"); sys.exit()
dp=d["density"]; gap=18*dp
if not d.get("flex"): print(f"::error::flex {name}: not in flex mode"); sys.exit()
top,bot=d["crease"][1],d["crease"][3]; end=d["view"]-d["bottomInset"]
up={"header":d["header"],"hero":d["hero"],"verdict":d["verdict"],**{f"tile {i}":t for i,t in enumerate(d["tiles"])}}
for k in("approdo","ieri"):
  if d.get(k): up[k]=d[k]
low={"curve":d["curve"],"plot":d["plot"],"places":d["places"],"settings":d["settings"],**{f"day {i}":t for i,t in enumerate(d["rows"])}}
for k,r in up.items():
  if r[3]>top-gap: bad.append(f"{k} ends at {r[3]}, the crease is at {top}")
for k,r in low.items():
  if r[1]<bot+gap: bad.append(f"{k} starts at {r[1]}, the crease is at {bot}")
  if r[3]>end: bad.append(f"{k} ends at {r[3]}, the glass at {end}")
if len(d["rows"])<7: bad.append(f"only {len(d['rows'])} days")
if min([r[3]-r[1] for r in d["rows"]] or [0])<30*dp: bad.append("the days are cramped")
if d["plot"][3]-d["plot"][1]<150*dp: bad.append("the curve is squeezed")
if d["height"]>d["view"]: bad.append("the page scrolls")
if not d["tiles"]: bad.append("no tiles")
for i,t in enumerate(d["tiles"]):
  if t[1]<d["header"][3]: bad.append(f"tile {i} runs into the header")
  if t[2]-t[0]<114*dp or t[3]-t[1]<99*dp: bad.append(f"tile {i} is too small {t}")
if d["hero"][1]<d["header"][3]-1: bad.append("the figure runs into the header")
print(("::error::" if bad else "::notice::")+f"flex {name}: "+("; ".join(bad) if bad else f"{len(d['tiles'])} tiles above the crease, the curve and 7 days below it, all clear"))
PY
  c=$(adb shell run-as $PKG cat files/cuts.txt 2>/dev/null </dev/null | tr -d '\r' | tr '\n' ' '); [ -n "$c" ] && fail "$1: cut short on a tile: $c"
}
open() { adb shell am force-stop $PKG </dev/null; adb shell run-as $PKG rm -f files/layout.json files/cuts.txt </dev/null; adb shell am start -W -n $PKG/.MainActivity "$@" >/dev/null </dev/null
  for i in $(seq 1 25); do [ "$(rows)" -ge 7 ] && break; sleep 1; done; sleep 2
  adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1 </dev/null; }

# ---- a real hinge ----
hinge() { adb emu sensor set hinge-angle0 $1 >/dev/null 2>&1; }
{ echo "states:"; adb shell cmd device_state print-states; adb shell wm size; adb shell wm density; adb emu sensor get hinge-angle0; } > shots/hinge.txt 2>&1 </dev/null
adb shell settings put system accelerometer_rotation 0
hinge 180; sleep 3
REAL=0
for rot in 0 1; do
  adb shell settings put system user_rotation $rot; sleep 2; open
  shot hinge-r$rot-flat
  [ "$(get "['flex']")" = True ] && fail "real hinge, flat, rotation $rot: in flex mode"
  hinge 90; if becomes True; then REAL=1; sleep 1.5; shot hinge-r$rot-half; check "real hinge, rotation $rot"
    hinge 180; becomes False && note "real hinge: flat again, the usual page is back" || fail "real hinge: flat again but still in flex mode"
    sleep 1.5; shot hinge-r$rot-flat-again
    hinge 100; sleep 0.15; hinge 180; saw=0; for i in 1 2 3 4 5 6; do [ "$(get "['flex']")" = True ] && saw=1; sleep 0.3; done
    [ $saw = 1 ] && fail "a quick pass through half open showed flex mode" || note "a quick pass through half open changes nothing"
    hinge 90; sleep 2; open; becomes True && note "opened while half open: starts in flex mode" || fail "opened while half open: not in flex mode"
    shot hinge-r$rot-opened-half
  else shot hinge-r$rot-book; note "real hinge, rotation $rot: half open leaves the page as it is (the crease runs down it, or no hinge)"; fi
  hinge 180; sleep 2
done
[ $REAL = 1 ] || fail "the emulated hinge never put Cielo in flex mode (see hinge.txt)"

# ---- the Fold's main screen, turned ----
adb shell wm density 280; adb shell wm size 1503x1568; adb shell settings put system user_rotation 1; sleep 4
open --es flex half; shot flex-plain; check "plain"
R=$(get "['rows'][3]"); set -- $R
adb shell input tap $((($1+$3)/2)) $((($2+$4)/2)) </dev/null; sleep 2; shot flex-another-day
P=$(get "['plot']"); set -- $P
adb shell input swipe $(($1+60)) $((($2+$4)/2)) $(($1+($3-$1)*2/3)) $((($2+$4)/2)) 3000 & sleep 2; shot flex-scrub; wait $!
open --es flex half --es showers "'now=9;10-11:80,16-19:80'"; shot flex-showers; check "showers"
case "$(get "['line']")" in *ry\ 12*) note "the dry hours are named: $(get "['line']")";; *) fail "showers: expected the dry hours, got '$(get "['line']")'";; esac
open --es landing "'Interview|Deansgate, Manchester M3 2BW|53.4794|-2.2453|180'"; sleep 3
open --es flex half --es ieri "'-4'"; for i in $(seq 1 15); do lay | grep -q '"approdo":\[' && break; sleep 1; done; sleep 1
shot flex-both-lines; check "yesterday and the diary line"
[ "$(get "['ieri']")" = None ] && fail "the yesterday line is missing"; [ "$(get "['approdo']")" = None ] && fail "the diary line is missing"
open --es landing none --es ieri none
open --es flex half --es open places; shot flex-places
# The arrival, held part way
open --es flex half --es freeze 200; shot flex-arriving
# Broad daylight, the light at its strongest: Sydney, by day while it is night here (a run in the
# evening or later; by day, Leeds above has shown it)
seed -33.869,151.209 -33.8688 151.2093 Sydney Australia
for t in 1 2 3; do
  open --es flex half; [ "$(rows)" -ge 7 ] && break
  warn "Sydney's forecast didn't come (try $t): $(adb shell run-as $PKG cat files/failed.txt 2>/dev/null </dev/null)"; sleep 20
done
shot flex-daylight; check "daylight"
P=$(get "['rows'][1]"); set -- $P; adb shell input tap $((($1+$3)/2)) $((($2+$4)/2)) </dev/null; sleep 2; shot flex-daylight-tomorrow
adb shell am force-stop $PKG </dev/null
# The cover, turned, has no room for two halves: it stays as it is
adb shell wm density 320; adb shell wm size 823x1920; sleep 3; open --es flex half; shot flex-cover-turned
[ "$(get "['flex']")" = False ] && note "the turned cover stays as it is" || fail "the turned cover went into flex mode"
adb shell settings put system user_rotation 0; adb shell wm size reset; adb shell wm density reset
adb logcat -d > shots/logcat.txt
if grep -A2 "FATAL EXCEPTION" shots/logcat.txt | grep -q "Process: $PKG"; then grep -A 25 "FATAL EXCEPTION" shots/logcat.txt | head -30; fail "crashed"; fi
grep -q "^::error::" $out && FAIL=1
exit $FAIL
