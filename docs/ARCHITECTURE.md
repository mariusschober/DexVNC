# DexVNC architecture

A purpose-built VNC viewer for Samsung DeX with a physical keyboard and mouse.
It has the protocol engine of the TigerVNC viewer that works perfectly on the
Mac, a zero-copy-minded native presentation path, and an input pipeline with
no touch heritage.

```
 USB keyboard/mouse
        │ (InputFlinger, unbuffered)
        ▼
┌──────────────────────── Kotlin (UI thread) ───────────────────────────┐
│ ViewerActivity ── DesktopView (SurfaceView, focusable, no IME)        │
│   KeyTranslator (KeyEvent→keysym+qnum)   PointerTranslator (→mask,x,y) │
│   ShortcutCapture (CAPTURE_KEYBOARD / SemWindowManager)                │
│   FullscreenController, ClipboardBridge, StatsOverlay, F8 menu         │
│                         │ JNI: NativeSession.sendKey/sendPointer…      │
└─────────────────────────┼──────────────────────────────────────────────┘
                          ▼ lock-free command queue + eventfd wake
┌──────────────────────── C++ (libdexvnc.so) ──────────────────────────┐
│ Protocol thread: poll(socket, eventfd)                                 │
│   ├─ drain commands → CConn::send* (TigerVNC CMsgWriter) → flush       │
│   └─ socket readable → CConn::processMsg() loop (cork/uncork)          │
│        TigerVNC rfb::CConnection (ContinuousUpdates, Fence, pipelining)│
│        DecodeManager workers ×4 ──► Framebuffer (RGBX, damage region)  │
│ Presenter thread: wait damage → ANativeWindow_lock → memcpy rect →     │
│        unlockAndPost  (SurfaceFlinger → HWC → DeX display)             │
│ Callbacks to Kotlin (cursor, size, clipboard, bell, state, stats)      │
└──────────────────────────────────────────────────────────────────────┘
                          │ TCP_NODELAY, direct over Tailscale (or adb reverse in dev)
                          ▼
                    Xvnc 1.13.1 (TigerVNC) on the VPS
```

## 1. Hard rules (do not violate)

1. **Only the protocol thread touches the `CConnection` and the socket.** All
   other threads talk to it through the command queue (`Session::post`).
2. **Never hold the framebuffer mutex while waiting** (socket I/O,
   `ANativeWindow_lock`, condition variables). Only `memcpy` happens under it.
3. **Keysyms decide characters**, from the Android-side layout of the physical
   keyboard. Scancodes (qnum) are sent alongside but ignored by our server.
4. **Every key press gets a matching release with the same keysym** (TigerVNC's
   `sendKeyPress/sendKeyRelease(systemKeyCode)` does this bookkeeping). On
   focus loss, release everything that is down.
5. **The UI thread never blocks** on native code. JNI entry points only enqueue.
6. **Mouse events never touch gesture detectors.** There is no touch-gesture code.
7. **No secrets in logs.** Passwords never leave the native auth call.

## 2. Module layout

```
app/
  build.gradle.kts
  src/main/AndroidManifest.xml
  src/main/kotlin/io/github/mariusschober/dexvnc/
    DexVncApp.kt                 Application (logging, crash handler)
    data/                        Connection model + store (H: launcher agent)
    ui/launcher/                 Connection list + editor + settings (H)
    viewer/ViewerActivity.kt     Viewer window, lifecycle, DeX integration (O)
    viewer/DesktopView.kt        SurfaceView: input sink + surface owner (O)
    viewer/FullscreenController.kt, ShortcutCapture.kt (O)
    viewer/StatsOverlay.kt, ViewerMenu.kt (H)
    input/KeyTranslator.kt       KeyEvent → keysym/qnum/system key id (H, reviewed by O)
    input/Keysyms.kt, QnumTable.kt, UnicodeKeysym.kt  tables (H)
    input/PointerTranslator.kt   MotionEvent → mask/x/y/wheel (H)
    input/CursorIcons.kt         RGBA → PointerIcon (H)
    session/NativeSession.kt     JNI facade + callbacks (O)
    session/SessionService.kt    foreground service (connectedDevice) (O)
    net/WifiLowLatency.kt        WifiLock helper (H)
  src/main/cpp/
    CMakeLists.txt               builds tigervnc common + deps + libdexvnc (O)
    tigervnc_config.h            hand-written config for TigerVNC (O)
    dexvnc/Session.{h,cpp}       protocol thread, command queue (O)
    dexvnc/CConn.{h,cpp}         rfb::CConnection subclass, AutoSelect port (O)
    dexvnc/Framebuffer.{h,cpp}   RGBX FullFramePixelBuffer + damage (O)
    dexvnc/Presenter.{h,cpp}     ANativeWindow blitter thread (O)
    dexvnc/Jni.cpp               JNI exports + callbacks (O)
    dexvnc/Stats.h               atomic counters (O)
    host/probe_main.cpp          macOS CLI probe built from the same core (O)
  src/test/kotlin/...            JVM unit tests (H)
third_party/                     git submodules: tigervnc (v1.16.2), libjpeg-turbo, pixman
tools/                           bench + latency helpers
scripts/                         deploy.sh, tunnel.sh, logcat.sh, bench.sh
.github/workflows/android.yml    CI build + unit tests
```

(O) = owned by the coordinator (Opus), (H) = Haiku sub-agent tasks. Agents only
edit files in their own area. Shared contracts (below) change only via the
coordinator.

## 3. JNI contract (`session/NativeSession.kt`)

```kotlin
class NativeSession(private val listener: Listener) {
  interface Listener {                 // all called on the MAIN thread
    fun onState(state: Int, message: String?)      // STATE_* below
    fun onDesktopSize(width: Int, height: Int)
    fun onCursor(rgba: IntArray?, width: Int, height: Int, hotX: Int, hotY: Int) // null = hidden
    fun onClipboardText(text: String)
    fun onBell()
    fun onLedState(capsLock: Boolean, numLock: Boolean, scrollLock: Boolean)
    fun onStats(stats: FloatArray)                 // STAT_* indices, ~1 Hz
  }
  fun connect(host: String, port: Int, password: String?, obfuscatedPassword: ByteArray?,
              options: Options, tunnelFd: Int = -1)  // tunnelFd >= 0: RFB over that socket
                                                   // (SSH tunnel); native owns it in every case
  fun disconnect()
  fun setSurface(surface: Surface?)                // from SurfaceHolder callbacks
  fun sendPointer(x: Int, y: Int, buttonMask: Int) // framebuffer coordinates
  fun sendKey(systemKeyId: Int, qnum: Int, keysym: Int, down: Boolean)
  fun releaseAllKeys()
  fun requestDesktopSize(width: Int, height: Int)
  fun sendClipboardText(text: String)
  fun setUpdatesEnabled(enabled: Boolean)          // pause when invisible
  fun refreshFull()                                 // full non-incremental update
  fun measureLatency()                              // fence RTT probe
  data class Options(val viewOnly: Boolean = false, val autoSelect: Boolean = true,
                     val qualityLevel: Int = 8, val compressLevel: Int = 2,
                     val sharedSession: Boolean = true, val remoteResize: Boolean = true)
}
```

`systemKeyId` is a stable id for the physical key (Android `scanCode` if non-zero,
else `0x10000 + keyCode`). It is TigerVNC's `systemKeyCode`, used to pair releases with
presses.

Pointer `buttonMask` bits (RFB): 0 left, 1 middle, 2 right, 3 wheel up, 4 wheel
down, 5 wheel left, 6 wheel right. Wheel bits are sent as press+release pairs
by `PointerTranslator`. Back/forward are sent as keysyms `XF86Back` (0x1008FF26)
and `XF86Forward` (0x1008FF27), because Xvnc 1.13.1 lacks extended mouse buttons.

## 4. Threads

| Thread | Priority | Owns | Blocks on |
|---|---|---|---|
| UI (main) | default | Views, input translation | never on native |
| `dexvnc-proto` | `THREAD_PRIORITY_URGENT_DISPLAY` (−8) | socket, `CConn`, command queue drain | `poll()` |
| `dexvnc-dec` ×≤4 (TigerVNC DecodeManager) | inherits | decoding into framebuffer | work queue |
| `dexvnc-present` | −8 | ANativeWindow | `ANativeWindow_lock` (vsync backpressure), damage cv |

### Protocol thread loop

```
setup: TcpSocket connect → setsockopt(TCP_NODELAY, SO_KEEPALIVE, TCP_KEEPIDLE=20…)
       CConn::setStreams(...) → initialiseProtocol()
loop:
  poll([sock POLLIN (+POLLOUT if out buffered), wakefd POLLIN], timeout = next timer)
  if wakefd: drain command queue:
       pointer moves: coalesce to latest; send if ≥ PointerEventInterval (17 ms)
                      since last send, else arm timer; any button change flushes.
       keys/clipboard/resize/etc: send immediately
       out->flush()
  if sock readable: cork(true); while (processMsg() && budget < 50 ms); cork(false)
  timers: pending pointer flush, 1 Hz stats, AutoSelect re-evaluation
```

TigerVNC's streams are non-blocking: `processMsg()` returns false when it needs
more bytes. This mirrors vncviewer `CConn::socketEvent`/`processNextMsg`.

### Framebuffer and presenting

* `Framebuffer : rfb::FullFramePixelBuffer`, format
  `PixelFormat(32, 24, false, true, 255, 255, 255, 0, 8, 16)`, i.e. memory
  bytes R,G,B,X = `WINDOW_FORMAT_RGBX_8888`. The server converts; the client
  never does. JPEG decodes straight into it (`JCS_EXT_RGBX`).
* `commitBufferRW(r)` (decoder threads) → `damage.assign_union(r)` under
  `damageMutex`.
* `CConn::framebufferUpdateStart()` locks `fbMutex` *before* calling the base
  (which may start decoders); `framebufferUpdateEnd()` calls the base (flushes
  decoders), then unlocks `fbMutex` and signals the presenter.
* Presenter loop:
  ```
  wait until damage non-empty or surface changed
  ANativeWindow_lock(win, &buf, &bounds = damage.bbox)   // may block on vsync
  lock fbMutex; bounds may have grown → copy *returned* bounds rows; take+clear damage
  unlock fbMutex; ANativeWindow_unlockAndPost(win)
  ```
  Buffer geometry = framebuffer size (`ANativeWindow_setBuffersGeometry`).
  At 1:1 (remote resized to the view's pixel size) SurfaceFlinger does no
  scaling; otherwise the SurfaceView scales the buffer (aspect-fit).

### Remote resize

`DesktopView.onSizeChanged` → debounce 200 ms → `requestDesktopSize(w, h)`
in **physical pixels** of the SurfaceView. Native side: at most one pending
`SetDesktopSize`, ≥ 100 ms apart (port of `DesktopWindow::remoteResize`).

## 5. Input pipeline

### Mouse (absolute mode, default)
* `DesktopView.onGenericMotionEvent`: `ACTION_HOVER_MOVE`, `ACTION_SCROLL`,
  `ACTION_BUTTON_PRESS/RELEASE`; `onTouchEvent`: `DOWN/MOVE/UP` while buttons
  held. Only `isFromSource(SOURCE_MOUSE)` (incl. touchpads in mouse mode).
  Everything is consumed (return true) so no BACK is synthesised from
  right-click.
* `requestUnbufferedDispatch(InputDevice.SOURCE_CLASS_POINTER)` once the view
  is attached. Historical samples are dropped (only the latest position matters).
* Coordinates: `fbX = floor(x * fbW / viewW)`, clamped.
* Wheel: accumulate `AXIS_VSCROLL`/`AXIS_HSCROLL` (fractional on hi-res
  wheels); each whole step → press+release of bit 3/4 (up/down) or 5/6
  (left/right).
* Back/forward buttons (`BUTTON_BACK/FORWARD`) → keysyms XF86Back/XF86Forward.
  The synthetic `KEYCODE_BACK` is swallowed by an `OnBackInvokedCallback`
  registered while connected, plus a `dispatchKeyEvent` filter for mouse-source BACK.
* Cursor: server cursor (RGBA, CursorWithAlpha) → `PointerIcon.create(bitmap,
  hotX, hotY)` → `DesktopView.pointerIcon`. Empty cursor → `TYPE_NULL`.
  The cursor moves at system pointer speed with zero network involvement.

### Keyboard
`ViewerActivity.dispatchKeyEvent` (and `DesktopView.dispatchKeyEventPreIme`)
route every event from a physical keyboard to `KeyTranslator`, then consume it.
Translation (TigerVNC macOS/Win viewer semantics):
1. Non-printing keys via table (`Keysyms.kt`): F1–F24, arrows, Home/End,
   PgUp/PgDn, Insert/Delete, BackSpace, Tab, Return, Escape, Print, Pause,
   Menu, keypad (`KP_*`, honouring NumLock), media/volume XF86 keys, and
   modifiers: Shift_L/R, Control_L/R, Alt_L, **Right Alt → ISO_Level3_Shift
   when the device layout has AltGr characters**, else Alt_R; Meta → Super_L/R;
   Caps_Lock, Num_Lock, Scroll_Lock.
2. Printable: `ch = event.getUnicodeChar(metaState & ~(CTRL|META|ALT_LEFT|SYM))`.
   Ctrl+C therefore sends `c` with Control held; AltGr+2 on Spanish sends `@`.
3. Dead keys (`COMBINING_ACCENT` flag) are **composed locally**:
   remember the accent, and on the next key send
   `KeyCharacterMap.getDeadChar(accent, ch)` (or the accent's spacing form, then
   the key, if they don't combine). This works in every remote app (xterm has no IM).
4. Unicode → keysym: Latin-1 → identical value; else table (`UnicodeKeysym.kt`,
   port of TigerVNC `keysym2ucs.c`), fallback `0x01000000 | codepoint`.
5. qnum from `scanCode` via `QnumTable.kt` (inverse of TigerVNC
   `qnum_to_xorgevdev.c`, minus 8).
6. Lock keys: on focus gain compare Android Caps/Num lock with the server LED
   state and toggle remote locks if they differ (port of `pushLEDState`).

### Shortcut capture (One UI 9)
`ShortcutCapture.enable(activity)` in order:
1. API ≥ 36.1: `WindowManager.LayoutParams.setKeyboardCaptureEnabled(true)`
   (reflection; manifest `android.permission.CAPTURE_KEYBOARD`). Escape hatch:
   long-press Esc (system) or F8 menu → "Release keyboard".
2. Samsung `SemWindowManager.requestMetaKeyEvent(component, true)` (reflection).
3. Report which worked in the stats overlay and logcat (`DexVNC/Capture`).
Disabled on focus loss / disconnect.

### Viewer menu (F8, like TigerVNC)
F8 alone opens a menu: Fullscreen on/off, Release keyboard capture, Send
Ctrl+Alt+Del, Send F8, Stats overlay, Latency test, Refresh, Disconnect.

## 6. DeX window integration
* Manifest: `resizeableActivity=true`, `configChanges` includes
  `screenSize|smallestScreenSize|screenLayout|orientation|density|keyboard|keyboardHidden|navigation|uiMode`
  (the session must survive DeX reconfiguration),
  `<meta-data android:name="com.samsung.android.multidisplay.keep_process_alive" android:value="true"/>`,
  `<layout android:defaultWidth="1600dp" android:defaultHeight="900dp"/>`.
* Fullscreen: `Activity.requestFullscreenMode(ENTER)` from a key/menu action, then
  hide system bars (`WindowInsetsController`, transient by swipe). Remote is
  resized to the new exact surface size.
* `SessionService` (foreground, `connectedDevice`) keeps the native session
  alive while the window is minimised or unfocused; `setUpdatesEnabled(false)`
  when the activity is stopped, `true` + `refreshFull()` on start.
* `WifiLock(WIFI_MODE_FULL_LOW_LATENCY)` held while the viewer is visible.

## 7. AutoSelect (port of vncviewer `CConn.cxx:835-1046`)
Measure bytes and time across updates → `bpsEstimate`. Encoding is always Tight.
Quality 8 if > 16 Mbit/s, else 6; full colour if > 256 kbit/s. Re-evaluated
after each update; changes are sent via `setQualityLevel`/`setPF` (CU-safe:
TigerVNC uses a fence to synchronise PF changes).

## 8. Transport
* **Direct TCP** to `host:port`: LAN, Tailscale, or `adb reverse` in development.
* **SSH tunnel** (per connection, `ssh/SshTunnel.kt`, JSch): the owner chose SSH
  over a tailnet forwarder for long-term use (one well-understood door on the
  server, no extra daemon). The phone's key is an ECDSA P-256 key in the Android
  Keystore (TEE, non-exportable; `ssh/SshKeys.kt`). The server's key is pinned
  as an OpenSSH SHA256 fingerprint on first use, after the user compares it.
  The `direct-tcpip` channel is joined to an `AF_UNIX` socketpair: Kotlin keeps
  one end, the native session adopts the other (`ConnectParams.fd`,
  `network::UnixSocket`), so no port listens on the phone. One `exec true`
  session before the forward makes sshd set `TCP_NODELAY` on its side
  (`ssh_packet_set_interactive`); a forward-only connection keeps Nagle on and
  adds about one RTT to small updates. AES-GCM, no compression.
  Server side, the key is restricted:
  `restrict,port-forwarding,permitopen="127.0.0.1:590N",command="true" ecdsa-sha2-nistp256 …`.
* **Dev**: `adb reverse tcp:5901 tcp:5910` → Mac's SSH tunnel → agent desktop.
* Socket: `TCP_NODELAY` (TigerVNC sets it), `SO_KEEPALIVE` with
  idle 20 s / interval 5 s / count 4, `SO_SNDBUF` default, connect timeout 8 s.
* Auth: VncAuth (`None` if offered). **One** failed auth never triggers an
  automatic retry (the server blacklists 127.0.0.1 after repeats).

## 9. Observability
`Stats` (atomics) sampled at 1 Hz → overlay + logcat tag `DexVNC/Stats` as one
JSON line: `fps` (presented), `ups` (updates), `kbps`, `rects`, `decodeMs`
(p50/p95 of update start→end), `presentMs` (lock→post), `inputQueueUs`,
`rttMs` (client fence probe), `quality`, `encoding`, `capture` mode.
Latency test (F8 menu): sends `x` then `BackSpace` 20× at 300 ms intervals on a
quiet desktop with a focused terminal; measures key-sent → first damage-presented;
reports p50/p95.
