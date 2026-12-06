# Research: why Android VNC feels slow, and what to build instead

Research date: 2026-12-06. Every claim about third-party code cites the file and
line it was read from (repos cloned at the commits listed). Platform claims cite
primary sources. "Unverified" means no primary source was found: those items are
settled by on-device tests in PLAN.md.

## 1. Diagnosis from first principles

Remote-desktop "feel" is the sum of three latencies and one throughput limit:

1. **Pointer latency**: mouse moves until the cursor moves on screen.
   Fix: draw the cursor **locally** (system pointer with the remote cursor's
   shape). It then never waits for the network.
2. **Echo latency**: key press until the character appears. This one is bounded below by
   the network RTT plus server work, so client-side overhead (input dispatch,
   decode, present) must be ≤ 1 display frame.
3. **Update throughput**: frames per second during scrolling and window drags.
   With classic RFB *request → update → request* (stop-and-wait), fps ≤
   1000 / (RTT + server + decode). At our measured RTTs (53 ms Mac, 117 ms
   phone over Tailscale) that is **≤ 15–18 fps** and **≤ 8 fps**. TigerVNC's
   **ContinuousUpdates + Fence** extension lets the server push updates at its
   frame clock (60 Hz), paced by a Vegas-style congestion controller.
4. **Network RTT itself**: the phone's Tailscale path adds ~45–60 ms (see
   ENVIRONMENT.md §4). That's a separate work track.

## 2. Existing Android clients (audited at source level)

| Client | Engine | Update model | Rendering | Verdict |
|---|---|---|---|---|
| **AVNC** v3.3.1 (`gujjwal00/avnc` @1e209d6), GPL-3 | libvncclient fork (submodule, 0.9.15) + libjpeg-turbo 3.2 + LibreSSL via vcpkg | **Stop-and-wait**: one incremental request sent after each update (`extern/libvncserver/src/libvncclient/rfbclient.c:2598`) | `GLSurfaceView`, GLES2; **full-frame `glTexImage2D` on every render** (`app/src/main/cpp/native-vnc.cpp:528-536`), and **every local mouse move triggers a render** (`VncViewModel.kt:413,513-529`). Cursor drawn in GL. Decode is not synchronised with upload (tearing). | Clean Kotlin app, but every hot path is wrong for desktop use |
| **MultiVNC** (`bk138/multivnc`) | upstream libvncclient | stop-and-wait | GLSurfaceView, full `glTexImage2D` per frame (`VncCanvas.java:208-212`, comment "TODO optimize: texSUBimage ?") | Nothing better than AVNC |
| **bVNC** (`iiordanov/remote-desktop-clients`) | pure-Java RFB (`RfbProto.java`, 2378 lines) | stop-and-wait (no CU/Fence) | `ImageView` + `Canvas.drawBitmap`, JPEG via `BitmapFactory` | Legacy, touch-first |
| **vento** (`pgaskin/vento` v8, 2026-10-28), GPL-3 | Rust + Java + C++; backends: TigerVNC, libvnc, FreeRDP, IronRDP, RustDesk, SPICE | TigerVNC backend has CU/Fence | multi-backend renderer | Proves TigerVNC-on-Android works (`backends/modules/tigervnc/cpp/tigervnc_session.cxx`, ~2,070 lines, Meson build, 6 patches incl. `poll()` instead of `select()`). Far too large and multi-toolchain to fork for agent-driven work, but a **reference implementation** |
| RealVNC Viewer | proprietary | n/a | n/a | not usable |

### libvncclient (upstream master @b040095) capability check

| Feature | libvncclient | Evidence |
|---|---|---|
| ContinuousUpdates (-313, msg 150) | **No** | absent from `rfbproto.h:403-438`; `README.md:252-253` "not supported by LibVNC (yet)"; PR LibVNC#557 open since 2023-02 |
| Fence (-312, msg 248) | **No** | absent |
| CursorWithAlpha (-314) | **No** | absent |
| ExtendedDesktopSize/SetDesktopSize | yes | `rfbclient.c:1435,2163,1709` |
| QEMU extended key event | yes | `rfbclient.c:1454,1777-1797` |
| ExtendedClipboard | yes (text) | `rfbclient.c:1458-1461` |
| Threaded decode | no | decode runs inside `HandleRFBServerMessage` |

The Tight heap overflow **GHSA-v9pm-47h4-jcq8 / CVE-2026-50538** (published
2026-05-29, CVSS 8.8) is real (a repository advisory on LibVNC/libvncserver).
It is fixed upstream (`tight.c:353-355`) and in AVNC's fork (`tight.c:349-351`).

### AVNC issue tracker (what users hit)

#192 "low latency" (maintainer: "some delay is inevitable"), #432 (open,
Nov 2026: asks for ContinuousUpdates+Fence), #361 low fps, #224 tap latency,
#37/#300 DeX Alt+Tab via meta capture, **#358: on One UI 8 the Tab after Alt
is not delivered**, #337 (One UI 8 DeX captures every key incl. volume),
#308/#333 pointer capture "experimental", #105 (open) display freezes after
backgrounding.

## 3. TigerVNC's client core on Android (feasibility)

Source: `TigerVNC/tigervnc`, release **v1.16.2** (b555312, 2026-03-26) = the
version of the Mac viewer that works perfectly; master 5a35119.

- **Layout**: `common/{core,rdr,network,rfb}`. Client-only build is 57 source
  files, ~13.8 k LOC. C++11 code; compiles as C++17.
- **Dependencies**: zlib (NDK), libjpeg-turbo (required), **pixman (only for
  `pixman_region16` in `core/Region.cxx:28`)**. GnuTLS, Nettle, FFmpeg/H.264
  and gettext are all optional (`-DENABLE_GNUTLS=OFF`, `ENABLE_NETTLE=OFF`,
  `ENABLE_H264=OFF`, `ENABLE_NLS=OFF`). Xvnc has no H.264 encoder anyway.
- **Upstream CMake cannot be used for Android** (it requires X11 whenever
  `UNIX AND NOT APPLE`, `CMakeLists.txt:141-142`). We write our own CMake for
  the 57 files.
- **Bionic hazards**: `FdInStream`/`FdOutStream` use `select()`/`FD_SET`,
  which aborts under FORTIFY when fd ≥ 1024 → patch to `poll()` (vento does).
  `core/time.h` needs `<sys/time.h>` (Termux's only `common/` patch).
- **Buildability proof**: Termux builds both `tigervnc` and the full FLTK
  `tigervnc-viewer` 1.16.2 for Android with the NDK; vento ships a TigerVNC
  Android backend; omnirom had an `Android.mk`.
- **What lives in `common/` (we get it for free)**: ContinuousUpdates
  (`CConnection.cxx:612-620,1074-1116`), Fence replies (`:495-508`),
  update pipelining (`framebufferUpdateStart` requests the next update at
  once, `:591-599`), cursor decoding incl. CursorWithAlpha to RGBA
  (`CMsgReader.cxx:239-250,562-835`), ExtendedClipboard, ExtendedDesktopSize,
  QEMU key events, extended mouse buttons, LED state, threaded decode.
- **What lives in `vncviewer/` (we must port)**: AutoSelect (bandwidth
  estimate → encoding/quality/colour, `CConn.cxx:835-1046`), resize policy
  (one pending, ≥100 ms apart, `DesktopWindow.cxx:1273-1470`), LED/lock sync
  (`Viewport.cxx:315-377`), pointer rate limit (`PointerEventInterval` = 17 ms,
  `parameters.cxx:56-60`).
- **DecodeManager**: `min(hardware_concurrency, 4)` workers, C++11
  `std::thread`; Tight is partially ordered by zlib stream; `flush()` at
  update end.
- **Framebuffer**: subclass `FullFramePixelBuffer` with
  `PixelFormat(32,24,false,true,255,255,255,0,8,16)` (bytes R,G,B,X =
  Android `RGBX_8888`). This equals TigerVNC's `pfRGBX`, so libjpeg-turbo
  decodes straight into it with `JCS_EXT_RGBX` (`JpegDecompressor.cxx:46,190`).
  Damage is collected in `commitBufferRW` (called from decoder threads).
- **Threading rule**: `OutStream` is unlocked. **All socket writes must come
  from the one protocol thread**; input is marshalled to it through a queue +
  wake fd.

### Server behaviour (Xvnc 1.13.1 = our server)

- **Keyboard: Xvnc uses the keysym, not the scancode.**
  `XserverDesktop::keyEvent` zeroes the QEMU keycode unless `RawKeyboard`
  (default **false**) (`unix/xserver/hw/vnc/XserverDesktop.cc:513-519`,
  `:64-67`). With keycode 0, `vncKeysymKeyboardEvent` finds a key on the
  server layout (**`de`**) that produces the keysym, faking Shift/AltGr, and
  binds unknown keysyms to spare keycodes (`vncInput.c:473`, exactly the
  "Added unknown keysym 0xb8" line in our server log). **Consequence: correct
  keysyms from the Android-side layout are the whole game; scancodes are
  ignored. Never enable `RawKeyboard`.**
- **CU requires Fence**: the server refuses to enable ContinuousUpdates for a
  client without Fence (`VNCSConnectionST.cxx:760-762,810-817`).
- **Congestion control** (`common/rfb/Congestion.cxx`, Vegas-like) works by
  sending `BlockBefore` fence pings around updates; the client only has to
  echo fences promptly.
- **Frame clock**: `FrameRate` = 60 (no `DeferUpdate` parameter).
- **Extended mouse buttons** (pseudo-encoding -316) exist only from 1.15:
  **back/forward buttons cannot be sent as buttons to our 1.13.1 server**.
  Map them to `XF86Back`/`XF86Forward` keysyms instead.

## 4. Android 17 / One UI 9 DeX platform facts

| Topic | Fact | Source |
|---|---|---|
| DeX stack | One UI 8+ DeX is built on AOSP desktop windowing (confirmed on our device: `Desk` freeform task, WM-Shell captions) | [9to5Google](https://9to5google.com/2025/07/25/samsung-dex-android-16-desktop-mode-redesign/), device `dumpsys` |
| Shortcut capture (public) | `WindowManager.LayoutParams.setKeyboardCaptureEnabled(true)` (API 36.1+), permission `android.permission.CAPTURE_KEYBOARD` (**normal**). Home/Overview/Power never delivered. **User exits capture by long-pressing Esc.** Moonlight adopted it 2026-09-01 (commit ddb674a) with SemWindowManager fallback | [LayoutParams](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#setKeyboardCaptureEnabled(boolean)), [permission](https://developer.android.com/reference/android/Manifest.permission#CAPTURE_KEYBOARD) |
| Shortcut capture (Samsung) | `com.samsung.android.view.SemWindowManager.getInstance().requestMetaKeyEvent(ComponentName, boolean)` via reflection. Reported broken on One UI 7 and Alt+Tab not delivered on One UI 8 (avnc#358). One UI 9: **unverified** | [termux-x11 SamsungDexUtils](https://github.com/termux/termux-x11/blob/cde380c2abae8bb54c69eaf983167a8cebbfd047/lorie/src/main/java/com/termux/x11/utils/SamsungDexUtils.java) |
| True fullscreen | Desktop-windowing apps keep a header bar *even in immersive mode*. Exit via `Activity.requestFullscreenMode(FULLSCREEN_MODE_REQUEST_ENTER, cb)` (API 34+), must be triggered by user input while top-most | [desktop windowing guide](https://developer.android.com/develop/adaptive-apps/guides/support-desktop-windowing) |
| Back key | targetSdk ≥ 36: `KEYCODE_BACK` is not dispatched to views; it goes to `OnBackInvokedCallback`. Mouse BTN_SIDE/BTN_BACK produce `BUTTON_BACK` **and** a synthetic `KEYCODE_BACK` | [behavior changes 16](https://developer.android.com/about/versions/16/behavior-changes-16), InputFlinger `TouchCursorInputMapperCommon.cpp` |
| Input batching | Only `ACTION_MOVE`/`ACTION_HOVER_MOVE` are batched to vsync; keys, buttons, scroll arrive immediately. `View.requestUnbufferedDispatch(SOURCE_CLASS_POINTER)` removes batching for hover moves | `InputConsumer.cpp`, [View](https://developer.android.com/reference/android/view/View#requestUnbufferedDispatch(int)) |
| System cursor | Pointer sprite is its own `eCursorWindow` layer; SurfaceFlinger updates it every commit (`updateCursorAsync`), possibly via HWC cursor plane. Fastest possible, vsync-paced, independent of the app and the network | `SpriteController.cpp`, `SurfaceFlinger.cpp` |
| Scan codes | `KeyEvent.getScanCode()` = raw Linux evdev `KEY_*` | `KeyboardInputMapper.cpp` |
| IME | `dispatchKeyEventPreIme` runs before the IME; `onCheckIsTextEditor()=false` and no `InputConnection` keep the soft keyboard away | `ViewRootImpl.java` |
| Presenting | `ANativeWindow_lock` copies back previously-dirtied regions from the last buffer (Surface.cpp `lock`/`copyBlt`) and uses CPU-usage buffers. SurfaceView is its own layer (HWC overlay if supported); TextureView is composited twice. Front-buffer rendering tears and is not for full-screen refresh | `Surface.cpp`, [arch-tv](https://source.android.com/docs/core/graphics/arch-tv) |
| Termux:X11 renderer | AHardwareBuffer root window imported zero-copy via EGLImage, `glTexSubImage2D` fallback, AChoreographer pacing, cursor as a separate `ASurfaceControl` layer | `termux-x11` `renderer.cpp:420-489,1020-1060` |
| Wi-Fi | `WIFI_MODE_FULL_LOW_LATENCY` only while screen on **and** acquiring app foreground; `HIGH_PERF` deprecated in 34 and mapped to low-latency | [WifiManager](https://developer.android.com/reference/android/net/wifi/WifiManager#WIFI_MODE_FULL_LOW_LATENCY) |
| Android 17 target | targetSdk 37 requires runtime `ACCESS_LOCAL_NETWORK` for LAN sockets; apps can't opt out of resizability on large screens / desktop mode | [local network permission](https://developer.android.com/privacy-and-security/local-network-permission), [behavior changes 17](https://developer.android.com/about/versions/17/behavior-changes-17) |
| Foreground service | No "remote desktop" type; `connectedDevice` (with `CHANGE_NETWORK_STATE`) fits; avoid `dataSync` (6 h/24 h cap) | [FGS types](https://developer.android.com/develop/background-work/services/fgs/service-types) |
| Samsung keep-alive | `com.samsung.android.multidisplay.keep_process_alive` meta-data | [Samsung DeX](https://developer.samsung.com/samsung-dex/modify-optimizing.html) |
| Tailscale on Android | No single known bug explains +45–60 ms; plausible causes are background-CPU throttling of the VPN process on One UI 8+ and Wi-Fi power save. Mitigations: low-latency Wi-Fi lock while foreground, verify direct path | termux-app#5086, tailscale#16501 |

## 5. Review of the two "Gemini" second opinions

Correct and adopted:
- Stop-and-wait is the #1 throughput limiter; libvncclient lacks CU/Fence (confirmed above).
- Full-texture uploads in AVNC (confirmed; it's actually worse: they also happen on every mouse move).
- Local cursor via `PointerIcon`; release all held keys/buttons on focus loss; a
  "release capture" escape hatch; launching onto the DeX display via
  `am start --display`; resizing the remote desktop to the exact surface size
  so text is 1:1 sharp; checking for a direct Tailscale path; checking the
  keyboard is in PC mode and the Android physical-keyboard layout.

Incorrect or superseded:
- *"Map evdev→XT scancodes (QEMU ext keys) to solve international layouts"*:
  **wrong for our server.** Xvnc 1.13.1 discards the scancode
  (`RawKeyboard=false`) and the server layout is `de` while the keyboard is
  Spanish. Keysyms from Android's layout decide everything.
- *"Patch libvncclient with ~300 lines"*: underestimates. AVNC also writes the
  socket from two threads without a lock, renders full frames, routes mice
  through touch gesture code, and has no AutoSelect. The patch amounts to a
  rewrite of everything except the Tight decoder. Reusing TigerVNC's tested
  engine (identical to the Mac viewer that works perfectly) is lower risk.
- *"A TigerVNC port drags in GnuTLS/Nettle/GMP"*: they are optional.
- *"One UI 8 / Android 16"*: the device runs **One UI 9 / Android 17**.
- *"Tailscale direct path solves the network"*: the path **is** direct, yet the
  phone's Tailscale adds ~45–60 ms RTT; this needs its own measurement track.
- *"OpenGL ES 3 dirty-rect renderer is required"*: equivalent results with less
  code via SurfaceView + `ANativeWindow` dirty-rect blits at 1:1 size; GL
  stays the upgrade path if scaling or measurements demand it.
- *"Tailscale v1.104 Android latency fixes"*: unverified; the phone already runs 1.106.3.
- *GHSA-v9pm-47h4-jcq8 "if unpatched"*: real (CVE-2026-50538) but already
  fixed upstream and in AVNC; irrelevant to a TigerVNC-based client.
