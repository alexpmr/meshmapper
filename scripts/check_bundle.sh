#!/usr/bin/env bash
# Confere um AAB antes do envio ao Google Play: estrutura, identificador, versão, API e permissões.
set -euo pipefail
aab="$1"
tool="${RUNNER_TEMP:-/tmp}/bundletool-1.18.1.jar"
if [ ! -s "$tool" ]; then
  curl -fsSL -o "$tool" https://github.com/google/bundletool/releases/download/1.18.1/bundletool-all-1.18.1.jar
fi
echo "675786493983787ffa11550bdb7c0715679a44e1643f3ff980a529e9c822595c  $tool" | sha256sum -c - > /dev/null

java -jar "$tool" validate --bundle "$aab" > /dev/null
manifest() { java -jar "$tool" dump manifest --bundle "$aab" --xpath "$1"; }
expect() {
  if [ "$2" != "$3" ]; then echo "::error::$1: esperado '$3', encontrado '$2'"; exit 1; fi
  echo "OK | $1 | $2"
}
expect "applicationId" "$(manifest /manifest/@package)" com.pt2vhf.meshmapper
expect "targetSdkVersion" "$(manifest /manifest/uses-sdk/@android:targetSdkVersion)" 37
expect "minSdkVersion" "$(manifest /manifest/uses-sdk/@android:minSdkVersion)" 26
expect "versionName" "$(manifest /manifest/@android:versionName)" "$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)"
# Uma permissão nova muda as respostas dadas ao Play; confira a segurança dos dados antes de incluí-la aqui.
p=android.permission
expect "permissões" "$(manifest /manifest/uses-permission/@android:name | LC_ALL=C sort | xargs)" \
  "$p.ACCESS_COARSE_LOCATION $p.ACCESS_FINE_LOCATION $p.ACCESS_NETWORK_STATE $p.ACCESS_WIFI_STATE $p.BLUETOOTH $p.BLUETOOTH_ADMIN $p.BLUETOOTH_CONNECT $p.BLUETOOTH_SCAN $p.FOREGROUND_SERVICE $p.FOREGROUND_SERVICE_CONNECTED_DEVICE $p.FOREGROUND_SERVICE_LOCATION $p.INTERNET $p.POST_NOTIFICATIONS $p.RECEIVE_BOOT_COMPLETED $p.WAKE_LOCK com.pt2vhf.meshmapper.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
if [ -n "$(manifest /manifest/application/@android:debuggable)" ]; then
  echo "::error::O AAB está marcado como depurável."; exit 1
fi
