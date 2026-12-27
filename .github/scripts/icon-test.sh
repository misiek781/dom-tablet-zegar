#!/usr/bin/env bash
# Testy na emulatorze (ikony Meteocons, pasek skrótów, paski systemowe, styl Panorama, sekcje Ramka, Dom i Pogoda). Aplikacja musi być już zainstalowana (smoke-test.sh).
# Użycie: icon-test.sh <plik androidTest.apk> <katalog na logi>
set -euo pipefail

APK=$1
LOG_DIR=$2
PKG=pl.msoltysiak.deskclock
RESULT="$LOG_DIR/test-ikon.txt"

mkdir -p "$LOG_DIR"
adb logcat -c || true
adb install -r "$APK"
# Rozdzielczość Galaxy Tab A9, żeby zrzuty Panoramy miały właściwe proporcje.
adb shell wm size 800x1340
sleep 3
# Limit z zapasem: testy Panoramy, Ramki, Dom i Pogody uruchamiają aplikację kilkadziesiąt razy.
timeout 840 adb shell am instrument -w "$PKG.test/androidx.test.runner.AndroidJUnitRunner" | tee "$RESULT" || true
adb logcat -d -v threadtime > "$LOG_DIR/logcat-ikony.txt" || true
adb pull "/sdcard/Android/data/$PKG/files/meteocons.png" "$LOG_DIR/meteocons.png" || true
adb pull "/sdcard/Android/data/$PKG/files/panorama" "$LOG_DIR/" || true
adb pull "/sdcard/Android/data/$PKG/files/ramka" "$LOG_DIR/" || true
adb pull "/sdcard/Android/data/$PKG/files/dom" "$LOG_DIR/" || true
adb pull "/sdcard/Android/data/$PKG/files/pogoda" "$LOG_DIR/" || true
adb shell wm size reset || true

# „am instrument” kończy się kodem 0 także po nieudanym teście.
if ! grep -q '^OK (' "$RESULT"; then
  echo "::error::Testy na emulatorze nie powiodły się"
  exit 1
fi
