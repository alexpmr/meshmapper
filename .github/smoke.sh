#!/bin/sh
# Opens the app on an emulator and starts recording against a radio that is not there.
set -eu
app=com.pt2vhf.meshmapper
mkdir -p smoke
trap 'adb logcat -d > smoke/logcat.txt' EXIT
adb root
adb wait-for-device
adb install app.apk
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION BLUETOOTH_SCAN BLUETOOTH_CONNECT POST_NOTIFICATIONS; do
    adb shell pm grant $app android.permission.$p
done
# On a slow emulator the launcher may stop answering, and Android's dialog about it would cover this app. The log still
# tells when it is this app that fails.
adb shell settings put global hide_error_dialogs 1
adb emu geo fix -47.8828 -15.7939
# Opens the app with the test radio and the given extra settings.
open_with() {
    # The emulator's connection may drop for a moment on a busy machine.
    adb wait-for-device
    adb shell am force-stop $app
    cat > prefs.xml <<X
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="radio">AA:BB:CC:DD:EE:FF</string><string name="radio_name">Teste</string><boolean name="share" value="false" />$1</map>
X
    # A release build does not allow run-as, so root writes the file and hands it to the app.
    data=/data/data/$app
    adb shell mkdir -p $data/shared_prefs
    adb push prefs.xml $data/shared_prefs/settings.xml
    adb shell "chown -R \$(stat -c %u:%g $data) $data/shared_prefs && restorecon -R $data/shared_prefs"
    # A dialog from before the setting above goes away with the launcher, which starts again by itself.
    adb shell am force-stop com.google.android.apps.nexuslauncher
    adb shell am start -W -n $app/.MainActivity
    sleep 2
    adb exec-out screencap -p > smoke/splash.png
    sleep 25
}

# Taps the centre of what is called $1, from its bounds="[x1,y1][x2,y2]".
tap() {
    adb wait-for-device
    adb shell uiautomator dump /sdcard/ui.xml && adb pull /sdcard/ui.xml smoke/ui.xml
    xy=$(python3 - "$1" <<'P'
import re, sys, xml.etree.ElementTree as e
nodes = list(e.parse('smoke/ui.xml').iter('node'))
n = next((n for n in nodes if sys.argv[1] in (n.get('text'), n.get('content-desc'))), None)
if n is None:
    sys.exit(f"{sys.argv[1]!r} is not on screen: " + ' | '.join(f"{n.get('package')}: {n.get('text')}" for n in nodes if n.get('text')))
a, b, c, d = map(int, re.findall(r'\d+', n.get('bounds')))
print((a + c) // 2, (b + d) // 2)
P
)
    adb shell input tap $xy
    sleep 8
}

scroll() {
    adb shell input swipe 540 1500 540 1000 600
    sleep 2
}

# Taps what is called $1 in a dialog, scrolling down to it.
reach() {
    for _ in 1 2 3 4 5 6 7 8; do
        adb shell uiautomator dump /sdcard/ui.xml && adb pull /sdcard/ui.xml smoke/ui.xml
        if grep -qF "\"$1\"" smoke/ui.xml; then break; fi
        scroll
    done
    tap "$1"
}

screen_has() {
    adb shell uiautomator dump /sdcard/ui.xml && adb pull /sdcard/ui.xml smoke/ui.xml
    grep -q "$1" smoke/ui.xml || { echo "$1 is not on screen"; grep -o 'text="[^"]*"' smoke/ui.xml; exit 1; }
}

check_recording() {
    adb wait-for-device
    adb exec-out screencap -p > "smoke/$1.png"
    adb shell dumpsys activity services $app | tee smoke/services.txt | grep -q 'isForeground=true'
    adb shell pidof $app
    if adb logcat -d | grep -A20 "FATAL EXCEPTION\|ANR in $app"; then exit 1; fi
}

# First use: the two notices, then the recording starts.
open_with ''
adb exec-out screencap -p > smoke/notice-radio.png
tap 'Continuar'
adb exec-out screencap -p > smoke/notice-location.png
tap 'Aceitar'
check_recording first

# Coverage about 60 km across, and a place far away where nothing was heard, which is not part of it.
adb shell am force-stop $app
db=/data/data/$app/databases
now=$(date +%s)000
since=$((now - 4 * 3600000))
cat > seed.sql <<X
INSERT INTO sample (time, lat, lon, acc, rssi, snr, margin, hops, preset, queued, heard_back) VALUES
($since, -15.55, -48.15, 5, -90, 8, 25, 0, 'LONG_FAST', 0, 0), ($((since + 7200000)), -15.80, -47.88, 5, -110, -5, 12, 0, 'LONG_FAST', 0, 1),
($now, -16.05, -47.65, 5, -120, -15, 2, 1, 'LONG_FAST', 0, 0), ($now, -10.0, -40.0, 5, NULL, NULL, NULL, NULL, 'LONG_FAST', 0, 0);
INSERT INTO passed VALUES (-3160, -9215), (-3161, -9215), (-3161, -9214);
X
adb push seed.sql /data/local/tmp/seed.sql
adb shell "sqlite3 $db/samples.db < /data/local/tmp/seed.sql && chown -R \$(stat -c %u:%g $db) $db && restorecon -R $db"

# With radios that have worked before, recording starts by itself.
open_with '<boolean name="accepted" value="true" /><string name="known_radios">AA:BB:CC:DD:EE:FF Teste&#10;AA:BB:CC:DD:EE:00 Outro</string><int name="log_node_AA:BB:CC:DD:EE:FF" value="1" /><int name="log_sf_AA:BB:CC:DD:EE:FF" value="11" /><string name="log_preset_AA:BB:CC:DD:EE:FF">LONG_FAST</string>'
check_recording again
adb exec-out screencap -p > smoke/map.png
tap 'Enquadrar a cobertura'
adb exec-out screencap -p > smoke/framed.png
tap 'Minha posição'
adb exec-out screencap -p > smoke/followed.png
tap 'Girar no sentido do deslocamento'
adb exec-out screencap -p > smoke/heading.png
tap 'Manter o norte para cima'
tap 'Meu sinal'
adb exec-out screencap -p > smoke/signal.png
tap 'Fechar'
tap 'Minhas estatísticas'
adb exec-out screencap -p > smoke/stats.png
tap 'Fechar'
tap 'Histórico'
adb exec-out screencap -p > smoke/history.png
tap 'RSSI -110 dBm, SNR -5.0 dB'
adb exec-out screencap -p > smoke/picked.png
# Close to the phone, so that the region to download below is small.
tap 'Minha posição'
tap 'Configurações'
adb exec-out screencap -p > smoke/settings.png
reach 'Testar se a rede me ouve'
adb exec-out screencap -p > smoke/active.png
tap 'Ligar'
reach 'Criar no centro do mapa'
tap 'Raio de 200 m'
adb exec-out screencap -p > smoke/private.png
tap 'Criar'
screen_has 'Área 1, raio de 200 m'
reach 'Cores para daltônicos'
reach 'Mapa escuro'
reach 'Baixar a região da tela'
sleep 45
adb exec-out screencap -p > smoke/offline.png
screen_has '1 região baixada'
scroll
reach 'Manter a tela ligada'
reach 'Som ao ouvir a rede'
adb exec-out screencap -p > smoke/options.png
tap 'Fechar'
adb exec-out screencap -p > smoke/dark.png
screen_has 'Área privada: nada é gravado aqui\|Procurando os rádios'
adb shell dumpsys window | grep -q 'KEEP_SCREEN_ON'

tap 'Configurações'
tap 'Procurar outro rádio'
adb exec-out screencap -p > smoke/radios.png
screen_has 'Cabo USB'
tap 'Cancelar'

# Changing the radio while recording goes on with the other one.
tap 'Configurações'
tap 'Outro'
check_recording switched
adb shell cat /data/data/$app/shared_prefs/settings.xml | grep -q '<string name="radio">AA:BB:CC:DD:EE:00<'

adb shell input keyevent BACK
sleep 3
adb exec-out screencap -p > smoke/quit.png
tap 'Sair'
if adb shell dumpsys activity services $app | grep -q 'isForeground=true'; then echo 'Still recording after quitting'; exit 1; fi
if adb shell dumpsys activity recents | grep -q "Recent #.*$app"; then echo 'Still open after quitting'; exit 1; fi
