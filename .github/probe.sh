set +e
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break; sleep 2; done; sleep 25
adb install -r "$(ls app/build/outputs/apk/debug/*.apk | head -1)"
adb logcat -G 8M; adb logcat -c
P="ChapelAllerton,53.829,-1.538;ChapelAllertonS,53.820,-1.530;Leeds,53.7997,-1.5492;Headingley,53.8195,-1.5790;Roundhay,53.8380,-1.5000;MoortownN,53.8520,-1.5450;Scholes,53.8290,-1.4290;Barwick,53.8300,-1.3930;Harewood,53.9010,-1.5250;Wetherby,53.9280,-1.3860;Otley,53.9050,-1.6920;Haworth,53.8320,-1.9560;IlkleyMoor,53.9080,-1.8300;Malham,54.0600,-2.1530;Didsbury,53.4170,-2.2310;Camden,51.5390,-0.1426;Morley,53.7490,-1.6020;Grassington,54.0710,-1.9980;Montmartre,48.8867,2.3431;Brooklyn,40.6782,-73.9442"
adb shell "am start -W -n com.fergusonconsultancy.cielo/.GeoProbe --es at '$P'"
for i in $(seq 1 60); do adb logcat -d -s GEOP | grep -q "END" && break; sleep 5; done
adb logcat -d -s GEOP | sed 's/.*GEOP *: //' | sed 's/^/GEOP /'; adb logcat -d | grep -iE "geocod" | tail -15; exit 0
