#!/usr/bin/env bash
# Build, install and launch DexVNC on the phone. Launches on the DeX display
# when one is present, otherwise on the phone's own screen.
#
#   scripts/deploy.sh [--release] [--no-build] [--connect agent] [--no-launch]
#
#   (no flags)       debug build, install, start the launcher
#   --release        build :app:assembleRelease instead (not with --connect)
#   --no-build       install the APK that is already built
#   --connect agent  start the viewer straight at the agent desktop. Debug builds
#                    only. Needs `scripts/tunnel.sh agent` running; sets
#                    `adb reverse tcp:5901 tcp:<LOCAL_PORT_AGENT_DESKTOP>`.
#   --no-launch      install only (with --connect, still sets the reverse)
#
# Only the agent desktop is supported. The password is read from the 8-byte
# vncpasswd file, sent as an intent extra and never printed.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=lib.sh
. "$SCRIPT_DIR/lib.sh"

usage() {
  cat <<'EOF'
usage: scripts/deploy.sh [--release] [--no-build] [--connect agent] [--no-launch]

  --release        build the release variant (not combinable with --connect)
  --no-build       skip Gradle, install the existing APK
  --connect agent  open the viewer on the agent desktop (debug build, needs tunnel)
  --no-launch      install only
EOF
}

release=0
build=1
launch=1
connect=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --release) release=1 ;;
    --no-build) build=0 ;;
    --no-launch) launch=0 ;;
    --connect)
      [ "$#" -ge 2 ] || die "--connect needs a target (agent)"
      connect="$2"
      shift
      ;;
    -h|--help) usage; exit 0 ;;
    *) die "unknown argument: $1 (see --help)" ;;
  esac
  shift
done

if [ -n "$connect" ]; then
  [ "$connect" = agent ] || die "unknown --connect target: $connect (supported: agent)"
  [ "$release" -eq 0 ] || die "--connect needs a debug build (the viewer test extras are debug-only); drop --release"
fi

REPO="$(repo_root)"
need_cmd adb
need_device

if [ -n "$connect" ]; then
  need_cmd xxd nc wc
  [ -n "${LOCAL_PORT_AGENT_DESKTOP:-}" ] || die "LOCAL_PORT_AGENT_DESKTOP is not set in dev.env"
  [ -n "${VNC_PASSWD_FILE_AGENT:-}" ] || die "VNC_PASSWD_FILE_AGENT is not set in dev.env"
  [ -f "$VNC_PASSWD_FILE_AGENT" ] || die "agent password file not found (VNC_PASSWD_FILE_AGENT in dev.env)"
  size="$(wc -c < "$VNC_PASSWD_FILE_AGENT" | tr -d ' ')"
  [ "$size" = 8 ] || die "agent password file must be 8 bytes in vncpasswd format (found $size bytes)"
  nc -z 127.0.0.1 "$LOCAL_PORT_AGENT_DESKTOP" >/dev/null 2>&1 \
    || die "nothing listens on 127.0.0.1:$LOCAL_PORT_AGENT_DESKTOP. Run scripts/tunnel.sh agent first."
fi

if [ "$release" -eq 1 ]; then
  task=":app:assembleRelease"
  apk="$REPO/app/build/outputs/apk/release/app-release.apk"
else
  task=":app:assembleDebug"
  apk="$REPO/app/build/outputs/apk/debug/app-debug.apk"
fi

if [ "$build" -eq 1 ]; then
  log "building $task"
  (cd "$REPO" && ./gradlew "$task")
fi
[ -f "$apk" ] || die "APK not found: $apk (build first, drop --no-build)"

# install APK: keeps data, allows downgrades; falls back to a plain reinstall.
install_apk() {
  local apk="$1" out
  if out="$(adbx install -r -d --no-incremental "$apk" 2>&1)"; then
    case "$out" in *Success*) return 0 ;; esac
  fi
  warn "install with -d --no-incremental failed, retrying with -r only"
  if out="$(adbx install -r "$apk" 2>&1)"; then
    case "$out" in *Success*) return 0 ;; esac
  fi
  printf '%s\n' "$out" >&2
  return 1
}

log "installing $(basename "$apk")"
install_apk "$apk" || die "installation failed"

# start_activity DISPLAY_ID COMPONENT [am start extras...]
# An empty display id starts the activity on the default display.
start_activity() {
  local disp="$1" comp="$2" out
  shift 2
  if [ -n "$disp" ]; then
    if ! out="$(adbx shell am start --display "$disp" -n "$comp" "$@" 2>&1)"; then
      die "am start failed for $comp"
    fi
  else
    if ! out="$(adbx shell am start -n "$comp" "$@" 2>&1)"; then
      die "am start failed for $comp"
    fi
  fi
  case "$out" in
    *Error*|*error:*) die "could not start $comp: $(printf '%s' "$out" | tail -n 1)" ;;
  esac
}

if [ -n "$connect" ]; then
  # The reverse makes 127.0.0.1:5901 on the phone reach the Mac's tunnel port.
  adbx reverse "tcp:$AGENT_REMOTE_PORT" "tcp:$LOCAL_PORT_AGENT_DESKTOP" >/dev/null \
    || die "adb reverse failed"
  log "phone 127.0.0.1:$AGENT_REMOTE_PORT -> agent desktop (adb reverse set)"
fi

if [ "$launch" -eq 0 ]; then
  log "installed; not launching (--no-launch)"
  exit 0
fi

disp="$(dex_display_id)"
if [ -n "$disp" ]; then
  log "DeX display id: $disp"
else
  warn "no DeX display found; launching on the phone's own screen"
fi

if [ -n "$connect" ]; then
  # Password: obfuscated vncpasswd bytes as hex. Never echo it, never set -x.
  hex="$(xxd -p "$VNC_PASSWD_FILE_AGENT" | tr -d '\n')"
  [ "${#hex}" -eq 16 ] || die "could not encode the agent password file"
  log "starting the viewer on the agent desktop"
  start_activity "$disp" "$APP_ID/$ACTIVITY" \
    --es host 127.0.0.1 \
    --ei port "$AGENT_REMOTE_PORT" \
    --es password_obf_hex "$hex"
  unset hex
else
  log "starting the launcher"
  start_activity "$disp" "$APP_ID/$LAUNCHER"
fi

log "deployed. Logs: scripts/logcat.sh"
