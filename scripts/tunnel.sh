#!/usr/bin/env bash
# Mac-side tunnel to the agent desktop and the phone's adb reverse.
#
#   scripts/tunnel.sh agent    start the SSH tunnel if needed, then set adb reverse
#   scripts/tunnel.sh status   show the SSH master, the local port and adb reverse
#   scripts/tunnel.sh stop     close the SSH tunnel and remove the adb reverse
#
# Data path: phone 127.0.0.1:5901 -> adb reverse -> Mac 127.0.0.1:LOCAL_PORT_AGENT_DESKTOP
#            -> SSH forward -> VPS 127.0.0.1:5901 (agent desktop, Xvnc :1).
# Only the agent desktop is tunnelled. The user's desktop is never touched.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=lib.sh
. "$SCRIPT_DIR/lib.sh"

usage() {
  cat <<'EOF'
usage: scripts/tunnel.sh agent|status|stop

  agent   open the SSH tunnel to the agent desktop and set adb reverse
  status  show tunnel, local port and adb reverse state (exit 1 if not up)
  stop    close the tunnel and remove the adb reverse
EOF
}

case "${1:-}" in
  agent|status|stop) ;;
  -h|--help) usage; exit 0 ;;
  *) usage >&2; exit 2 ;;
esac

require_tunnel_vars() {
  [ -n "${SSH_ALIAS_AGENT_DESKTOP:-}" ] || die "SSH_ALIAS_AGENT_DESKTOP is not set in dev.env (see dev.env.example)"
  [ -n "${LOCAL_PORT_AGENT_DESKTOP:-}" ] || die "LOCAL_PORT_AGENT_DESKTOP is not set in dev.env (see dev.env.example)"
}

# True when the SSH ControlMaster for the agent desktop is alive.
master_up() {
  [ -S "$SSH_CONTROL_SOCKET" ] || return 1
  ssh -S "$SSH_CONTROL_SOCKET" -O check "$SSH_ALIAS_AGENT_DESKTOP" >/dev/null 2>&1
}

# True when the local end of the tunnel is listening (never connects: see
# port_listening in lib.sh for why a probe would black-mark us on Xvnc).
local_port_open() {
  port_listening "$LOCAL_PORT_AGENT_DESKTOP"
}

# True when adb sees the phone as ready (needs ANDROID_SERIAL).
phone_ready() {
  [ -n "${ANDROID_SERIAL:-}" ] && [ "$(adbx get-state 2>/dev/null || true)" = device ]
}

cmd_agent() {
  need_cmd ssh lsof adb
  require_tunnel_vars

  if master_up; then
    local_port_open \
      || die "the tunnel is up but 127.0.0.1:$LOCAL_PORT_AGENT_DESKTOP is not listening. Run scripts/tunnel.sh stop, then agent again."
    log "agent tunnel already running"
  else
    if local_port_open; then
      die "127.0.0.1:$LOCAL_PORT_AGENT_DESKTOP is already in use by another process, often an ssh session that has a LocalForward for the same alias. Close it, then retry."
    fi
    rm -f "$SSH_CONTROL_SOCKET"
    log "opening SSH tunnel via $SSH_ALIAS_AGENT_DESKTOP"
    # ClearAllForwardings drops every forward from ~/.ssh/config (and the command
    # line), so a LocalForward on the alias cannot collide with ours. The one
    # forward we need is then added through the control socket.
    # -f forks after login and the child keeps the stdout/stderr it inherited,
    # so `tunnel.sh agent | tee` would never see EOF. ssh writes to a log instead.
    tunnel_log="${SSH_CONTROL_SOCKET%.sock}.log"
    : >"$tunnel_log"
    ssh -f -N -M -S "$SSH_CONTROL_SOCKET" -E "$tunnel_log" \
      -o ClearAllForwardings=yes \
      -o ServerAliveInterval=15 \
      -o BatchMode=yes \
      -o ConnectTimeout=10 \
      "$SSH_ALIAS_AGENT_DESKTOP" </dev/null >/dev/null 2>>"$tunnel_log" \
      || die "SSH tunnel failed (see $tunnel_log). Check that Tailscale is up on this Mac and that ssh reaches $SSH_ALIAS_AGENT_DESKTOP."
    # sshd sets TCP_NODELAY on a connection only when a session starts on it. With
    # -N alone, Nagle stays on server->client and small replies wait for the
    # previous segment's ACK (about +1 RTT while updates stream). One short command
    # over the master is enough, and unlike a long-running one (sleep) it leaves no
    # process behind on the server when the tunnel closes.
    ssh -S "$SSH_CONTROL_SOCKET" "$SSH_ALIAS_AGENT_DESKTOP" true </dev/null >/dev/null 2>>"$tunnel_log" \
      || warn "could not start the no-delay session; the tunnel works, about one RTT slower"
    ssh -S "$SSH_CONTROL_SOCKET" -O forward \
      -L "$LOCAL_PORT_AGENT_DESKTOP:127.0.0.1:$AGENT_REMOTE_PORT" \
      "$SSH_ALIAS_AGENT_DESKTOP" >/dev/null \
      || { ssh -S "$SSH_CONTROL_SOCKET" -O exit "$SSH_ALIAS_AGENT_DESKTOP" >/dev/null 2>&1 || true
           die "could not forward 127.0.0.1:$LOCAL_PORT_AGENT_DESKTOP to the agent desktop"; }

    tries=0
    until local_port_open; do
      tries=$((tries + 1))
      [ "$tries" -le 25 ] || die "tunnel started but 127.0.0.1:$LOCAL_PORT_AGENT_DESKTOP is not listening"
      sleep 0.2
    done
  fi

  if phone_ready; then
    adbx reverse "tcp:$AGENT_REMOTE_PORT" "tcp:$LOCAL_PORT_AGENT_DESKTOP" >/dev/null \
      || die "adb reverse failed"
    printf 'phone 127.0.0.1:%s → agent desktop\n' "$AGENT_REMOTE_PORT"
  else
    warn "phone not ready, so adb reverse was not set. Connect the phone and run: scripts/tunnel.sh agent"
  fi
}

cmd_status() {
  local rc=0 list
  need_cmd ssh lsof
  require_tunnel_vars

  if master_up; then
    printf 'ssh master:      up (%s)\n' "$SSH_CONTROL_SOCKET"
  else
    printf 'ssh master:      down\n'
    rc=1
  fi

  if local_port_open; then
    printf 'local port:      127.0.0.1:%s listening\n' "$LOCAL_PORT_AGENT_DESKTOP"
  else
    printf 'local port:      127.0.0.1:%s closed\n' "$LOCAL_PORT_AGENT_DESKTOP"
    rc=1
  fi

  if phone_ready; then
    list="$(adbx reverse --list 2>/dev/null || true)"
    case "$list" in
      *"tcp:$AGENT_REMOTE_PORT"*) printf 'adb reverse:    set\n' ;;
      *) printf 'adb reverse:    not set\n'; rc=1 ;;
    esac
  else
    printf 'adb reverse:    phone not ready, not checked\n'
  fi

  exit "$rc"
}

cmd_stop() {
  need_cmd ssh
  require_tunnel_vars

  if master_up; then
    ssh -S "$SSH_CONTROL_SOCKET" -O exit "$SSH_ALIAS_AGENT_DESKTOP" >/dev/null 2>&1 || true
  fi
  if master_up; then
    warn "ssh tunnel is still up; leaving its control socket in place"
  else
    rm -f "$SSH_CONTROL_SOCKET"
    log "ssh tunnel closed"
  fi

  if [ -n "${ANDROID_SERIAL:-}" ] && phone_ready; then
    adbx reverse --remove "tcp:$AGENT_REMOTE_PORT" >/dev/null 2>&1 || true
    log "adb reverse tcp:$AGENT_REMOTE_PORT removed"
  else
    warn "phone not ready, so adb reverse was left as it is"
  fi
}

case "$1" in
  agent) cmd_agent ;;
  status) cmd_status ;;
  stop) cmd_stop ;;
esac
