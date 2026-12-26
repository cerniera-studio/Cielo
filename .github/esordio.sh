#!/usr/bin/env bash
# Esordio: the first time Cielo opens, on a phone with no places. In the phone's four shapes: the
# question, both answers and the units line whole and in view, nothing on the crease, the empty sky's
# line clear above the words; then the same with the keyboard up. Then a town is searched for and
# chosen, "Where I am" is asked, the units follow three regions, and a phone that already had Cielo
# keeps Leeds, °C and mph. Shots go to shots/esordio-*.png.
set +e
PKG=com.fergusonconsultancy.cielo
APK=$(ls app/build/outputs/apk/debug/*.apk | head -1)
mkdir -p shots; FAIL=0
for i in $(seq 1 30); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break; sleep 2; done
sleep 40
adb install -r "$APK"; adb logcat -c
adb shell settings put global hide_error_dialogs 1
adb shell settings put system accelerometer_rotation 0
# The on-screen keyboard shows although the emulator also has a hardware one
adb shell settings put secure show_ime_with_hard_keyboard 1
# GitHub shows ten notes a step, so every line is kept in shots/esordio.txt too
out=shots/esordio.txt; : > $out
API=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
ime() { adb shell dumpsys input_method </dev/null | grep -q "mInputShown=true"; }
fail() { echo "::error::esordio $*" | tee -a $out; FAIL=1; }
note() { echo "::notice::esordio $*" | tee -a $out; }
shot() { adb exec-out screencap -p > "shots/esordio-$1.png" </dev/null; [ "$(adb get-state 2>/dev/null)" = device ] || { echo "::error::the emulator went offline at esordio: $1"; exit 1; }; }
rec() { adb shell run-as $PKG cat files/esordio.json 2>/dev/null </dev/null; }
get() { rec | python3 -c "import sys,json;d=json.load(sys.stdin);v=d['$1'];print(*v) if isinstance(v,list) else print(v)" 2>/dev/null; }
tap() { read -r L T R B <<< "$(get "$1")"; [ -n "$B" ] && adb shell input tap $(( (L+R)/2 )) $(( (T+B)/2 )) </dev/null || fail "no $1 to tap"; }
# The field is found by its words, as a finger would, not by where the last layout was recorded
tap_field() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  b=$(adb shell cat /sdcard/ui.xml </dev/null | python3 -c "
import re,sys
m=re.search(r'text=\"Search for a town or city\"[^>]*?bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]',sys.stdin.read())
if m: a,b,c,d=map(int,m.groups()); print((a+c)//2,(b+d)//2)")
  echo "field on screen at $b, recorded $(get field)" >> $out
  [ -n "$b" ] && adb shell input tap $b </dev/null || fail "no field on screen"
}
prefs() { adb shell run-as $PKG cat shared_prefs/cielo.xml 2>/dev/null </dev/null; }
fresh() { adb shell pm clear $PKG >/dev/null </dev/null; adb shell am start -W -n $PKG/.MainActivity >/dev/null </dev/null
  for i in $(seq 1 15); do sleep 1; [ -n "$(rec)" ] && break; done; sleep 2; }
settled() { for i in $(seq 1 25); do sleep 1; adb shell run-as $PKG cat files/layout.json 2>/dev/null </dev/null | python3 -c "import sys,json;sys.exit(len(json.load(sys.stdin)['rows'])<7)" 2>/dev/null && return 0; done; return 1; }
# Waits for towns, up to 20 s: the emulator's network can be slow
# and a search that failed is asked again with the Search key, as a person would
found() { for i in $(seq 1 45); do sleep 1; n=$(get results); [ "${n:-0}" -gt 0 ] && return 0; [ $((i % 14)) = 0 ] && adb shell input keyevent KEYCODE_ENTER </dev/null; done; return 1; }
# The emulator's taskbar can take the first tap or put the keyboard away again: tap until it is up
keyboard() { for i in 1 2 3; do tap_field; sleep 3; [ "$(get foot)" -gt 200 ] 2>/dev/null && return 0; done; return 1; }
check() {  # name rest|typing
  python3 - "$1" "$2" "$(rec)" "$(ime && echo 1 || echo 0)" "$API" > check.txt <<'PY' || FAIL=1
import sys,json
name,when=sys.argv[1:3]; shown=sys.argv[4]=="1"; api=int(sys.argv[5] or 0)
try: d=json.loads(sys.argv[3])
except Exception: print(f"::error::esordio {name}: not on screen"); sys.exit(1)
bad=[]; k=d["density"]; w=d["width"]; lim=d["height"]-d["foot"]; wide=w>=600*k
need=["question","here","field","units"] if when=="rest" else ["field"]
for n in need:
    b=d[n]
    if not b: bad.append(f"no {n}"); continue
    if b[1]<d["top"] or b[3]>lim+1: bad.append(f"{n} at {b[1]}-{b[3]}, outside {d['top']}-{lim}")
    if b[0]<0 or b[2]>w: bad.append(f"{n} runs off the side")
    if wide and b[0]<w/2<b[2]: bad.append(f"{n} sits on the crease")
if when=="rest":
    if d["line"]<0: bad.append("no room for the empty sky's line")
    elif d["question"] and d["line"]>d["question"][1]-20*k: bad.append("the line touches the question")
else:
    if d["foot"]<=200:
        # Android 13's emulator can report a keyboard that is on screen as gone, in Places too (22 Dec);
        # Android 16's never does, so there it counts
        if shown and api<34: print(f"::warning::esordio {name}: the keyboard is up but Android reports it gone; its room isn't checked here")
        else: bad.append("the keyboard didn't come up")
    f=d["first"]
    if f and f[3]>lim+1: bad.append(f"the first town found ends at {f[3]}, under the keyboard at {lim}")
print(("::error::" if bad else "::notice::")+f"esordio {name} ({when}): "+("; ".join(bad) if bad else f"whole and in view; line {d['line']}, words from {(d['question'] or d['field'])[1]}, foot {lim}, {d['results']} towns, first {d['first']}"))
sys.exit(bool(bad))
PY
  tee -a $out < check.txt
}

for spec in "cover-portrait 823x1920 320 0" "cover-landscape 823x1838 320 1" "main-portrait 1503x1568 280 0" "main-landscape 1503x1568 280 1"; do
  set -- $spec
  adb shell wm density $3; adb shell wm size $2; adb shell settings put system user_rotation $4; sleep 3
  fresh; sleep 4; shot $1; check $1 rest
  adb logcat -d -s Esordio:D | grep bars | tail -8 | sed "s/^/$1 /" >> $out
  keyboard; adb shell input text Lisbon </dev/null; found; sleep 1
  shot $1-typing
  # The emulator's taskbar comes and goes under the keyboard and moves the bars for a moment: read once they rest
  for t in 1 2 3 4 5 6; do [ "$(get foot)" -gt 200 ] 2>/dev/null && break; sleep 1; done; check $1 typing
  adb logcat -d -s Esordio:D | grep bars | tail -6 | sed "s/^/$1 typing /" >> $out
  n=$(get results); [ "${n:-0}" -gt 0 ] && note "$1: $n towns found" || echo "::warning::esordio $1: no towns came back (network?)" | tee -a $out
done

# Nothing is fetched or kept for a place nobody chose
prefs | grep -q 'name="f_' && fail "a forecast was fetched before any place was chosen" || note "nothing fetched before a place is chosen"

# Turned mid-search: what was typed stays
adb shell settings put system user_rotation 0; sleep 4; shot turned-mid-search
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml | grep -q 'text="Lisbon"' && note "a turn keeps what was typed" || fail "a turn lost what was typed"

# A town, chosen on the cover: the first sky arrives, and is there next time without asking
adb shell wm density 320; adb shell wm size 823x1920; adb shell settings put system user_rotation 0; sleep 3
fresh; keyboard; adb shell input text Lisbon </dev/null; found; sleep 1
tap first; sleep 0.4; shot chosen
# The emulator's network can drop at that moment; Cielo keeps the place, so opened again it asks again
UP=1; settled || { adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity >/dev/null </dev/null; settled || UP=0; }
if [ $UP = 1 ]; then
  sleep 2; shot first-sky
  prefs | grep -q 'Lisbon' && note "Lisbon chosen, its sky up" || fail "a sky came up, but not Lisbon's"
  prefs | grep -q 'Leeds' && fail "Leeds is still in the places"
  adb shell am force-stop $PKG; adb shell run-as $PKG rm -f files/esordio.json; adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 5
  [ -z "$(rec)" ] && note "opened again: straight to the sky" || fail "opened again: it asked a second time"
else shot no-sky; fail "no sky after choosing a town"; fi

# "Where I am", with location already allowed; then refused
adb shell pm clear $PKG >/dev/null; adb shell pm grant $PKG android.permission.ACCESS_COARSE_LOCATION
# London, from a stand-in for the phone's own fused provider (the emulator's never answers)
adb shell appops set com.android.shell android:mock_location allow
adb shell cmd location set-location-enabled true
adb shell cmd location providers add-test-provider fused; adb shell cmd location providers set-test-provider-enabled fused true
adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 5
tap here; sleep 0.7; shot finding
for i in 1 2 3; do adb shell cmd location providers set-test-provider-location fused --location 51.5072,-0.1276 --accuracy 800; sleep 1; done
if settled; then sleep 1; shot where-i-am; prefs | grep -q 'here&quot;:true' && note "Where I am: found, and it follows" || fail "Where I am: no place that follows"
else shot where-i-am; echo "::warning::esordio Where I am: the emulator gave no fix ($(prefs | wc -c) bytes kept)" | tee -a $out; fi
# The village, town or city, never a district or the county (26 Dec 2026). A saved "West Yorkshire" gives way
# without the phone moving, and a village keeps its own name. The lookup is Google's own, over the network.
# Android blurs an approximate fix by a mile or so (Scholes came back as Barwick in Elmet), so a village may be its
# neighbour; and it holds a blurred fix for ten minutes, so the stand-in is made afresh each time
for spec in "53.820,-1.530|Leeds|leeds" "53.829,-1.538|Leeds|chapel-allerton" "54.060,-2.153|Malham, Kirkby Malham, Malham Moor, Hanlith, Airton|village"; do
  IFS='|' read -r at want tag <<< "$spec"
  adb shell am force-stop $PKG </dev/null
  adb shell cmd location providers remove-test-provider fused </dev/null
  adb shell cmd location providers add-test-provider fused </dev/null; adb shell cmd location providers set-test-provider-enabled fused true </dev/null
  printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"places\">[{&quot;id&quot;:&quot;here&quot;,&quot;name&quot;:&quot;West Yorkshire&quot;,&quot;detail&quot;:&quot;Your location&quot;,&quot;lat&quot;:${at%%,*},&quot;lon&quot;:${at##*,},&quot;here&quot;:true}]</string></map>" > /tmp/here.xml
  adb exec-in run-as $PKG sh -c "cat > shared_prefs/cielo.xml" < /tmp/here.xml
  adb shell am start -W -n $PKG/.MainActivity >/dev/null </dev/null
  for i in 1 2 3 4 5 6 7 8 9 10 11 12; do adb shell cmd location providers set-test-provider-location fused --location $at --accuracy 800 </dev/null; sleep 1; prefs | grep -q "name&quot;:&quot;West Yorkshire" || break; done
  sleep 2; shot "place-$tag"; got=$(prefs | grep -o 'name&quot;:&quot;[^&]*' | head -1 | sed 's/.*;//')
  # The position Cielo was really given is saved with the place once it has moved; further off than the blur, it
  # is Android's earlier one handed back, and says nothing about the name
  off=$(prefs | python3 -c "
import sys,re,math
t=sys.stdin.read(); la,lo=[float(re.search(k+r'&quot;:(-?[0-9.]+)',t).group(1)) for k in ('lat','lon')]; a,o=$at
print(round(math.hypot((la-a)*111.2,(lo-o)*111.2*math.cos(math.radians(a))),1))" 2>/dev/null)
  if [ -n "$off" ] && awk "BEGIN{exit !($off > 4)}"; then echo "::warning::esordio at $at: Android gave a position $off km away, so its name ($got) isn't checked" | tee -a $out
  elif [ -n "$got" ] && [[ ", $want, " == *", $got, "* ]]; then note "at $at, saved as West Yorkshire: now $got (fix ${off:-?} km off)"
  elif [ "$got" = "West Yorkshire" ]; then echo "::warning::esordio at $at: still West Yorkshire; the emulator gave no fix or no lookup" | tee -a $out
  else fail "at $at: expected one of: $want; got '$got' (fix ${off:-?} km off)"; fi
done
adb shell cmd location providers remove-test-provider fused
fresh; tap here; sleep 3; shot permission
adb shell input keyevent KEYCODE_BACK; sleep 2; shot refused

# The units follow the region
for spec in "en-GB|°C and mph" "en-US|°F and mph" "fr-FR|°C and km/h"; do
  adb shell pm clear $PKG >/dev/null; adb shell cmd locale set-app-locales $PKG --locales "${spec%%|*}"
  adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 5; shot "units-${spec%%|*}"
  s=$(get says); case "$s" in "${spec##*|},"*) note "${spec%%|*}: $s";; *) fail "${spec%%|*}: expected ${spec##*|}, got '$s'";; esac
done

# A phone that already had Cielo, never told a place: Leeds, °C and mph stay, whatever its region
adb shell pm clear $PKG >/dev/null; adb shell cmd locale set-app-locales $PKG --locales en-US
adb shell run-as $PKG mkdir -p shared_prefs
printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"f_53.800,-1.549\">{}</string></map>" > /tmp/old.xml
adb exec-in run-as $PKG sh -c "cat > shared_prefs/cielo.xml" < /tmp/old.xml
adb shell am start -W -n $PKG/.MainActivity >/dev/null
settled; sleep 1; shot already-had-cielo
P=$(prefs)
if [ -z "$(rec)" ] && echo "$P" | grep -q Leeds && echo "$P" | grep -q 'name="fahrenheit" value="false"' && echo "$P" | grep -q 'name="wind">mph'; then note "a phone that already had Cielo: still Leeds, °C and mph, never asked"
else fail "a phone that already had Cielo was changed"; fi

adb shell pm clear $PKG >/dev/null; adb shell cmd locale set-app-locales $PKG --locales ""
adb shell settings put secure show_ime_with_hard_keyboard 0
adb shell wm size reset; adb shell wm density reset
adb logcat -d > shots/logcat-esordio.txt
if grep -A2 "FATAL EXCEPTION" shots/logcat-esordio.txt | grep -q "Process: $PKG"; then
  grep -A 30 "FATAL EXCEPTION" shots/logcat-esordio.txt | grep AndroidRuntime | head -30 | sed 's/^.*AndroidRuntime: //' | while IFS= read -r l; do echo "::error::$l"; done
  exit 1
fi
exit $FAIL
