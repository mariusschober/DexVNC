# Environment: measured facts (2026-12-06)

Everything here was measured on the real machines on 2026-12-06. Treat it as the
baseline every later measurement is compared against. Machine-specific secrets
(IP addresses, device serial, passwords) are **not** in this public repo; they
live in the git-ignored `dev.env` (see `dev.env.example`).

## 1. Server (VPS)

| Item | Value |
|---|---|
| Host | Oracle Cloud Ampere A1, Ubuntu 24.04 **aarch64**, 4 cores, 23 GB RAM |
| VNC server | **TigerVNC 1.13.1** (`Xtigervnc`, Ubuntu package `tigervnc-standalone-server 1.13.1+dfsg-2build2`) |
| User desktop | display `:2`, port **5902**, systemd *user* unit `vnc-desktop.service` (script `~/.local/bin/vps-desktop-session`) |
| Agent desktop | display `:1`, port **5901**, unit `work-desktop.service` (user `agent`). **Use this one for automated testing.** |
| Xvnc flags (user desktop) | `-localhost -rfbport 5902 -SecurityTypes VncAuth -geometry 2560x1600 -depth 24 -dpi 96 -AlwaysShared -DisconnectClients=0 -AcceptSetDesktopSize=1` |
| Listening | `127.0.0.1` and `[::1]` only (no tailnet/public listener) |
| Desktop | XFCE 4 + `xfwm4`, **compositing off** (good: less damage) |
| Server keyboard layout | XKB `rules=evdev model=pc105 layout=de` (**German**) |
| Also installed | KasmVNC 1.5.2 (alternative mode of the same session script), noVNC 1.3.0, xrdp 0.9.24 + xorgxrdp |
| Logs | journald: `journalctl --user -u vnc-desktop.service` (EncodeManager stats are printed at each disconnect) |

What the Mac viewer negotiates (from the server's EncodeManager stats): **Tight** for
solid/indexed/bitmap rects and **Tight JPEG** for full-colour rects, 32 bpp
little-endian rgb888, protocol 3.8, VncAuth. Typical session: 2395 updates,
4.9 k rects, 33 Mpixels → 2.9 MiB on the wire (1:43).

Server log quirk worth knowing: `Input: Added unknown keysym 0xb8 to keycode 202`.
Xvnc is mapping **keysyms** onto its own (German) layout and adds missing ones on
the fly. This is why a Spanish keyboard works perfectly from the Mac.

## 2. Mac (development host)

| Item | Value |
|---|---|
| Hardware | Apple M1 Pro, 16 GB RAM, ~57 GB free disk (87 % used: keep build caches tidy) |
| Viewer used today | **TigerVNC Viewer 1.16.2**, default settings (AutoSelect on), started by `~/bin/vnc-desktop` through an SSH tunnel (ControlMaster) to `localhost:5902` |
| SSH aliases | `vps-agent` (agent, no sudo), `agents-vps` (admin, sudo: do not use for app work), `vps-marius` (user desktop, LocalForward 5911→5902), `vps-work` (agent desktop, LocalForward 5910→5901). All reach the VPS only over Tailscale. |
| Android SDK | `~/Library/Android/sdk`: platforms 34/35/36, build-tools 34/35/36, **NDK 27.0.12077973**, SDK CMake **3.22.1**, platform-tools (adb 37.0.0) |
| JDK | Temurin 17.0.19 on `PATH` (an Oracle JDK 18 also exists; Gradle must use 17+) |
| Missing | Homebrew `cmake`/`ninja` (use the SDK's CMake), Docker, `platforms;android-37` (install with `sdkmanager` when compileSdk 37 is needed) |

## 3. Phone

| Item | Value |
|---|---|
| Model | Galaxy S23 Ultra **SM-S918B** (Snapdragon 8 Gen 2, `arm64-v8a`, Adreno) |
| OS | **Android 17 (SDK 37), One UI 9** (`ro.build.version.oneui=90000`, build `CP2A.260605.016`, security patch 2026-10-05) |
| DeX | Active on external **Dell S2419H, 1920×1080 @ 60 Hz**, display flag `FLAG_EXTERNAL_DEX_HOSTING` (display id was 11; ids change on replug, always look it up) |
| DeX window system | **AOSP desktop windowing**: apps live in a freeform root task named `Desk`, with WM-Shell captions (`Caption of Task`, `ReusableWindowDecorViewHost`), `DexTaskbarWindow`. Settings keys `desktop_windowing_*` exist. *This is not "classic DeX".* |
| DeX density | 160 dpi (`screen_zoom_on_external_desktop_display=160`), font scale 0.9 |
| Input hardware | 2.4 GHz wireless **keyboard + mouse combo** on one USB dongle (VID `0x32C2` / PID `0x0066`). Physical layout: **Spanish ISO**. Currently not plugged into the phone (it was seen before). |
| Android keyboard layout | The phone currently applies the **German** key character map overlay to physical keyboards. **Must be set to Spanish** for this device (Settings → General management → Physical keyboard), otherwise every app types wrong characters. |
| Installed VNC apps | AVNC (`com.gaurav.avnc`), bVNC Free, MultiVNC, RealVNC Viewer |
| Tailscale | Android app 1.106.3, foreground service, standby bucket `active`, **not** exempt from battery optimisation |
| Wi-Fi | 802.11ac, 5.5 GHz, RSSI −69 dBm, link 117 Mbps TX / 260 Mbps RX; chip supports `WIFI_FEATURE_LOW_LATENCY` |

## 4. Network: the most important numbers

| Path | RTT |
|---|---|
| Mac → VPS over Tailscale (direct UDP, no DERP) | **53 ms**, steady |
| Mac → 1.1.1.1 (no Tailscale) | 33 ms avg |
| Phone → 1.1.1.1 (no Tailscale) | 39 ms avg (31–80) |
| Phone → LAN gateway (Wi-Fi only) | 12 ms avg (5–32) |
| **Phone → VPS over Tailscale** (direct, confirmed from the VPS side) | run 1: 114 / **209** / 597 ms (min/avg/max), run 2: 73 / **117** / 165 ms |
| Mac → phone over Tailscale, same LAN | **59 ms** (LAN alone is ~12 ms) |
| TCP connect + SSH banner, VPS port 22 | Mac 153–194 ms, **phone 227–343 ms** |

**Conclusion.** The phone's Wi-Fi and internet path are fine (+6 ms over the Mac).
The **Tailscale Android data path adds ≈ 45–60 ms per round trip** and a lot of
jitter. No VNC client can hide that, so it gets its own work track (PLAN.md,
milestone M6 "Network path") with measurements made *inside the foreground app*,
because `adb shell` pings run outside it.

Also note: at 53 ms RTT, a stop-and-wait VNC client (one `FramebufferUpdateRequest`
per frame) is capped at roughly 1000 / (53 + decode) ≈ **15–18 fps**. At the phone's
117 ms it is **~8 fps**. This alone explains most of the "laggy" feel of
libvncclient-based apps.

## 5. How to re-measure

```bash
# Mac -> VPS
tailscale ping -c 5 "$VPS_TS_IP"
# Phone -> VPS (outside any app; pessimistic)
adb shell ping -c 25 -i 0.2 "$VPS_TS_IP" | tail -1
# Phone -> internet (no Tailscale)
adb shell ping -c 25 -i 0.2 1.1.1.1 | tail -1
# Which path does the VPS see for the phone? (direct vs relay)
ssh -o ClearAllForwardings=yes vps-agent 'tailscale status' | grep -i s23
```

Inside the app, the stats overlay reports the RFB fence RTT; that number is
authoritative (see ARCHITECTURE.md §9).

## 6. Device loop: first run of DexVNC (2026-12-06)

Measured with the debug build on the S23 Ultra in DeX (1920×1080 monitor, display 11),
connected to the agent desktop through `adb reverse` → Mac → SSH → VPS.

| What | Result |
|---|---|
| adb USB round trip (phone `nc` echo via `adb forward`) | p50 **2.9 ms**, p95 3.8 ms |
| Kernel RTT of the SSH connection (`nettop`, Mac) | **62 ms** (Tailscale direct) |
| App fence RTT, tunnel opened with `ssh -N` | **104–131 ms** |
| App fence RTT, tunnel holding a session (`sleep`) | **63–65 ms**, the network floor |
| Decode per update (Tight, AutoSelect) | p50 0.18 ms, p95 0.73 ms |
| Present (window lock → post) | p50 ~0.5 ms |
| AutoSelect throughput estimate | 14–20 Mbit/s → quality 6 |

Lessons that cost time and must not be relearned:

- **`ssh -N` adds about one RTT.** With no session, sshd never calls
  `ssh_packet_set_interactive()`, so its socket keeps Nagle on. Small
  server→client packets wait for the ACK of the previous segment while updates
  stream. One short session is enough: the option stays for the connection.
  `scripts/tunnel.sh` runs `true` over the master once, and the app's tunnel runs
  `exec true` before its forward. (A long-running `sleep` session also works, but
  it outlives the tunnel on the server: three were found orphaned under `agent`.)
  The Mac viewer is fine when its SSH connection also runs a shell (pty session).
- **Xvnc black-marks every connection that does not authenticate.** It doesn't
  matter whether the password was wrong: banner reads, `nc -z` and handshake probes
  through the tunnel all add a mark. Only a successful login clears them, and five
  marks block 127.0.0.1 for every tunnel client. Once the block expires, one
  attempt is allowed, and the timeout doubles each time (10 s, 20 s, 40 s…).
  Check the tunnel with `lsof`, never by connecting.
- **The DeX display is `FLAG_SECURE`.** `screencap` (even `-a`) cannot capture
  it from the shell. Use `dumpsys window` / `dumpsys activity` for state and the
  app's stats for rendering.
- **A locked phone stops every DeX activity.** `isKeyguardShowing=true` →
  `STOPPED`, surface destroyed. The session stays connected through the
  foreground service; presenting again after unlock still has to be verified.
- **DeX takes the phone's only USB-C port.** Once the monitor, keyboard and
  mouse are plugged in, the Mac has no USB link to the phone, so adb and
  `adb reverse` go over Wireless debugging. The scripts pick the wireless entry
  automatically (scripts/README.md). Using the phone without the Mac needs a
  route of its own (S1 tailnet listener or the in-app SSH tunnel, PLAN M6).
- **One UI 9 DeX is Android desktop windowing** (`ShellDesktopMode`,
  `DesktopTasksController`). `Activity.requestFullscreenMode` is refused there
  ("Not allow change to fullscreen windowing on desktop windowing") and its
  callback never fires. The manifest `<layout>` default size is ignored too: DeX
  remembers its own window sizes. The viewer therefore opens through
  `ConnectActivity` with launch bounds that fill the display, in a task of its
  own, and hides the system bars on connect. **Measured later the same day:**
  DeX ignored those launch bounds as well (task freeform 1038×702 at 411,40,
  `mLastNonFullscreenBounds` equal), so the remembered layout wins over
  everything the app can ask for. Every window header has a full-screen button,
  and DeX remembers that choice: after the owner clicked it once, the viewer
  reopened full screen from the list and from a pinned home-screen shortcut.
- **Wireless debugging drops while the phone is in use.** It went away three
  times in one afternoon, once right after a Tailscale connection was made on
  the phone. Re-enabling it needs no new pairing. Don't count on adb during a
  real session; the VPS side (`journalctl -u ssh`, `ss`) can confirm a tunnel.
- **The in-app SSH tunnel can be tested without touching the VPS.** Run a
  throwaway `sshd` as your own user on the Mac (`/usr/sbin/sshd -D -e -f CONFIG`
  with `ListenAddress 127.0.0.1`, `Port 2222`, `UsePAM no`, `StrictModes no`, and
  its own `HostKey` and `AuthorizedKeysFile` in a scratch directory), run
  `adb reverse tcp:2222 tcp:2222`, and point the viewer's debug extras
  (`ssh_host`, `ssh_port`, `ssh_user`, `ssh_hostkey`) at it, with `host`/`port`
  set to the agent tunnel's local port. Debug builds log the phone's public key
  line on each attempt (`DexVNC/Ssh`). A missing key fails at SSH login, before
  any VNC connection, so it costs no Xvnc black mark. Measured: login 121 ms,
  no-delay session 103 ms (it then waited for `true` to exit; no longer done),
  forward 20 ms.
- **Restrict the phone's key on the server.** One line per desktop:
  `restrict,port-forwarding,permitopen="127.0.0.1:590N",command="true" ecdsa-sha2-nistp256 AAAA… dexvnc@SM-S918B`.
  It allows the one VNC forward and the `true` session, nothing else (no
  shell, no other ports), which matters on accounts that can `sudo`.
- **`ssh -f` with a command keeps the caller's pipe open.** The forked master
  inherits stdout/stderr, so `tunnel.sh agent | …` hung. ssh now logs to
  `~/.ssh/dexvnc-agent.log`.
- **The phone may be shared with other tools.** Never `logcat -c` (read with
  `-T <device time>`), never `adb reverse --remove-all`, and check
  `mCurrentFocus` before injecting input.

## 7. Design review without the phone or the VPS (2026-12-06)

- **An emulator shows every screen without touching a real server.** A landscape
  tablet AVD (1920×1080, 160 dpi) is close to a DeX window. Inside it the Mac's
  loopback is `10.0.2.2`, so test servers can stay bound to `127.0.0.1`.
- **A fake RFB server covers the problem screens.** About 150 lines of Python on
  `127.0.0.1` speak RFB 3.8 with VncAuth and accept any response; a mode file
  switches it between a static desktop, a wrong password, "Too many security
  failures", hanging up after the version, and answering with HTTP. That gives
  the connected, password, blocked, hung-up and not-VNC screens with no Xvnc and
  no black marks. A non-routable address (`10.255.255.1`) gives "isn't
  answering", a closed loopback port gives "Screen sharing isn't on".
- **The SSH screens use the throwaway `sshd` from §6** with
  `PermitOpen 127.0.0.1:<fake port>`: an unknown host key shows the trust
  screen, a wrong pinned key shows "identity has changed", the emulator's key
  missing from `authorized_keys` shows the key setup, a port outside
  `PermitOpen` shows "can't reach screen sharing".
- **Seed computers through `run-as`.** The emulator keyboard mangles injected
  text, so write `shared_prefs/connections.xml` with
  `adb shell run-as io.github.mariusschober.dexvnc` instead of typing.
- **Hardware-key events need the keyboard source:** `input keyboard keyevent 138`
  opens the F8 menu, `input keyevent 138` does nothing.
