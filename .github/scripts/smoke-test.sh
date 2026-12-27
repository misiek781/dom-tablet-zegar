#!/usr/bin/env bash
# Test startu: instaluje APK, uruchamia MainActivity i pilnuje, czy aplikacja działa dalej.
# Użycie: smoke-test.sh <plik.apk> <katalog na logi> [styl ekranu, np. panorama]
set -euo pipefail

APK=$1
LOG_DIR=$2
STYLE=${3:-}
PKG=pl.msoltysiak.deskclock
ACTIVITY="$PKG/.MainActivity"
START_TIMEOUT_S=90
# Dłużej niż 10 s, po których aplikacja pierwszy raz pobiera pogodę.
WATCH_S=30

mkdir -p "$LOG_DIR"
LOGCAT="$LOG_DIR/logcat.txt"

adb logcat -c || true
adb logcat -v threadtime > "$LOGCAT" &
LOGCAT_PID=$!

finish() {
  local status=$?
  adb exec-out screencap -p > "$LOG_DIR/ekran.png" || true
  adb shell dumpsys activity activities > "$LOG_DIR/activities.txt" 2>&1 || true
  sleep 2
  kill "$LOGCAT_PID" 2>/dev/null || true
  exit "$status"
}
trap finish EXIT

fail() {
  echo "::error::Test startu: $1"
  echo "--- Awarie i wpisy aplikacji z logcatu ---"
  grep -aE 'AndroidRuntime|DeskClock|Fatal signal|ANR in' "$LOGCAT" | tail -n 80 || true
  exit 1
}

# „ps” bez opcji pokazuje wszystkie procesy na Androidzie 6, a „ps -A” na nowszych.
app_pid() {
  adb shell 'ps; ps -A' 2>/dev/null | tr -d '\r' | awk -v p="$PKG" '$NF == p && !n++ { print $2 }' || true
}

# App.kt sam przechwytuje wyjątki (wpis „AWARIA:”) i uruchamia aplikację ponownie, więc
# w logu może nie być „FATAL EXCEPTION”, a po chwili proces znowu istnieje.
check_crash() {
  if grep -aqE "DeskClock *: AWARIA:|Process: $PKG,|ANR in $PKG|>>> $PKG <<<" "$LOGCAT"; then
    fail "aplikacja uległa awarii"
  fi
}

is_resumed() {
  adb shell dumpsys activity activities 2>/dev/null | tr -d '\r' \
    | grep -E "ResumedActivity.*$PKG/\.MainActivity" >/dev/null
}

# -g przyznaje uprawnienia, żeby pytanie o nie nie zasłoniło MainActivity.
adb install -r -g "$APK"
if [ -n "$STYLE" ]; then
  # Styl wybiera się w ustawieniach, więc test podkłada gotowy plik preferencji (możliwe tylko w APK debug).
  adb shell am force-stop "$PKG"
  PREFS=$(mktemp)
  printf '<map><string name="face_style">%s</string></map>\n' "$STYLE" > "$PREFS"
  adb push "$PREFS" /data/local/tmp/deskclock-prefs.xml
  adb shell chmod 644 /data/local/tmp/deskclock-prefs.xml
  adb shell run-as "$PKG" cp /data/local/tmp/deskclock-prefs.xml "shared_prefs/${PKG}_preferences.xml"
  adb shell run-as "$PKG" cat "shared_prefs/${PKG}_preferences.xml" | grep -q "$STYLE" || fail "nie ustawiono stylu $STYLE"
fi
# Limit czasu, bo przy awarii w onCreate „am start -W” może nie wrócić.
timeout 60 adb shell am start -W -n "$ACTIVITY" || echo "am start nie zakończyło się poprawnie"

pid=""
for ((i = 0; i < START_TIMEOUT_S; i++)); do
  check_crash
  if is_resumed; then
    pid=$(app_pid)
    if [ -n "$pid" ]; then break; fi
  fi
  sleep 1
done
if [ -z "$pid" ]; then fail "MainActivity nie pojawiła się w ciągu $START_TIMEOUT_S s"; fi
echo "MainActivity działa (PID $pid), obserwacja przez $WATCH_S s"

for ((i = 0; i < WATCH_S; i++)); do
  sleep 1
  check_crash
done

now=$(app_pid)
if [ "$now" != "$pid" ]; then fail "proces aplikacji zniknął lub wystartował ponownie (PID $pid -> ${now:-brak})"; fi
if ! is_resumed; then fail "MainActivity nie jest już na pierwszym planie"; fi
echo "OK: aplikacja wystartowała i działa"
