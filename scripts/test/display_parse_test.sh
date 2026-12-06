#!/usr/bin/env bash
# Self-test for the DeX display parsers in scripts/lib.sh. Needs no phone:
#   scripts/test/display_parse_test.sh
# The samples are anonymised, hand-written excerpts in the shape of
# `adb shell dumpsys display` and `adb shell cmd display get-displays`.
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

# Sample 1: the DeX display (id 11) carries FLAG_EXTERNAL_DEX_HOSTING. An
# ordinary external monitor (id 3, type EXTERNAL) is listed before it, so the
# DeX flag must win. Hardware ids in DisplayDeviceInfo must not be used.
dumpsys_sample_dex() {
  cat <<'EOF'
Display Manager State:
  mFirstTimeAfterBoot=false
Display Devices: size=3
  DisplayDeviceInfo{"Built-in Screen": uniqueId="local:0", 1080 x 2340, modeId 1, defaultModeId 1, state ON, type BUILT_IN, FLAG_DEFAULT_DISPLAY, FLAG_ROTATES_WITH_CONTENT}
  DisplayDeviceInfo{"Monitor A": uniqueId="local:2", 2560 x 1440, modeId 1, defaultModeId 1, state ON, type HDMI, FLAG_PRESENTATION}
  DisplayDeviceInfo{"Dell S2419H": uniqueId="local:3", 1920 x 1080, modeId 1, defaultModeId 1, state ON, type HDMI, FLAG_EXTERNAL_DEX_HOSTING}
Logical Displays: size=3
  Display 0:
    mDisplayId=0
    mIsEnabled=true
    mBaseDisplayInfo=DisplayInfo{"Built-in Screen", displayId 0, displayGroupId 0, FLAG_DEFAULT_DISPLAY, real 1080 x 2340, type BUILT_IN}
  Display 3:
    mDisplayId=3
    mIsEnabled=true
    mBaseDisplayInfo=DisplayInfo{"Monitor A", displayId 3, displayGroupId 0, FLAG_PRESENTATION, real 2560 x 1440, type EXTERNAL}
  Display 11:
    mDisplayId=11
    mIsEnabled=true
    mBaseDisplayInfo=DisplayInfo{"Dell S2419H", displayId 11, displayGroupId 0, FLAG_EXTERNAL_DEX_HOSTING, FLAG_PRESENTATION, real 1920 x 1080, type EXTERNAL}
Display Power: state=ON
EOF
}

# Sample 2: no DeX flag, a single external monitor (id 7). Expect 7.
dumpsys_sample_external() {
  cat <<'EOF'
Display Devices: size=2
  DisplayDeviceInfo{"Built-in Screen": uniqueId="local:0", 1080 x 2340, state ON, type BUILT_IN, FLAG_DEFAULT_DISPLAY}
  DisplayDeviceInfo{"USB-C Monitor": uniqueId="local:5", 2560 x 1440, state ON, type HDMI, FLAG_PRESENTATION}
Logical Displays: size=2
  Display 0:
    mDisplayId=0
    mBaseDisplayInfo=DisplayInfo{"Built-in Screen", displayId 0, FLAG_DEFAULT_DISPLAY, type BUILT_IN}
  Display 7:
    mDisplayId=7
    mBaseDisplayInfo=DisplayInfo{"USB-C Monitor", displayId 7, FLAG_PRESENTATION, type EXTERNAL}
EOF
}

# Sample 3: built-in display only. Expect nothing (= default display).
dumpsys_sample_builtin_only() {
  cat <<'EOF'
Display Devices: size=1
  DisplayDeviceInfo{"Built-in Screen": uniqueId="local:0", 1080 x 2340, state ON, type BUILT_IN, FLAG_DEFAULT_DISPLAY}
Logical Displays: size=1
  Display 0:
    mDisplayId=0
    mBaseDisplayInfo=DisplayInfo{"Built-in Screen", displayId 0, FLAG_DEFAULT_DISPLAY, type BUILT_IN}
EOF
}

# Sample 4: `cmd display get-displays` style output. Highest non-zero id wins.
displays_sample() {
  cat <<'EOF'
Display id 0, name=Built-in Screen, state ON, type BUILT_IN
Display id 4, name=Dell S2419H, state ON, type EXTERNAL
Display id 2, name=Overlay, state ON, type VIRTUAL
EOF
}

# Sample 5: get-displays with only the built-in display. Expect nothing.
displays_sample_builtin_only() {
  printf 'Display id 0, name=Built-in Screen, state ON, type BUILT_IN\n'
}

check "dumpsys: DeX flag beats an earlier EXTERNAL display" \
  "11" "$(dumpsys_sample_dex | parse_dex_display_from_dumpsys)"
check "dumpsys: plain EXTERNAL display is used when no DeX flag" \
  "7" "$(dumpsys_sample_external | parse_dex_display_from_dumpsys)"
check "dumpsys: built-in only gives no display" \
  "" "$(dumpsys_sample_builtin_only | parse_dex_display_from_dumpsys)"
check "get-displays: highest non-zero id" \
  "4" "$(displays_sample | parse_highest_display_id)"
check "get-displays: built-in only gives no display" \
  "" "$(displays_sample_builtin_only | parse_highest_display_id)"

if [ "$failures" -ne 0 ]; then
  printf '%s check(s) failed\n' "$failures" >&2
  exit 1
fi
printf 'all display parser checks passed\n'
