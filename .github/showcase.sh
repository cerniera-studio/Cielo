#!/usr/bin/env bash
# Showcase pictures for the studio's site (cerniera-studio.github.io): Cielo over a mix of places,
# at home and abroad, on the cover screen and the main screen. Nothing here can fail the run.
set +e
PKG=com.fergusonconsultancy.cielo
mkdir -p shots
lay() { adb shell run-as $PKG cat files/layout.json 2>/dev/null; }
lay_get() { lay | python3 -c "import sys,json;d=json.load(sys.stdin);v=d$1;print(*v) if isinstance(v,list) else print(v)" 2>/dev/null; }
rows() { lay | python3 -c "import sys,json;print(len(json.load(sys.stdin)['rows']))" 2>/dev/null || echo 0; }
tap_text() {
  adb shell uiautomator dump /sdcard/ui.xml 2>&1 | grep -v "dumped to"; adb pull /sdcard/ui.xml ui.xml >/dev/null 2>&1
  b=$(python3 - "$1" <<'PY'
import re,sys
x=open('ui.xml',encoding='utf-8').read()
for m in re.finditer(r'<node [^>]*?text="([^"]*)"[^>]*?content-desc="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x):
    if sys.argv[1] in (m.group(1), m.group(2)):
        a,b,c,d=map(int,m.groups()[2:]);print((a+c)//2,(b+d)//2);break
PY
)
  if [ -n "$b" ]; then adb shell input tap $b; return 0; else echo "::warning::showcase: no '$1' on screen"; return 1; fi
}
shape() {  # WxH dpi : the screen to photograph on, upright
  adb shell wm density $2; adb shell wm size $1; adb shell settings put system user_rotation 0
  adb shell run-as $PKG rm -f files/layout.json
  adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 4
  for i in $(seq 1 15); do [ "$(rows)" -ge 7 ] && break; sleep 1; done
}
# Each place is set as Cielo's only place, written into its settings the way Places saves them
# (searching by typing on the emulator lost letters: "Edinburgh" became Edinburg, Texas).
put_place() {  # name detail lat lon
  python3 - "$@" > /tmp/cielo.xml <<'PY'
import sys, json, html
name, detail, lat, lon = sys.argv[1], sys.argv[2], float(sys.argv[3]), float(sys.argv[4])
p = {"id": "%.3f,%.3f" % (lat, lon), "name": name, "detail": detail, "lat": lat, "lon": lon, "here": False}
print("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <string name=\"places\">%s</string>\n    <boolean name=\"fahrenheit\" value=\"false\" />\n</map>" % html.escape(json.dumps([p])))
PY
  adb shell am force-stop $PKG
  # Straight into the app's own folder through run-as (it can't read /data/local/tmp)
  adb shell run-as $PKG mkdir -p shared_prefs
  adb exec-in run-as $PKG sh -c "cat > shared_prefs/cielo.xml" < /tmp/cielo.xml
  echo "settings now: $(adb shell run-as $PKG cat shared_prefs/cielo.xml </dev/null | grep -o 'name&quot;: &quot;[^&]*' | head -1)"
}
# name|detail|lat|lon|screen. Cover: 823 x 1920 at 320 dpi; main: 1503 x 1568 at 280 (the Fold's dp).
# Read from descriptor 3, so the adb commands inside can't swallow the list.
while IFS='|' read -r -u 3 slug name detail lat lon screen; do
  [ -z "$slug" ] && continue
  put_place "$name" "$detail" "$lat" "$lon"
  if [ "$screen" = cover ]; then shape 823x1920 320; else shape 1503x1568 280; fi
  sleep 2
  adb exec-out screencap -p > "shots/showcase-$screen-$slug.png" </dev/null
  echo "::notice::showcase: $name on the $screen screen ($(rows) days laid out)"
done 3<<'LIST'
edinburgh|Edinburgh|Scotland, United Kingdom|55.9533|-3.1883|cover
london|London|England, United Kingdom|51.5072|-0.1276|main
new-york|New York|New York, United States|40.7128|-74.0060|cover
tokyo|Tokyo|Japan|35.6762|139.6503|main
cape-town|Cape Town|South Africa|-33.9249|18.4241|cover
reykjavik|Reykjavík|Iceland|64.1466|-21.9426|main
LIST
adb shell wm size reset; adb shell wm density reset
exit 0
