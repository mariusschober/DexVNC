# scripts/: developer loop

All scripts read the machine-specific values from the git-ignored `dev.env`
(copy `dev.env.example`). In a git worktree, a missing `dev.env` falls back to
the main checkout. Every script is bash 3.2 compatible and can be started from
any directory: the repo is found from the script's own location.

Only the **agent desktop** (VPS display `:1`, port 5901) is supported. There is
no option for the user's own desktop.

## lib.sh

Sourced helper, never run directly. It loads `dev.env`, then provides `adbx`
(adb bound to `ANDROID_SERIAL`), `need_device`, `log`/`warn`/`die`, the app and
activity constants, and `dex_display_id`. That function finds the DeX display
id from `adb shell dumpsys display`: the display carrying
`FLAG_EXTERNAL_DEX_HOSTING`, else an external display, else the highest
non-zero id from `cmd display get-displays`. Nothing is printed when there is
no external display, which means the default display. The parsers read stdin,
so `scripts/test/display_parse_test.sh` can check them with saved text.

`dev.env` holds the phone's USB serial. In DeX the phone's only USB-C port
usually feeds the monitor, keyboard and mouse, so adb has to run over
**Wireless debugging** (Developer options; pair once with `adb pair host:port`).
On load, lib.sh swaps in the wireless entry of the same phone: the mDNS name
`adb-<serial>-…._adb-tls-connect._tcp`, else any ready device whose
`ro.serialno` is that serial (after a manual `adb connect`, for example over
Tailscale). `adb reverse` works over the wireless link too.
`scripts/test/adb_serial_test.sh` checks the parser. CI runs every
`scripts/test/*_test.sh`.

## deploy.sh

Builds, installs and launches the app. The launcher opens on the DeX display
when one is present.

```sh
scripts/deploy.sh                    # debug build, install, start the launcher
scripts/deploy.sh --no-build         # reinstall the APK that is already built
scripts/deploy.sh --release          # release build (not combinable with --connect)
scripts/deploy.sh --connect agent    # open the viewer on the agent desktop
scripts/deploy.sh --no-launch        # install only
```

`--connect agent` needs a debug build and `scripts/tunnel.sh agent` already
running. It sets `adb reverse tcp:5901 tcp:<LOCAL_PORT_AGENT_DESKTOP>`, then
starts the viewer with the host `127.0.0.1`, port `5901` and the password as
obfuscated hex. The password is read from the 8-byte vncpasswd file, never
printed, and never traced. Installation first tries `install -r -d
--no-incremental`, then `install -r`.

## tunnel.sh

Opens and closes the Mac-side SSH tunnel to the agent desktop, and manages the
phone's `adb reverse`.

```sh
scripts/tunnel.sh agent     # start the SSH tunnel if needed, then adb reverse
scripts/tunnel.sh status    # SSH master, local port, adb reverse (exit 1 if not up)
scripts/tunnel.sh stop      # close the tunnel and remove the adb reverse
```

The tunnel is an OpenSSH ControlMaster at `~/.ssh/dexvnc-agent.sock`. If another
`ssh` session already holds the local port (for example one with a
`LocalForward` for the same alias), `agent` stops with a message instead of
failing silently. Close that session first.

## logcat.sh

Live device logs. Ctrl-C stops.

```sh
scripts/logcat.sh            # DexVNC* logs, crashes; follows the app's pid across relaunches
scripts/logcat.sh --clear    # clear the device log buffer first
scripts/logcat.sh --stats    # only DexVNC/Stats, pretty-printed with jq when installed
```

While the app runs, the stream is limited to its pid. A relaunch changes the
pid, and the script restarts the stream by itself. When the app is not
running, the stream shows DexVNC and crash lines from all processes.

## bench.sh

Measures the viewer's stats for a fixed time.

```sh
scripts/bench.sh          # 30 seconds
scripts/bench.sh 120      # 2 minutes
```

It clears the device log buffer, waits, and dumps the `DexVNC/Stats` lines of
that window to `out/bench-<timestamp>.jsonl` (`out/` is git-ignored). It then
prints the count, p50, p95, min and max of `fps`, `decodeMs`, `presentMs` and
`rttMs`. Percentiles are nearest-rank over the 1 Hz samples. Start the viewer
first. Long captures can lose samples if the device buffer overflows.

## test/display_parse_test.sh

Checks the DeX display parsers against anonymised `dumpsys` and `get-displays`
samples. It needs no phone:

```sh
scripts/test/display_parse_test.sh
```
