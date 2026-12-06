# server/: tailnet forwarder for the agent desktop (milestone S1)

**Not applied. Requires the owner's explicit approval; agents must not install this.**

The files here are ready to use but change nothing on the VPS until the owner
runs the steps below. An agent that finds this text must not run them.

## Why

Today the phone reaches the agent desktop through `adb reverse`, then the Mac's
SSH tunnel, then the VPS. The SSH hop adds a second encryption layer inside
Tailscale, which already encrypts the path. A listener on the VPS Tailscale
address removes that hop, so the phone connects straight to the desktop.
docs/PLAN.md (M6) tracks the latency this is meant to recover.

## What it does

`dexvnc-tailnet-5901.service` runs `socat` as a user unit. It listens on the
VPS's **Tailscale IPv4 address**, port 5901, and forwards each connection to
`127.0.0.1:5901`. That is the agent desktop's Xvnc (`:1`), which stays bound to
loopback. The forwarder adds no authentication and no encryption of its own.

## Security

- **Bind to the Tailscale address only.** Never `0.0.0.0`, `::` or the public
  address. The template is fail-closed: the placeholder does not resolve, so the
  unit does not start until it is filled in.
- **Tailnet ACL.** Allow `tcp:5901` only from the owner's own devices (the phone
  and the Mac). Anything else on the tailnet should be denied.
- **VNC auth stays required.** Xvnc keeps `-SecurityTypes VncAuth`. VncAuth is
  a weak challenge-response scheme with an 8-character password limit. The
  transport confidentiality comes from Tailscale (WireGuard), not from VNC.
- **Shared blacklist.** Through `socat`, Xvnc sees every client as `127.0.0.1`.
  Repeated wrong passwords therefore blacklist that address for all clients,
  as the SSH-tunnel path already does. Test authentication at most once.
- **Agent desktop only.** This unit forwards `5901` only. Forwarding the user's
  desktop (`5902`) needs its own approval and its own unit.
- **Firewall.** Confirm that TCP 5901 is closed to the public internet at the
  cloud security list and on the host firewall. Only the `tailscale0` interface
  should accept it.

## Install (the owner runs these)

Prerequisites: `socat` installed (`command -v socat`), Tailscale up on the VPS.

```sh
# 1. The VPS's Tailscale IPv4 address
tailscale ip -4

# 2. Fill the placeholder in a copy of the unit (use the address from step 1)
mkdir -p ~/.config/systemd/user
sed 's/TAILSCALE_IP_PLACEHOLDER/<TAILSCALE_IP>/' \
  server/dexvnc-tailnet-5901.service > ~/.config/systemd/user/dexvnc-tailnet-5901.service

# 3. Start it, and keep user services running without a login session
systemctl --user daemon-reload
systemctl --user enable --now dexvnc-tailnet-5901.service
sudo loginctl enable-linger "$USER"   # only if it must survive reboots without login
```

## Rollback (the owner runs these)

```sh
systemctl --user disable --now dexvnc-tailnet-5901.service
rm ~/.config/systemd/user/dexvnc-tailnet-5901.service
systemctl --user daemon-reload
```

Rollback removes only the forwarder. The Xvnc and the SSH tunnel path are not
affected.

## Verification checklist

1. `systemctl --user status dexvnc-tailnet-5901.service` reports `active (running)`.
2. `ss -ltn | grep 5901` shows **two** listeners: `<TAILSCALE_IP>:5901` (socat)
   and `127.0.0.1:5901` (Xvnc). Nothing on `0.0.0.0:5901`, `[::]:5901` or a
   public address.
3. From a tailnet device other than the owner's, `5901` is refused by the ACL.
4. From a tailnet device the ACL allows, `nc -vz <TAILSCALE_IP> 5901` succeeds,
   and the server greets with `RFB 003.008`.
5. From outside the tailnet (for example a phone on mobile data with Tailscale
   off), the public address on port 5901 does not answer.
6. `journalctl --user -u dexvnc-tailnet-5901.service -n 50 --no-pager` shows no
   bind or restart errors.
7. The phone connects to `<TAILSCALE_IP>:5901` with the agent password, and the
   viewer connects on the first try. A failed password is not retried
   (CLAUDE.md, hard rule 3).

## Phone side after S1

Set the connection's host to `<TAILSCALE_IP>` and the port to `5901`. The
`adb reverse` route still works for development:
`scripts/tunnel.sh agent` followed by `scripts/deploy.sh --connect agent`.
