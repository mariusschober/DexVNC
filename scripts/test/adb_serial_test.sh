#!/usr/bin/env bash
# Self-test for pick_adb_serial in scripts/lib.sh. Needs no phone:
#   scripts/test/adb_serial_test.sh
# The serials below are made up; real ones live only in the git-ignored dev.env.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
DEXVNC_LIB_NO_LOAD=1
# shellcheck source=../lib.sh
. "$HERE/../lib.sh"

failures=0

# check NAME EXPECTED ACTUAL
check() {
  if [ "$2" = "$3" ]; then
    printf 'PASS %s\n' "$1"
  else
    printf 'FAIL %s: expected [%s], got [%s]\n' "$1" "$2" "$3" >&2
    failures=$((failures + 1))
  fi
}

WANT=TESTSERIAL01

usb_and_wifi() {
  cat <<'EOF'
List of devices attached
adb-TESTSERIAL01-Ab3dEf._adb-tls-connect._tcp	device
TESTSERIAL01	device

EOF
}

wifi_only() {
  cat <<'EOF'
* daemon not running; starting now at tcp:5037
* daemon started successfully
List of devices attached
adb-OTHERPHONE99-Zz9yXw._adb-tls-connect._tcp	device
adb-TESTSERIAL01-Ab3dEf._adb-tls-connect._tcp	device

EOF
}

usb_unauthorized_wifi_offline() {
  cat <<'EOF'
List of devices attached
TESTSERIAL01	unauthorized
adb-TESTSERIAL01-Ab3dEf._adb-tls-connect._tcp	offline

EOF
}

prefix_lookalike() {
  # TESTSERIAL012 must not match TESTSERIAL01 (the dash after the serial matters).
  cat <<'EOF'
List of devices attached
adb-TESTSERIAL012-Qq1wEr._adb-tls-connect._tcp	device
TESTSERIAL012	device

EOF
}

check "USB entry wins over the wireless one" \
  "$WANT" "$(usb_and_wifi | pick_adb_serial "$WANT")"
check "wireless entry of the same phone when USB is absent" \
  "adb-TESTSERIAL01-Ab3dEf._adb-tls-connect._tcp" "$(wifi_only | pick_adb_serial "$WANT")"
check "unauthorized or offline entries are not ready" \
  "" "$(usb_unauthorized_wifi_offline | pick_adb_serial "$WANT")"
check "a longer serial with the same prefix does not match" \
  "" "$(prefix_lookalike | pick_adb_serial "$WANT")"
check "no devices" \
  "" "$(printf 'List of devices attached\n\n' | pick_adb_serial "$WANT")"

if [ "$failures" -ne 0 ]; then
  printf '%s check(s) failed\n' "$failures" >&2
  exit 1
fi
printf 'all adb serial checks passed\n'
