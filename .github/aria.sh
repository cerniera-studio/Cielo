#!/usr/bin/env bash
# Aria: photographs the arrival under each kind of air, held mid-entrance (--es freeze <ms>) and
# settled, on the cover screen and the main screen. Then one unheld arrival per kind, to show no
# kind of air can crash it. Shots go to shots/aria-*.png.
set +e
PKG=com.fergusonconsultancy.cielo
mkdir -p shots
alive() { [ "$(adb get-state 2>/dev/null)" = "device" ] || { echo "::error::the emulator went offline at aria: $1"; exit 1; }; }
open_with() {  # air freeze
  adb shell am force-stop $PKG
  if [ -n "$2" ]; then adb shell am start -W -n $PKG/.MainActivity --es aria "'$1'" --es freeze "$2" >/dev/null
  else adb shell am start -W -n $PKG/.MainActivity --es aria "'$1'" >/dev/null; fi
}
shape() {  # WxH dpi name
  adb shell wm density $2; adb shell wm size $1; adb shell settings put system user_rotation 0; sleep 2
  while IFS='|' read -r -u 3 kind air; do
    [ -z "$kind" ] && continue
    for ms in 200 420 760; do
      open_with "$air" $ms; sleep 3
      adb exec-out screencap -p > "shots/aria-$3-$kind-${ms}ms.png" </dev/null; alive "$3 $kind $ms"
    done
    open_with "$air" ""; sleep 4
    adb exec-out screencap -p > "shots/aria-$3-$kind-settled.png" </dev/null; alive "$3 $kind settled"
    echo "::notice::aria: $kind on the $3 screen"
  done 3<<'LIST'
clear|wind=0,cloud=0
gale|wind=55,dir=250,gusts=85,cloud=40
northerly|wind=40,dir=0,cloud=30
downpour|rain=6,cloud=100,wind=12,dir=200
drizzle|rain=0.2,cloud=95
snow|rain=1.5,snow=1,cloud=100
overcast|cloud=95
fog|cloud=100,vis=300
night|night=1,cloud=10
LIST
}
shape 823x1920 320 cover
shape 1503x1568 280 main
adb shell wm size reset; adb shell wm density reset
adb shell am force-stop $PKG
adb logcat -d > aria-logcat.txt
if grep -q "FATAL EXCEPTION" aria-logcat.txt; then
  grep -A 30 "FATAL EXCEPTION" aria-logcat.txt | grep AndroidRuntime | head -30 | sed 's/^.*AndroidRuntime: //' | while IFS= read -r l; do echo "::error::$l"; done
  exit 1
fi
exit 0
