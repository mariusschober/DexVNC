#!/usr/bin/env bash
# Shared helpers for the DexVNC developer scripts. Sourced, never executed:
#
#   . "$SCRIPT_DIR/lib.sh"
#
# Loads the git-ignored dev.env (repo root first; when running from a git
# worktree, the main checkout) and provides logging, adb and DeX-display helpers.
# Set DEXVNC_LIB_NO_LOAD=1 before sourcing to skip loading dev.env (tests do this).
# Bash 3.2 compatible (macOS /bin/bash): no associative arrays, no ${var,,}.
# Never print secrets from here: dev.env holds machine-specific values.

# ---- constants -------------------------------------------------------------
APP_ID=io.github.mariusschober.dexvnc
# Viewer launches go through the shortcut entry point, which opens the viewer maximized.
ACTIVITY=.shortcut.ConnectActivity
LAUNCHER=.ui.launcher.LauncherActivity
# The agent desktop (Xvnc :1) listens on the VPS loopback at this port.
AGENT_REMOTE_PORT=5901
# OpenSSH ControlMaster socket of the agent-desktop tunnel (see tunnel.sh).
SSH_CONTROL_SOCKET="$HOME/.ssh/dexvnc-agent.sock"

# ---- output ----------------------------------------------------------------
log()  { printf '==> %s\n' "$*" >&2; }
warn() { printf 'warning: %s\n' "$*" >&2; }
die()  { printf 'error: %s\n' "$*" >&2; exit 1; }

# ---- repository and dev.env ------------------------------------------------
repo_root() {
  local root
  # Anchored to this library's directory, so scripts work from any cwd.
  root="$(git -C "$(dirname "${BASH_SOURCE[0]}")" rev-parse --show-toplevel 2>/dev/null)" || root=""
  [ -n "$root" ] || die "not inside the DexVNC git checkout"
  printf '%s' "$root"
}

# Prints the main checkout (the parent of the common git dir). Prints nothing
# when it cannot be determined.
main_checkout() {
  local root common
  root="$(repo_root)"
  common="$(git -C "$root" rev-parse --git-common-dir 2>/dev/null)" || return 0
  case "$common" in
    /*) ;;
    *) common="$root/$common" ;;
  esac
  common="$(cd "$common" 2>/dev/null && pwd -P)" || return 0
  dirname "$common"
}

load_dev_env() {
  local root main env_file=""
  root="$(repo_root)"
  if [ -f "$root/dev.env" ]; then
    env_file="$root/dev.env"
  else
    main="$(main_checkout)"
    if [ -n "$main" ] && [ -f "$main/dev.env" ]; then
      env_file="$main/dev.env"
    fi
  fi
  [ -n "$env_file" ] || die "dev.env not found (looked in the repo root and the main checkout). Copy dev.env.example to dev.env (git-ignored) and fill it in."
  # shellcheck disable=SC1090
  . "$env_file"
}

# ---- tools and device ------------------------------------------------------
need_cmd() {
  local c
  for c in "$@"; do
    command -v "$c" >/dev/null 2>&1 || die "required command not found: $c"
  done
}

# adb bound to the phone. Every adb call in scripts/ goes through here.
# True when something on this Mac LISTENS on 127.0.0.1:PORT. Asks the kernel
# (lsof) and never connects: a connection through the SSH forward reaches Xvnc,
# and Xvnc black-marks EVERY connection that does not authenticate (5 marks
# block 127.0.0.1 for all tunnel clients). Never use nc -z or banner reads here.
port_listening() {
  lsof -nP -iTCP:"$1" -sTCP:LISTEN -t >/dev/null 2>&1
}

adbx() {
  adb -s "$ANDROID_SERIAL" "$@"
}

# Reads `adb devices` output on stdin. Prints the adb serial to use for the
# phone whose USB serial is $1: the USB entry when it is attached, else its
# wireless-debugging entry, which adb names adb-<serial>-<suffix>._adb-tls-connect._tcp
# when it found the phone over mDNS. Prints nothing when neither is ready.
pick_adb_serial() {
  awk -v want="$1" '
    $2 != "device" { next }
    $1 == want { usb = $1 }
    wifi == "" && index($1, "adb-" want "-") == 1 { wifi = $1 }
    END { if (usb != "") print usb; else if (wifi != "") print wifi }
  '
}

# In DeX the phone's only USB-C port feeds the monitor, keyboard and mouse, so
# adb has to use Wireless debugging. dev.env keeps the USB serial; this swaps in
# the wireless entry for the same phone: the mDNS name, else (after a manual
# `adb connect host:port`, e.g. over Tailscale) any ready device whose
# ro.serialno is the USB serial. Leaves ANDROID_SERIAL alone when nothing matches.
resolve_android_serial() {
  local devices picked cand
  [ -n "${ANDROID_SERIAL:-}" ] || return 0
  command -v adb >/dev/null 2>&1 || return 0
  devices="$(adb devices 2>/dev/null || true)"
  picked="$(printf '%s\n' "$devices" | pick_adb_serial "$ANDROID_SERIAL")"
  if [ -z "$picked" ]; then
    for cand in $(printf '%s\n' "$devices" | awk '$2 == "device" { print $1 }'); do
      if [ "$(adb -s "$cand" shell getprop ro.serialno 2>/dev/null | tr -d '\r')" = "$ANDROID_SERIAL" ]; then
        picked="$cand"
        break
      fi
    done
  fi
  if [ -n "$picked" ] && [ "$picked" != "$ANDROID_SERIAL" ]; then
    ANDROID_SERIAL="$picked"
    log "phone reached over Wireless debugging"
  fi
}

need_device() {
  local state
  [ -n "${ANDROID_SERIAL:-}" ] || die "ANDROID_SERIAL is not set in dev.env (see dev.env.example)"
  state="$(adbx get-state 2>/dev/null || true)"
  [ "$state" = device ] || die "phone ($ANDROID_SERIAL) is not ready (adb state: ${state:-not connected}). Unlock it and check the USB cable or Wireless debugging (in DeX the port is usually taken: pair with adb pair), then retry."
}

# Prints the pid of the running app (first pid), or nothing when it is not running.
app_pid() {
  adbx shell pidof "$APP_ID" 2>/dev/null | tr -d '\r' | awk 'NR == 1 { print $1 }' || true
}

# ---- DeX display lookup (parsers read stdin so they can be tested) --------

# Reads `adb shell dumpsys display` text on stdin. Prints the id of the external
# DeX display: a display whose block carries FLAG_EXTERNAL_DEX_HOSTING, else one
# with type EXTERNAL or HDMI. Prints nothing when there is none. Display 0 is
# never returned. DisplayDeviceInfo lines are skipped: they carry hardware ids,
# not display ids.
parse_dex_display_from_dumpsys() {
  awk '
    /DisplayDeviceInfo\{/ { next }
    {
      if (match($0, /mDisplayId=[0-9]+/)) cur = substr($0, RSTART + 11, RLENGTH - 11)
      id = cur
      if (match($0, /displayId [0-9]+/)) id = substr($0, RSTART + 10, RLENGTH - 10)
      if (id == "" || id + 0 == 0) next
      if (dex == "" && $0 ~ /FLAG_EXTERNAL_DEX_HOSTING/) dex = id
      else if (ext == "" && $0 ~ /type (EXTERNAL|HDMI)([^A-Za-z_]|$)/) ext = id
    }
    END {
      if (dex != "") print dex
      else if (ext != "") print ext
    }
  '
}

# Reads `cmd display get-displays` style text on stdin. Prints the highest
# non-zero display id it mentions (the external display is normally the newest
# one). Prints nothing when there is none.
parse_highest_display_id() {
  awk '
    {
      s = $0
      while (match(s, /[Dd]isplay ?[Ii]d[ =:]?[0-9]+/)) {
        t = substr(s, RSTART, RLENGTH)
        sub(/.*[^0-9]/, "", t)
        if (t + 0 > best) best = t + 0
        s = substr(s, RSTART + RLENGTH)
      }
    }
    END { if (best > 0) print best }
  '
}

# Prints the DeX/external display id of the phone, or nothing (= default display).
dex_display_id() {
  local id
  id="$(adbx shell dumpsys display 2>/dev/null | parse_dex_display_from_dumpsys || true)"
  if [ -z "$id" ]; then
    id="$(adbx shell cmd display get-displays 2>/dev/null | parse_highest_display_id || true)"
  fi
  printf '%s' "$id"
}

# Loads dev.env unless a test asked otherwise.
if [ "${DEXVNC_LIB_NO_LOAD:-0}" != 1 ]; then
  load_dev_env
  resolve_android_serial
fi
