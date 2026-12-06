#!/usr/bin/env bash
# DexVNC device logs. Ctrl-C stops.
#
#   scripts/logcat.sh [--clear] [--stats]
#
#   (default)  DexVNC* logs, AndroidRuntime errors and native crashes (libc, DEBUG).
#              While the app runs, the stream is limited to its pid. A relaunch
#              (new pid) restarts the stream, and when the app is not running the
#              stream shows all processes.
#   --clear    clear the device log buffer first
#   --stats    only DexVNC/Stats lines (one JSON object per second), pretty-printed
#              with jq when jq is installed
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=lib.sh
. "$SCRIPT_DIR/lib.sh"

usage() {
  cat <<'EOF'
usage: scripts/logcat.sh [--clear] [--stats]

  --clear  clear the device log buffer first
  --stats  only DexVNC/Stats lines (JSON per second), pretty-printed with jq
EOF
}

clear=0
stats=0
while [ "$#" -gt 0 ]; do
  case "$1" in
    --clear) clear=1 ;;
    --stats) stats=1 ;;
    -h|--help) usage; exit 0 ;;
    *) usage >&2; die "unknown argument: $1" ;;
  esac
  shift
done

need_cmd adb
need_device

if [ "$clear" -eq 1 ]; then
  adbx logcat -c
  log "device log buffer cleared"
fi

if [ "$stats" -eq 1 ]; then
  if command -v jq >/dev/null 2>&1; then
    adbx logcat -v raw 'DexVNC/Stats:V' '*:S' | jq -R 'fromjson? // .'
  else
    warn "jq not installed: printing raw JSON lines"
    adbx logcat -v raw 'DexVNC/Stats:V' '*:S'
  fi
  exit 0
fi

FILTER=(DexVNC*:V AndroidRuntime:E libc:F DEBUG:F '*:S')
child=""

# Stop the background logcat. Called on exit, so Ctrl-C leaves no adb behind.
stop_child() {
  if [ -n "$child" ]; then
    kill "$child" 2>/dev/null || true
    wait "$child" 2>/dev/null || true
    child=""
  fi
}
trap stop_child EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

last=""
waiting=0
while :; do
  if [ "$(adbx get-state 2>/dev/null || true)" != device ]; then
    stop_child
    last=""
    if [ "$waiting" -eq 0 ]; then
      warn "phone not ready; waiting for it to reconnect"
      waiting=1
    fi
    sleep 2
    continue
  fi
  waiting=0

  pid="$(app_pid)"
  # Start or restart the stream when the app pid changed or the stream died.
  if [ -z "$child" ] || [ "$pid" != "$last" ] || ! kill -0 "$child" 2>/dev/null; then
    stop_child
    if [ -n "$pid" ]; then
      log "following app pid $pid (Ctrl-C to stop)"
      adb -s "$ANDROID_SERIAL" logcat -v time --pid="$pid" "${FILTER[@]}" &
    else
      log "app not running: DexVNC and crash logs from all processes (Ctrl-C to stop)"
      adb -s "$ANDROID_SERIAL" logcat -v time "${FILTER[@]}" &
    fi
    child=$!
    last="$pid"
  fi
  sleep 1
done
