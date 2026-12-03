#!/usr/bin/env bash
# Showcase pictures for the studio's site (cerniera-studio.github.io): Cielo over a mix of places,
# at home and abroad, on the cover screen and the main screen. Each place is added through Places
# the way a person would (search, Add, Done), photographed, and left in the list. Nothing here can
# fail the run: a place that won't add is reported and skipped.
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
  adb shell am force-stop $PKG; adb shell run-as $PKG rm -f files/layout.json
  adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 4
  for i in $(seq 1 15); do [ "$(rows)" -ge 7 ] && break; sleep 1; done
}
add_place() {  # search text (spaces as %s)
  read L T R B <<< "$(lay_get "['header']")"
  [ -z "$T" ] && { echo "::warning::showcase: no header to open Places"; return 1; }
  adb shell input tap $((L + 60)) $(( (T+B)/2 )); sleep 2
  tap_text "Add a town or city" || { adb shell input keyevent KEYCODE_BACK; return 1; }
  sleep 1; adb shell input text "$1"; sleep 5
  tap_text "Add" || { adb shell input keyevent KEYCODE_BACK; sleep 1; adb shell input keyevent KEYCODE_BACK; return 1; }
  sleep 6; tap_text "Done"; sleep 3
  for i in $(seq 1 15); do [ "$(rows)" -ge 7 ] && break; sleep 1; done
  sleep 1
}
# name, search, screen. Cover: 823 x 1920 at 320 dpi; main: 1503 x 1568 at 280 (the Fold's dp)
while IFS='|' read -r name search screen; do
  [ -z "$name" ] && continue
  if [ "$screen" = cover ]; then shape 823x1920 320; else shape 1503x1568 280; fi
  if add_place "$search"; then
    adb exec-out screencap -p > "shots/showcase-$screen-$name.png"; echo "::notice::showcase: $name on the $screen screen"
  else
    echo "::warning::showcase: couldn't add $name"
  fi
done <<'LIST'
edinburgh|Edinburgh|cover
london|London|main
new-york|New%sYork|cover
tokyo|Tokyo|main
cape-town|Cape%sTown|cover
reykjavik|Reykjavik|main
LIST
adb shell wm size reset; adb shell wm density reset
exit 0
