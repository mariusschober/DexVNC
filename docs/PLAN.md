# DexVNC: the implementation plan

**Goal.** The best VNC viewer on Android for real desktop work in Samsung DeX:
a Galaxy S23 Ultra, a USB keyboard + mouse, an external monitor, and the
user's TigerVNC desktop on a Linux VPS. It must feel like the macOS TigerVNC
Viewer on the same server: smooth scrolling and window drags, a cursor that
never lags, correct typing in any layout, and every shortcut reaching the
remote desktop.

Read first: [ENVIRONMENT.md](ENVIRONMENT.md) (measured facts),
[RESEARCH.md](RESEARCH.md) (evidence), [ARCHITECTURE.md](ARCHITECTURE.md)
(design contract), and `CLAUDE.md` (rules for agents).

## 0. Decisions

| # | Decision | Why (evidence in RESEARCH.md) |
|---|---|---|
| D1 | Protocol engine = **TigerVNC 1.16.2 `common/`** (client files), built with our own CMake | Same engine as the Mac viewer that works perfectly. Gives ContinuousUpdates + Fence + pipelining + threaded decode + CursorWithAlpha + ExtendedClipboard. libvncclient has none of CU/Fence/CursorWithAlpha. |
| D2 | **New purpose-built app**, not an AVNC fork | AVNC's render, input and threading paths are all wrong for desktop use; forking means rewriting them anyway. |
| D3 | License **GPL-3.0-or-later** | TigerVNC is GPL-2+, AVNC/vento GPL-3; compatible. |
| D4 | Present via **SurfaceView + `ANativeWindow` dirty-rect blit**, remote resized to exact surface pixels (1:1) | Least code, no GL thread, SurfaceView is its own HWC layer. GL/AHardwareBuffer path is the upgrade if M5 measurements demand it. |
| D5 | Cursor = **system pointer with the remote shape** (`PointerIcon`) | Cursor motion never waits for the network or the app. |
| D6 | **Keysym-first keyboard** from Android's layout, dead keys composed locally, qnum sent alongside | Xvnc 1.13.1 ignores scancodes (`RawKeyboard=false`); server layout is `de`, keyboard is Spanish. |
| D7 | Shortcut capture: **`setKeyboardCaptureEnabled` (36.1+) → `SemWindowManager` fallback**, verified on device | Public Android API, used by Moonlight; Samsung API is unreliable since One UI 7. |
| D8 | **targetSdk 36**, minSdk 34, compileSdk 36; 36.1/37 APIs via reflection | targetSdk 37 would add the `ACCESS_LOCAL_NETWORK` runtime permission for little gain. |
| D9 | Transport: **direct TCP** (Tailscale); dev via `adb reverse`; in-app SSH is optional later | Removes double encryption and Java SSH from the hot path. |
| D10 | **Views + Material 3**, no Compose | Lean startup and build; the viewer is a single SurfaceView anyway. |
| D11 | Session in a **foreground service** (`connectedDevice`); updates paused when invisible | DeX window switching or minimising must never drop the session. |

## 1. Targets (acceptance for 1.0)

Measured on the S23 Ultra in DeX at 1920×1080@60 against the VPS:

| Metric | Target | How |
|---|---|---|
| Protocol | Server log shows ContinuousUpdates + Fence in use; Tight/JPEG | `journalctl --user -u work-desktop` after a session |
| Update throughput (window drag / scroll workload) | ≥ 90 % of the Mac viewer's updates/s **through the same path** (phone via `adb reverse` → Mac tunnel), ≥ 30 ups over the phone's own Tailscale path | `scripts/bench.sh`, server EncodeManager stats |
| Client processing | decode p95 ≤ 8 ms for full-screen updates, present p95 ≤ 3 ms, input→socket p99 ≤ 2 ms | stats overlay / `DexVNC/Stats` |
| Cursor | system pointer, remote shapes (I-beam, resize, hand) switch correctly | manual |
| Keyboard | full Spanish layout test string types identically to the Mac viewer; AltGr, dead keys (á é í ó ú ü ñ ç), Ctrl/Alt/Super combos, F1–F12, Esc in vim | `tools/keyboard-test.md` checklist |
| Shortcuts | Alt+Tab, Super, Alt+F4, Ctrl+W, Ctrl+Alt+T reach the remote when capture is on; documented leaks | on device |
| Stability | 60 min session with DeX window switching, minimise/restore, monitor replug, no freeze/stuck key; auto-reconnect after network loss | soak test |
| Sharpness | remote desktop exactly equals surface size → 1:1, no blur | screenshot comparison |

## 2. Milestones and tasks

Model tags: **[H]** = Haiku (max effort) sub-agent, **[O]** = Opus coordinator.
A task is done when its acceptance passes, it is merged to `main`, and CI is green.

### M0 Bootstrap (repo, build, deploy loop)
- **M0.1 [O]** Gradle wrapper (9.5), AGP 9.2.x, built-in Kotlin, app module,
  namespace `io.github.mariusschober.dexvnc`, `minSdk 34`, `targetSdk 36`,
  `abiFilters arm64-v8a`, NDK 27.0.12077973, CMake 3.22.1. *Accept:*
  `./gradlew :app:assembleDebug` succeeds.
- **M0.2 [H]** `scripts/deploy.sh` (build → `adb install -r` → launch on the DeX
  display found via `dumpsys display`), `scripts/logcat.sh`, `scripts/tunnel.sh`
  (opens Mac SSH tunnel + `adb reverse`). All source `dev.env`.
- **M0.3 [H]** CI `.github/workflows/android.yml`: JDK 17, submodules,
  NDK 27.0.12077973, `assembleDebug` + `testDebugUnitTest`, upload APK artifact.

### M1 Native core
- **M1.1 [O]** Submodules: `third_party/tigervnc` @ v1.16.2,
  `third_party/libjpeg-turbo` @ 3.1.x, `third_party/pixman` (region code only).
- **M1.2 [O]** `app/src/main/cpp/CMakeLists.txt`: build the 57 TigerVNC client
  files + libjpeg-turbo (NEON) + pixman region + NDK zlib into static libs;
  hand-written `tigervnc_config.h`; patches as compile-time shims (no edits in
  the submodule): `select`→`poll` shim, `<sys/time.h>` include. `-O3` in
  release, `-O2` in debug for native.
- **M1.3 [O]** `Framebuffer`, `CConn` (initDone, resize, cursor, clipboard,
  bell, LED, AutoSelect port), `Session` (protocol thread, command queue,
  eventfd, pointer coalescing, keepalive), `Presenter`, `Jni.cpp`, `Stats`.
- **M1.4 [O]** Host build: the same core compiled for macOS as
  `dexvnc-probe` (headless: connect, auth, run N s, print ups/kbps/decode
  times). Lets protocol work be tested without the phone.

### M2 First pixels (view-only)
- **M2.1 [O]** `NativeSession.kt` + `ViewerActivity` + `DesktopView`
  (SurfaceView) + launch intent with host/port/password.
- *Accept:* via `scripts/tunnel.sh` + `deploy.sh`, the agent desktop is
  visible on the DeX monitor, live; server log shows CU/Fence; stats in logcat.

### M3 Input
- **M3.1 [H]** `input/Keysyms.kt`, `input/QnumTable.kt` (invert TigerVNC
  `unix/xserver/hw/vnc/qnum_to_xorgevdev.c`, subtract 8),
  `input/UnicodeKeysym.kt` (port of `vncviewer/keysym2ucs.c` ucs→keysym), with
  unit tests.
- **M3.2 [H]** `input/KeyTranslator.kt` per ARCHITECTURE §5 (AltGr, dead
  keys, lock keys, release-all), unit tests with a fake `KeyCharacterMap`
  abstraction. **[O] reviews before merge.**
- **M3.3 [H]** `input/PointerTranslator.kt` (mask, coordinates, wheel
  accumulator, back/forward→keysyms) + `input/CursorIcons.kt` (RGBA→Bitmap→
  `PointerIcon`), unit tests.
- **M3.4 [O]** Wire into `DesktopView`/`ViewerActivity`: unbuffered dispatch,
  BACK swallowing, `ShortcutCapture`, focus-loss release, F8 menu hook.
- *Accept:* keyboard + mouse checklist in §1 passes on device.

### M4 Desktop integration
- **M4.1 [O]** Remote resize (debounced, exact px), fullscreen via
  `requestFullscreenMode`, system bars, caption insets.
- **M4.2 [O]** `SessionService` (FGS `connectedDevice`), pause/resume
  updates, auto-reconnect with backoff (never after auth failure).
- **M4.3 [H]** Launcher: connection list + editor (name, host, port,
  password, view-only, quality, remote resize, capture keyboard), settings,
  password encrypted with an Android Keystore AES-GCM key, recent connection
  first, "connect on launch" option.
- **M4.4 [H]** `viewer/StatsOverlay.kt`, `viewer/ViewerMenu.kt` (F8 menu
  dialog driven by an interface), clipboard bridge.
- **M4.5 [H]** `net/WifiLowLatency.kt`, `DexVncApp` crash/log setup.

### M5 Performance
- **M5.1 [O]** Benchmark harness `scripts/bench.sh`: on the VPS agent desktop
  run a deterministic workload (`xdotool` window drag circle + terminal
  scroll), collect client stats + server EncodeManager stats; same workload
  through the Mac viewer for comparison.
- **M5.2 [O]** Latency test (F8) + fence RTT probe.
- **M5.3 [O]** Tune: thread priorities/affinity, pointer interval, quality
  thresholds, presenter pacing; if present p95 > 3 ms or tearing is visible →
  implement GL/AHardwareBuffer presenter behind the same interface.

### M6 Network path (the phone's +45–60 ms)
- **M6.1 [O]** Measure RTT inside the foreground app (fence probe) with and
  without the low-latency Wi-Fi lock; compare to `adb shell ping`.
- **S1 [user approval required]** Tailnet listener on the VPS so the phone
  can connect directly: user-level `systemd` socket + `socat` (or
  `tailscale serve --tcp`) bound to the VPS Tailscale IP, forwarding to
  `127.0.0.1:5902`/`5901`. Files ready in `server/`. **Never applied without
  the user's explicit OK.**
- **M6.2 [O]** If the in-app RTT still exceeds the Mac's by > 20 ms: evaluate
  (a) Tailscale battery "Unrestricted" + Samsung sleeping-apps exclusion,
  (b) USB-C Ethernet through the dock, (c) an in-app tsnet node (embedded
  Tailscale) so packets don't cross the VPN service process.

### M7 Hardening and release
- **M7.1 [O]** Soak test (60 min), StrictMode/ANR check, memory profile.
- **M7.2 [H]** Release build (R8), signing config from git-ignored
  `keystore.properties`, version from git tag, README usage docs.

### M8 Design (anyone can use it)
- **M8.1 [O]** Design system: palette with checked contrast, logo and adaptive
  icon, line icon set, type scale, components (`docs/design/`).
- **M8.2 [O]** Home, editor and settings rewritten for people who have never
  heard of VNC or SSH: plain names first, keycaps for every shortcut.
- **M8.3 [O]** Viewer status screen: connecting steps, one screen per problem
  (what happened, why, the one fix), reconnect countdown, SSH trust and key
  setup inside the viewer, themed dialogs. Problem classification is unit
  tested against the real message texts.

## 3. Test protocol (every milestone)

1. `./gradlew :app:assembleDebug testDebugUnitTest` green.
2. `scripts/tunnel.sh agent` (Mac SSH tunnel to the **agent** desktop +
   `adb reverse tcp:5901 tcp:5910`), then `scripts/deploy.sh`.
3. Watch `scripts/logcat.sh`; check the server log:
   `ssh -o ClearAllForwardings=yes vps-agent 'journalctl --user -u work-desktop.service -n 80 --no-pager -o cat'`.
4. Human-in-the-loop checks only for what needs hands (typing tests, DeX
   gestures); everything else is scripted.

## 4. Risks

| Risk | Mitigation |
|---|---|
| TigerVNC common doesn't compile cleanly on bionic | Termux/vento prove it does; shims for `select`, `sys/time.h`; host build for fast iteration |
| One UI 9 swallows Alt+Tab even with capture | Try both APIs; document leaks; F8-menu "send Alt+Tab"; chord remap option |
| `ANativeWindow` CPU buffers composed by GPU on DP output | Measure present p95; GL presenter fallback |
| Phone Tailscale latency | M6 track; doesn't block correctness |
| VNC auth blacklist (shared 127.0.0.1 via tunnels) | Never auto-retry auth; agents stop after 1 failure |
| Disturbing the user's own desktop | Automated tests only on the agent desktop `:1` |
