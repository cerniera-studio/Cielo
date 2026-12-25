#!/usr/bin/env bash
# Cielo's widget (25 Dec 2026), on Android 16, the Fold's Android:
#  1. drawn by its own code at every size over invented weather; any fault in where its words land fails the run
#  2. placed on a real home screen, photographed, tapped, and Cielo opens on its place
#  3. the hourly fetch is really booked (Android 14 and later refuse it without ACCESS_NETWORK_STATE)
set +e
PKG=com.fergusonconsultancy.cielo; fail=0
bad() { echo "::error::$1"; fail=1; }
mkdir -p shots
until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do sleep 2; done; sleep 15
adb shell input keyevent 82; adb shell settings put global hide_error_dialogs 1
adb install -r "$(ls app/build/outputs/apk/debug/*.apk | head -1)"
adb logcat -c
adb shell am start -W -n $PKG/.WidgetMatrix
for i in $(seq 1 120); do adb shell run-as $PKG ls files/widget-matrix.done >/dev/null 2>&1 && break; sleep 2; done
adb exec-out run-as $PKG tar -C files -cf - widget-matrix > m.tar && tar -xf m.tar -C shots
adb shell run-as $PKG cat files/widget-matrix.failed 2>/dev/null | grep . && bad "the size test stopped: see above"
[ -s shots/widget-matrix/faults.txt ] || bad "the size test wrote no report"
echo "::notice::widget: $(head -1 shots/widget-matrix/faults.txt), $(($(wc -l < shots/widget-matrix/faults.txt) - 1)) faults"
tail -n +2 shots/widget-matrix/faults.txt | grep . && bad "the widget's words collide, run past the glass or are cut: see above"

# At home in Leeds, written the way Places saves it; Cielo fetches the forecast itself
adb shell run-as $PKG mkdir -p shared_prefs
adb exec-in run-as $PKG sh -c "cat > shared_prefs/cielo.xml" <<'XML'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="places">[{&quot;id&quot;:&quot;55.953,-3.188&quot;,&quot;name&quot;:&quot;Edinburgh&quot;,&quot;detail&quot;:&quot;Scotland&quot;,&quot;lat&quot;:55.9533,&quot;lon&quot;:-3.1883,&quot;here&quot;:false},{&quot;id&quot;:&quot;53.800,-1.549&quot;,&quot;name&quot;:&quot;Leeds&quot;,&quot;detail&quot;:&quot;England&quot;,&quot;lat&quot;:53.7997,&quot;lon&quot;:-1.5492,&quot;here&quot;:true}]</string>
    <boolean name="fahrenheit" value="false" />
    <string name="wind">mph</string>
</map>
XML
adb shell am force-stop $PKG
ui() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml ui.xml >/dev/null 2>&1; }
# find <regex over text|content-desc> -> centre of the first node that matches
find() { ui; python3 - "$1" <<'PY'
import re,sys
for n in re.findall(r'<node [^>]*>',open('ui.xml',encoding='utf-8').read()):
    t=re.search(r' text="([^"]*)"',n)[1]; d=re.search(r'content-desc="([^"]*)"',n)[1]
    if re.search(sys.argv[1],t) or re.search(sys.argv[1],d):
        a=list(map(int,re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n).groups())); print((a[0]+a[2])//2,(a[1]+a[3])//2); break
PY
}
adb shell am start -W -n $PKG/.MainActivity --es open widget; sleep 14
adb exec-out screencap -p > shots/widget-sheet.png
adb shell input keyevent KEYCODE_HOME; sleep 2
adb shell am start -n $PKG/.WidgetMatrix --ez pin true; sleep 5
adb exec-out screencap -p > shots/widget-pin.png
B=$(find "^Add( automatically| to home screen)?$"); [ -n "$B" ] && adb shell input tap $B
sleep 4; adb shell input keyevent KEYCODE_HOME; sleep 6
W=$(find "^Leeds, "); [ -n "$W" ] || { adb shell input swipe 900 1200 100 1200 200; sleep 3; W=$(find "^Leeds, "); }
adb exec-out screencap -p > shots/widget-home.png
if [ -z "$W" ]; then bad "the widget isn't on the home screen, or doesn't show Leeds"
else
  echo "::notice::on the home screen it reads: $(grep -o 'content-desc="Leeds, [^"]*"' ui.xml | head -1)"
  adb shell input tap $W; sleep 6
  adb exec-out screencap -p > shots/widget-tapped.png
  adb shell dumpsys activity activities | grep -m1 -i "topResumedActivity" | grep -q $PKG || bad "a tap on the widget didn't open Cielo"
  ui; grep -o 'content-desc="[^"]*°[^"]*"' ui.xml | head -2
  grep -q 'content-desc="Leeds' ui.xml || echo "::warning::couldn't read which place Cielo opened on"
fi
if adb shell dumpsys jobscheduler | grep -q "$PKG/.RainJob"; then echo "::notice::the hourly fetch is booked on Android $(adb shell getprop ro.build.version.release | tr -d '\r')"; else bad "the hourly fetch is not booked"; fi
adb logcat -b crash -d | grep -A12 "Process: $PKG" | grep . && bad "Cielo closed unexpectedly"
adb logcat -d | grep -E "Cerniera|not drawn" | tail -20
exit $fail
