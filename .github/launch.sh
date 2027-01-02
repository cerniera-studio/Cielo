#!/usr/bin/env bash
# Opens Cielo on the cover-sized screen, scrubs the day, picks another day, opens Places and adds
# a city, swipes between places, opens Settings, then unfolds (a larger, squarer screen) and folds
# back. Screenshots of each go to shots/, and any crash fails the run.
set +e
PKG=com.fergusonconsultancy.cielo
APK=$(ls app/build/outputs/apk/debug/*.apk | head -1)
# Let a freshly booted emulator finish its first-boot work before loading it further
for i in $(seq 1 30); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break; sleep 2; done
sleep 40
echo "settled: $(adb get-state 2>&1)"
# Control: an ordinary app first. If the emulator survives this but not Cielo, Cielo is the cause
adb shell am start -W -a android.settings.SETTINGS >/dev/null 2>&1; sleep 8
echo "control (Settings) survived: $(adb get-state 2>&1)"
adb shell input keyevent KEYCODE_HOME; sleep 2
adb install -r "$APK"
# Everything below walks Cielo as Mechack has it: at home in Leeds, °C and mph. A new install has no
# place and asks for one (that is esordio.sh's test), so Leeds is written in the way Places saves it.
adb shell am force-stop $PKG; adb shell run-as $PKG mkdir -p shared_prefs
adb exec-in run-as $PKG sh -c "cat > shared_prefs/cielo.xml" <<'XML'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="places">[{&quot;id&quot;:&quot;53.800,-1.549&quot;,&quot;name&quot;:&quot;Leeds&quot;,&quot;detail&quot;:&quot;England, United Kingdom&quot;,&quot;lat&quot;:53.7997,&quot;lon&quot;:-1.5492,&quot;here&quot;:false}]</string>
    <boolean name="fahrenheit" value="false" />
    <string name="wind">mph</string>
</map>
XML
adb logcat -c
mkdir -p shots
# A live log, kept even if the emulator dies, so the last seconds can be read
adb logcat -v time > shots/logcat-live.txt 2>&1 &
alive() { [ "$(adb get-state 2>/dev/null)" = "device" ] || { echo "::error::the emulator went offline at: $1"; tail -80 shots/logcat-live.txt | while IFS= read -r l; do echo "LIVE $l"; done; exit 1; }; }
shot() { adb exec-out screencap -p > "shots/$1.png"; echo "shot $1"; alive "$1"; }
size() { SIZE=$(adb shell wm size | grep -o "[0-9]*x[0-9]*" | tail -1); W=${SIZE%x*}; H=${SIZE#*x}; }
lay() { adb shell run-as $PKG cat files/layout.json 2>/dev/null; }
# Reads a value from the recorded layout: lay_get 'plot' -> "l t r b"
lay_get() { lay | python3 -c "import sys,json;d=json.load(sys.stdin);v=d$1;print(*v) if isinstance(v,list) else print(v)"; }
desc() {
  adb shell uiautomator dump /sdcard/ui.xml 2>&1 | grep -v "dumped to" ; adb pull /sdcard/ui.xml ui.xml >/dev/null 2>&1
  python3 -c "
import re;x=open('ui.xml',encoding='utf-8').read()
m=[d for d in re.findall(r'package=\"com.fergusonconsultancy.cielo\"[^>]*?content-desc=\"([^\"]*)\"',x) if '°' in d or 'orecast' in d]
print(m[0] if m else '')"
}
tap_text() {
  adb shell uiautomator dump /sdcard/ui.xml 2>&1 | grep -v "dumped to" ; adb pull /sdcard/ui.xml ui.xml >/dev/null 2>&1
  b=$(python3 - "$1" <<'PY'
import re,sys
x=open('ui.xml',encoding='utf-8').read()
hit=None
for m in re.finditer(r'<node [^>]*?text="([^"]*)"[^>]*?content-desc="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x):
    if sys.argv[1] in (m.group(1), m.group(2)):
        a,b,c,d=map(int,m.groups()[2:]);hit=((a+c)//2,(b+d)//2)
        break
if hit: print(*hit)
PY
)
  if [ -n "$b" ]; then adb shell input tap $b; echo "tapped '$1' at $b"; else echo "::warning::no '$1' on screen"; fi
}

size
adb shell am start -W -n $PKG/.MainActivity
for i in 1 2 3 4 5 6; do sleep 2; echo "t+$((i*2))s: $(adb get-state 2>&1) pid=$(adb shell pidof $PKG 2>&1)"; done
alive "launch"
# At rest the app must stop drawing (Job 59). While a forecast is on its way the loading bead moves, for as
# long as the network takes, so the count starts once Cielo has said nothing of being awake for three seconds.
RESTLESS=0
awake() { adb logcat -d -v epoch -s CieloAwake:I 2>/dev/null | grep CieloAwake | sed 's/.*CieloAwake *: *//'; }
at_rest() {  # name
  local n m f1 f2 i
  n=$(awake | wc -l)
  for i in $(seq 1 20); do sleep 3; m=$(awake | wc -l); [ "$m" = "$n" ] && break; n=$m; done
  echo "::notice::$1: awake for about $n s: $(awake | sort | uniq -c | tr -s ' ' | tr '\n' ';')"
  if [ "$i" = 20 ] && [ "$m" != "$n" ]; then echo "::error::$1: Cielo never comes to rest: $(awake | tail -1)"; RESTLESS=1; return; fi
  f1=$(adb shell dumpsys gfxinfo $PKG | grep -m1 "Total frames rendered" | grep -o "[0-9]*$"); sleep 5
  f2=$(adb shell dumpsys gfxinfo $PKG | grep -m1 "Total frames rendered" | grep -o "[0-9]*$")
  if [ -z "$f1" ] || [ -z "$f2" ]; then echo "::error::$1: the frames couldn't be counted"; RESTLESS=1; return; fi
  echo "::notice::$1: at rest, $((f2 - f1)) frames in 5 s"
  [ $((f2 - f1)) -gt 10 ] && { echo "::error::$1: Cielo keeps drawing at rest ($((f2 - f1)) frames in 5 s)"; RESTLESS=1; }
}
at_rest "first opened"
shot 01-cover
echo "::notice::summary: $(desc)"
if desc | grep -q "Fetching\|No forecast"; then echo "::warning::no forecast arrived on the emulator (network?)"; fi

# The four shapes of the phone, each held still: nothing that matters may sit below the fold.
# The Fold's glass in dp, from its own screenshots: cover 411 x 960, main 859 x 896; landscape is the
# same glass turned. The emulator can't go past 1920 px, so densities are lowered to keep the dp.
check() {  # name: every week row and the day curve end inside the view
  python3 - "$1" "$(lay)" <<'PY'
import sys,json
name=sys.argv[1]; d=json.loads(sys.argv[2])
v=d["view"]; lim=v-d["bottomInset"]
last=d["rows"][-1][3] if d["rows"] else 0
curve=d["curve"][3]
bad=[]
if len(d["rows"])<7: bad.append(f"only {len(d['rows'])} days")
if last>lim: bad.append(f"last day ends at {last}, view ends at {lim}")
if curve>lim: bad.append(f"the day curve ends at {curve}, view ends at {lim}")
# The top line reads straight across: the place, "Updated" and, side by side, TODAY and THE WEEK share one line
ln=[x for x in d.get("lines",[]) if x>=0]
if ln and max(ln)-min(ln)>1: bad.append(f"the top line is not straight across: {[round(x) for x in ln]}")
print(("::error::" if bad else "::notice::")+f"{name}: "+("; ".join(bad) if bad else f"all 7 days and the curve in view (last row {last}, curve {curve}, view {lim}, page {d['height']})"))
PY
}
rows() { lay | python3 -c "import sys,json;print(len(json.load(sys.stdin)['rows']))" 2>/dev/null || echo 0; }
# Landscape is the glass turned, as on the phone: the display keeps its portrait size and is
# rotated. Swapping wm size to the landscape numbers instead made the emulator's GPU (SwiftShader)
# crash and take the emulator down at 20-cover-landscape (three runs on 20 Nov), with Cielo fine.
adb shell settings put system accelerometer_rotation 0
shape() {  # name WxH(portrait) dpi rotation(0 or 1)
  adb shell wm density $3; adb shell wm size $2
  adb shell settings put system user_rotation $4
  adb shell am force-stop $PKG; adb shell run-as $PKG rm -f files/layout.json files/cuts.txt
  adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 4
  # Wait for the forecast to be laid out (a fixed wait once read "only 0 days"), up to 15 s more
  for i in $(seq 1 15); do [ "$(rows)" -ge 7 ] && break; sleep 1; done
  sleep 1
  shot "$1"; check "$1"; uncut "$1"
}
# No word on a tile may be cut short (21 Dec 2026: "Wettest 16..." and "Hum...y..." reached the phone)
uncut() {
  c=$(adb shell run-as $PKG cat files/cuts.txt 2>/dev/null | tr -d '\r' | tr '\n' ' ')
  [ -z "$c" ] && echo "::notice::$1: every word on the tiles whole" || echo "::error::$1: cut short on a tile: $c"
}
shape 19-cover-portrait 823x1920 320 0
shape 20-cover-landscape 823x1920 320 1
# The phone's own cover turned: its camera cutout and edges leave about 919dp of usable width
# (measured from his photo of Build APK 86, 21 Dec), where the pair once read "Wettest 16..."
shape 20b-cover-landscape-phone 823x1838 320 1
# Narrower still (850dp): the pair must read whole, or give way to the figure and go below the fold
shape 20c-cover-landscape-narrow 823x1700 320 1
shape 21-main-portrait 1503x1568 280 0
shape 22-main-landscape 1503x1568 280 1
shape 23-short-portrait 1080x1920 420 0
# Small phones turned (Play audit, 25 Dec 2026): 640 and 700 x 360 dp. The same three columns, nothing meeting
shape 23b-small-phone-turned 720x1280 320 1
shape 23c-phone-turned 720x1400 320 1
# Approdo: a diary event in Manchester in three hours stands in for Partenza (debug builds only).
# The line sits at the foot of the glance in every shape, and the whole week stays in view.
# The device's shell reads the extra again: single quotes inside keep its spaces and bars whole
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.MainActivity --es landing "'Interview|Deansgate, Manchester M3 2BW|53.4794|-2.2453|180'" >/dev/null; sleep 3
adb shell run-as $PKG cat shared_prefs/cielo.xml 2>/dev/null | grep -o 'name="approdo_debug">[^<]*' | sed 's/^/::notice::stand-in event: /' 
approdo() {
  python3 - "$1" "$(lay)" <<'PY'
import sys,json
name=sys.argv[1]; d=json.loads(sys.argv[2]); a=d.get("approdo"); lim=d["view"]-d["bottomInset"]
if not a: print(f"::error::{name}: no Approdo line laid out")
elif a[3]>lim: print(f"::error::{name}: the Approdo line ends at {a[3]}, view ends at {lim}")
else: print(f"::notice::{name}: Approdo line at {a}")
PY
}
for spec in "24-approdo-cover-portrait 823x1920 320 0" "25-approdo-cover-landscape 823x1920 320 1" \
            "26-approdo-main-portrait 1503x1568 280 0" "27-approdo-main-landscape 1503x1568 280 1"; do
  set -- $spec
  shape $1 $2 $3 $4
  # The line follows the forecast there (a second fetch): wait for it, up to 15 s
  for i in $(seq 1 15); do lay | grep -q '"approdo":\[' && break; sleep 1; done
  shot $1; check $1; approdo $1
done
echo "::notice::with Approdo: $(desc)"
# The line belongs to a day (19 Dec): an event tomorrow shows on today ("tomorrow at"), on tomorrow
# ("at"), and leaves on the fourth day. Then the turned cover scrolled to its foot: the Now tiles
# must run the whole width, not sit under the week alone. Yesterday is held equal to today: with its line
# showing as well, the turned cover has no room for the pair and they rightly go below (Leeds, 23 Dec).
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.MainActivity --es landing "'Interview|Deansgate, Manchester M3 2BW|53.4794|-2.2453|1440'" --es ieri 0 >/dev/null; sleep 3
pick() {  # row, shot name
  read L T R B <<< "$(lay_get "['rows'][$1]")"
  adb shell input tap $(( (L+R)/2 )) $(( (T+B)/2 )); sleep 2; shot $2
  got=$(adb shell run-as $PKG cat files/day.txt 2>/dev/null | tr -d '\r')
  # Giorno: the day brings its own tiles; Rilievo orders them by what stands out, so any order
  ok=0; case "$got" in "$1 $3 "*) case "$got" in *WIND*) case "$got" in *SUN*) case "$got" in *FEELS*) ok=1;; esac;; esac;; esac;; esac
  [ $ok = 1 ] && echo "::notice::$2: day and diary line as they should be ($got)" || echo "::error::$2: expected '$1 $3' with wind, sun and feels like, got '$got'"
}
shape 32-day-main-today 1503x1568 280 0
for i in $(seq 1 15); do lay | grep -q '"approdo":\[' && break; sleep 1; done
pick 1 33-day-main-tomorrow true; pick 2 33b-day-main-third false; pick 6 33c-day-main-seventh false; pick 4 34-day-main-fourth false
shape 35-day-cover-today 823x1920 320 1
for i in $(seq 1 15); do lay | grep -q '"approdo":\[' && break; sleep 1; done
shot 35-day-cover-today; pick 4 36-day-cover-fourth false
for i in 1 2 3; do adb shell input swipe 1400 700 1400 150 300; sleep 0.5; done; sleep 1
shot 37-cover-landscape-foot
python3 - "$(lay)" <<'PY'
import sys,json
d=json.loads(sys.argv[1]); l=d["header"][0]; r=d["rows"][0][2]; dp=d["density"]
# Rilievo: the day's two most relevant tiles stand at the foot of the glance, level with Sunday
foot=d["rows"][-1][3]
held=[x for x in d["tiles"] if x[3]<=foot+2]; t=[x for x in d["tiles"] if x[3]>foot+2]
hb=[]
if len(held)!=2: hb.append(f"{len(held)} tiles at the foot of the glance, not 2")
else:
  if any(abs(x[3]-(foot-6*dp))>2 for x in held): hb.append(f"not level with the week's foot ({[x[3] for x in held]} vs {foot-6*dp:.0f})")
  if abs(min(x[0] for x in held)-l)>2 or abs(max(x[2] for x in held)-d["header"][2])>2: hb.append("not the glance's width")
  if held[0][1] < d["verdict"][3]: hb.append("over the glance's own line")
print("::error::turned cover: "+"; ".join(hb) if hb else f"::notice::turned cover: two tiles at the foot of the glance, {held}")
rows={}
for x in t: rows.setdefault(x[1],[]).append(x)
bad=[y for y,x in rows.items() if abs(min(a[0] for a in x)-l)>2 or abs(max(a[2] for a in x)-r)>2]
print("::error::turned cover: a row of tiles leaves part of the width empty" if bad or not t else f"::notice::turned cover: {len(t)} tiles in {len(rows)} row(s), each from {l} to {r}")
PY
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.MainActivity --es landing none >/dev/null; sleep 2
# Giorno on the cover, upright: a chosen day, scrolled to its own tiles and the foot
shape 38-day-cover-portrait 823x1920 320 0
pick 2 39-day-cover-third false
for i in 1 2 3; do adb shell input swipe 400 1500 400 300 300; sleep 0.5; done; sleep 1
shot 40-day-cover-third-tiles
# Ieri: a stand-in yesterday 4° warmer than today all day (debug builds only). The trace sits under
# today's curve and the line "4° colder than yesterday …" under the glance, with the week whole.
ieri() {
  python3 - "$1" "$(lay)" <<'PY'
import sys,json
name=sys.argv[1]; d=json.loads(sys.argv[2]); a=d.get("ieri"); lim=d["view"]-d["bottomInset"]
if not a: print(f"::error::{name}: no Ieri line laid out")
elif a[3]>lim: print(f"::error::{name}: the Ieri line ends at {a[3]}, view ends at {lim}")
else: print(f"::notice::{name}: Ieri line at {a}")
PY
}
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.MainActivity --es ieri "'-4'" >/dev/null; sleep 2
for spec in "28-ieri-cover-portrait 823x1920 320 0" "29-ieri-cover-landscape 823x1920 320 1" \
            "30-ieri-main-portrait 1503x1568 280 0" "31-ieri-main-landscape 1503x1568 280 1"; do
  set -- $spec
  shape $1 $2 $3 $4
  for i in $(seq 1 10); do lay | grep -q '"ieri":\[' && break; sleep 1; done
  shot $1; check $1; ieri $1
done
echo "::notice::with Ieri: $(desc)"
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.MainActivity --es ieri none >/dev/null; sleep 2
adb shell settings put system user_rotation 0
adb shell wm size reset; adb shell wm density reset; sleep 2
adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 6

# Scrub the day: hold and slide along the curve
read L T R B <<< "$(lay_get "['plot']")"
Y=$(( (T + B) / 2 ))
adb shell input swipe $((L + (R-L)/5)) $Y $((L + (R-L)*4/5)) $Y 3200 &
SW=$!
sleep 2
shot 02-scrub
wait $SW
sleep 1

# Another day: the fourth row of the week
read L T R B <<< "$(lay_get "['rows'][3]")"
if [ -n "$T" ]; then
  # Rows may be below the fold: scroll them into view first
  if [ "$B" -gt $((H - 200)) ]; then adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H*3/4 - (B - H + 600))) 600; sleep 1; OFF=$((B - H + 600)); else OFF=0; fi
  adb shell input tap $(( (L+R)/2 )) $(( (T+B)/2 - OFF ))
  sleep 2
  shot 03-another-day
  echo "::notice::after picking a day: $(desc)"
  adb shell input tap $(( (L+R)/2 )) $(( (T+B)/2 - OFF ))
  sleep 1
fi

# The tiles and the foot
for i in 1 2 3; do adb shell input swipe $((W/2)) $((H*4/5)) $((W/2)) $((H/5)) 250; sleep 0.4; done
sleep 1
shot 04-tiles
# Back to the top, then pull the membrane down to refresh
for i in 1 2 3; do adb shell input swipe $((W/2)) $((H/5)) $((W/2)) $((H*4/5)) 250; sleep 0.4; done
sleep 1
adb shell input swipe $((W/2)) $((H/4)) $((W/2)) $((H*3/4)) 2400 &
SW=$!
sleep 1.6
shot 05-pull
wait $SW
sleep 3

# Places: tap the name, search, add a city
read L T R B <<< "$(lay_get "['header']")"
adb shell input tap $((L + 60)) $(( (T+B)/2 ))
sleep 2
shot 06-places
tap_text "Add a town or city"; sleep 1
adb shell input text "Lisbon"
sleep 5
shot 07-search
tap_text "Add"; sleep 6
shot 08-added
tap_text "Done"; sleep 2
shot 09-lisbon
echo "::notice::after adding: $(desc)"

# Swipe back to the first place, photographed mid-swipe (across the figure, clear of the curve)
read L T R B <<< "$(lay_get "['header']")"
SY=$((B + 80))
adb shell input swipe $((W/5)) $SY $((W*4/5)) $SY 1400 &
SW=$!
sleep 0.8
shot 10-swipe
wait $SW
sleep 2
shot 11-back
echo "::notice::after swiping: $(desc)"

# Settings, from the foot
for i in 1 2 3 4; do adb shell input swipe $((W/2)) $((H*4/5)) $((W/2)) $((H/5)) 250; sleep 0.4; done
sleep 1.5
read L T R B <<< "$(lay_get "['settings']")"
HT=$(lay_get "['height']")
OFF=$(( HT > H ? HT - H : 0 ))
adb shell input tap $(( (L+R)/2 )) $(( (T+B)/2 - OFF ))
sleep 2
shot 12-settings
tap_text "°F"; sleep 1
tap_text "Done"; sleep 2
shot 13-fahrenheit
for i in 1 2 3 4; do adb shell input swipe $((W/2)) $((H/5)) $((W/2)) $((H*4/5)) 250; sleep 0.4; done
sleep 1
read L T R B <<< "$(lay_get "['header']")"
adb shell input tap $((L + 60)) $(( (T+B)/2 ))
sleep 2
tap_text "Remove"; sleep 2
tap_text "Done"; sleep 1
# Celsius again for the rest
adb shell run-as $PKG sh -c "sed -i 's/name=\"fahrenheit\" value=\"true\"/name=\"fahrenheit\" value=\"false\"/' shared_prefs/cielo.xml" 2>/dev/null

# Unfold: the main screen is larger and nearly square (about 832 x 750 dp at this density)
DPI=$(adb shell wm density | grep -o "[0-9]*" | tail -1)
adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity; sleep 6
MW=$(( 832 * DPI / 160 )); MH=$(( 750 * DPI / 160 ))
adb shell wm size ${MW}x${MH}
sleep 0.35
shot 14-unfolding
sleep 3
shot 15-main
echo "::notice::main screen: $(lay | head -c 300)"
read L T R B <<< "$(lay_get "['plot']")"
Y=$(( (T + B) / 2 ))
adb shell input swipe $((L + (R-L)/4)) $Y $((L + (R-L)*3/4)) $Y 3000 &
SW=$!
sleep 2
shot 16-main-scrub
wait $SW
adb shell wm size reset
sleep 0.35
shot 17-folding
sleep 3
shot 18-cover-again

kill %1 2>/dev/null
adb logcat -d > logcat.txt
if grep -q "FATAL EXCEPTION" logcat.txt; then
  grep -A 40 "FATAL EXCEPTION" logcat.txt | grep -E "AndroidRuntime" | head -40 | sed 's/^.*AndroidRuntime: //' | while IFS= read -r line; do echo "::error::$line"; done
  exit 1
fi
adb shell run-as $PKG cat files/crash.txt 2>/dev/null | head -30 | while IFS= read -r line; do echo "::error::$line"; done
if adb shell pidof $PKG >/dev/null; then echo "::notice::Cielo ran every step and is still running"; else echo "::error::Cielo is not running"; exit 1; fi
# And again at the end, opened afresh with its forecast in hand
adb shell am force-stop $PKG; adb logcat -c; adb shell am start -W -n $PKG/.MainActivity >/dev/null; at_rest "opened again"
# A slow network: the bead moves while the forecast is awaited and stops with it, and a slow air quality
# service doesn't keep a forecast that has come waiting more than three seconds
slow() {  # name "sky,air" fewest most (seconds of loading)
  adb shell am force-stop $PKG; adb logcat -c; adb shell am start -W -n $PKG/.MainActivity --es slow "$2" >/dev/null; sleep 4
  at_rest "$1"; local l; l=$(awake | grep -c loading)
  if [ "$l" -ge "$3" ] && [ "$l" -le "$4" ]; then echo "::notice::$1: loading for about $l s"; else echo "::error::$1: loading for about $l s, not $3 to $4"; RESTLESS=1; fi
}
slow "slow forecast" "9000,0" 8 24
slow "slow air quality" "0,20000" 2 9
exit $RESTLESS
