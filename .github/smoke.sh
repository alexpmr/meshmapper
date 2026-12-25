#!/bin/sh
# Opens the app on an emulator and starts recording against a radio that is not there.
set -eu
app=com.pt2vhf.meshmapper
mkdir -p smoke
trap 'adb logcat -d > smoke/logcat.txt' EXIT
adb install app-debug.apk
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION BLUETOOTH_SCAN BLUETOOTH_CONNECT POST_NOTIFICATIONS; do
    adb shell pm grant $app android.permission.$p
done
adb emu geo fix -47.8828 -15.7939
cat > prefs.xml <<'X'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="radio">AA:BB:CC:DD:EE:FF</string><string name="radio_name">Teste</string><boolean name="share" value="false" /></map>
X
adb push prefs.xml /data/local/tmp/settings.xml
adb shell "run-as $app sh -c 'mkdir -p shared_prefs && cat /data/local/tmp/settings.xml > shared_prefs/settings.xml'"
adb shell am start -W -n $app/.MainActivity
sleep 25
adb exec-out screencap -p > smoke/open.png
adb shell uiautomator dump /sdcard/ui.xml && adb pull /sdcard/ui.xml smoke/ui.xml
# Centre of the start button, from its bounds="[x1,y1][x2,y2]".
xy=$(python3 - <<'P'
import re, xml.etree.ElementTree as e
n = next(n for n in e.parse('smoke/ui.xml').iter('node') if n.get('text') == 'Começar a mapear')
a, b, c, d = map(int, re.findall(r'\d+', n.get('bounds')))
print((a + c) // 2, (b + d) // 2)
P
)
adb shell input tap $xy
sleep 8
adb exec-out screencap -p > smoke/recording.png
adb shell dumpsys activity services $app | tee smoke/services.txt | grep -q 'isForeground=true'
adb shell pidof $app
if adb logcat -d | grep -A20 'FATAL EXCEPTION'; then exit 1; fi
