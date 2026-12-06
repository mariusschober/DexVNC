# DexVNC: rules for coding agents

DexVNC is a low-latency VNC viewer for Samsung DeX (Galaxy S23 Ultra, Android 17 /
One UI 9) with a physical keyboard and mouse. Kotlin app + C++ core built on
TigerVNC 1.16.2's `common/` library. Read `docs/PLAN.md`,
`docs/ARCHITECTURE.md` (the contract), `docs/RESEARCH.md`, and
`docs/ENVIRONMENT.md` before changing anything.

## Build, deploy, test
- Build: `./gradlew :app:assembleDebug` (JDK 17, NDK 27.0.12077973, SDK CMake 3.22.1).
- Unit tests: `./gradlew :app:testDebugUnitTest`.
- Machine-specific values live in the git-ignored `dev.env` (template: `dev.env.example`).
- Device loop: `scripts/tunnel.sh agent` then `scripts/deploy.sh`; logs: `scripts/logcat.sh`.
- Always pass `-s "$ANDROID_SERIAL"` to adb (scripts do this).

## Hard rules
1. **Repo is public.** Never commit IPs, serials, passwords, keys or `dev.env`.
2. **VPS is read-only** for agents. Test against the **agent desktop** (`:1`, port 5901,
   ssh alias `vps-work`) only. Never touch the user's desktop `:2`/5902, never restart
   VNC services, never change server config without the user's explicit approval.
3. **VNC auth:** after one failed authentication, stop and report. Repeated failures
   blacklist 127.0.0.1 for every tunnel client, including the user's Mac.
   Xvnc black-marks **every connection that does not authenticate**, not only wrong
   passwords: `nc -z`, banner reads and handshake probes through the tunnel all count,
   and only a successful login clears the marks (5 marks block 127.0.0.1). Never probe
   the VNC port; check the local listener with `lsof` (`port_listening` in scripts/lib.sh).
4. **Phone:** don't uninstall other apps or change device settings. Ask the user for
   anything physical (plugging the keyboard, starting DeX).
5. Follow the threading rules in ARCHITECTURE.md §1. Only the protocol thread touches
   `CConnection`/the socket.
6. Keysyms decide characters (Xvnc ignores scancodes). Don't "fix" layouts with scancodes.
7. Never edit files inside `third_party/` submodules. Use shims in `app/src/main/cpp`.

## Workflow
- Branch `m<milestone>/<task>-<slug>`; small commits; PR to `main`; CI green; squash-merge.
  The owner authorised autonomous merging.
- Stay inside the files of your task (see ARCHITECTURE.md §2 ownership). Shared contracts
  (`NativeSession.kt`, JNI signatures) change only through the coordinator.
- Kotlin: idiomatic, no reflection except the documented platform shims; no new
  dependencies without a reason in the PR description. C++: C++17, no exceptions across JNI.
- Model routing: Haiku (max effort) for well-specified tasks marked [H] in PLAN.md;
  Opus for [O] tasks, native/threading/rendering, and any bug Haiku fails to fix twice.
