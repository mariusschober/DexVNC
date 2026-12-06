<p align="center">
  <img src="docs/readme/hero.png" width="100%" alt="DexVNC: your computer, on your Galaxy's big screen. A Galaxy phone drives a monitor, keyboard and mouse that show a remote desktop.">
</p>

<p align="center">
  <a href="https://github.com/mariusschober/DexVNC/releases/latest/download/DexVNC.apk"><img src="https://img.shields.io/badge/Download_the_APK-3D7BFF?style=for-the-badge&logo=android&logoColor=white" alt="Download the APK"></a>
</p>

<p align="center">
  <a href="https://github.com/mariusschober/DexVNC/releases/latest"><img src="https://img.shields.io/github/v/release/mariusschober/DexVNC?style=flat-square&color=3D7BFF&label=release" alt="Latest release"></a>
  <img src="https://img.shields.io/badge/Android-14%2B-0B1440?style=flat-square&logo=android&logoColor=white" alt="Android 14 or newer">
  <img src="https://img.shields.io/badge/Samsung%20DeX-ready-6B4BFF?style=flat-square" alt="Made for Samsung DeX">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0--or--later-2F5BD3?style=flat-square" alt="License: GPL-3.0-or-later"></a>
  <a href="https://github.com/mariusschober/DexVNC/actions/workflows/android.yml"><img src="https://img.shields.io/github/actions/workflow/status/mariusschober/DexVNC/android.yml?branch=main&style=flat-square&label=build" alt="Build status"></a>
</p>

<p align="center"><b>Use your PC, Mac or cloud server from a Galaxy phone in DeX,<br>with a real keyboard and mouse, as if you were sitting in front of it.</b></p>

---

## The problem

**Samsung DeX turns a Galaxy phone into a desktop.** Plug it into a monitor, add a keyboard and
a mouse, and your pocket becomes a workstation. The obvious next step is to reach your *real*
computer from there: the PC in the office, the Mac at home, the Linux server in the cloud.

Screen sharing (VNC) is the standard way to do that. But Android's VNC apps were made for a
finger on a small touchscreen, and at a desk it shows:

| At the desk | Why it happens | What DexVNC does |
| --- | --- | --- |
| **Scrolling and dragging windows stutter** | The app asks for one picture, waits for it, and only then asks for the next. To a server in the cloud that wait is often 50 to 120 ms, which caps it at 8 to 18 pictures a second. | Runs [TigerVNC](https://tigervnc.org)'s engine, which lets the computer send changes the moment they happen and decodes them on several cores at once. |
| **The pointer trails behind your mouse** | The pointer is painted into the remote picture, so it only moves when the network delivers the next one. | Shows the computer's pointer with Android's own cursor. It moves the instant your hand does. |
| <kbd>Alt</kbd>+<kbd>Tab</kbd> **and the Windows key switch DeX apps** instead of windows on the computer | DeX keeps system shortcuts for itself. | Asks Android for the whole keyboard, so shortcuts reach the computer. <kbd>F8</kbd> <kbd>K</kbd> hands them back to DeX. |
| **Wrong characters**: `@`, `€`, `ñ`, `ü` come out as something else | Keys are sent as positions on a US keyboard, and the computer guesses the rest. | Sends the character your keyboard layout actually makes, with AltGr and accents. |
| **Blurry text** | The remote screen is stretched or squeezed to fit the window. | Asks the computer to use the window's exact size, so one pixel is one pixel. |
| **"Host", "display :1", "VncAuth"** and cryptic errors | The settings were written for system administrators. | Asks in plain words. When something goes wrong, a screen says what happened and the one thing to do next. |

The measurements behind this table are in [docs/RESEARCH.md](docs/RESEARCH.md) and
[docs/ENVIRONMENT.md](docs/ENVIRONMENT.md).

## Download

<a href="https://github.com/mariusschober/DexVNC/releases/latest/download/DexVNC.apk"><img src="https://img.shields.io/badge/Download_DexVNC.apk-3D7BFF?style=for-the-badge&logo=android&logoColor=white" alt="Download DexVNC.apk"></a>

1. Open this page on your phone and tap **Download**.
2. Open the downloaded file. Android asks whether your browser may install apps: allow it.
3. Tap **Install**. If Play Protect asks about an app it doesn't know, let it scan the app, then install.

**You need** a phone or tablet with Android 14 or newer and a 64-bit processor (every Galaxy from
recent years). Samsung DeX, a keyboard and a mouse make it shine. DexVNC is built and tested on a
Galaxy S23 Ultra with One UI 9.

> [!NOTE]
> DexVNC is a preview. It works every day on the developer's own setup; tell us what breaks on
> yours in the [issues](https://github.com/mariusschober/DexVNC/issues).

## Get started in three steps

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/readme/steps-dark.png">
  <img src="docs/readme/steps-light.png" width="100%" alt="1. Turn on screen sharing on the computer. 2. Add it to DexVNC with its address and password. 3. Connect, and press F8 any time for the menu.">
</picture>

<details>
<summary><b>Step 1 on a Mac</b></summary>

Open **System Settings → General → Sharing** and turn on **Screen Sharing**. Click the
<kbd>ⓘ</kbd> next to it, turn on **VNC viewers may control screen with password**, and choose a
password. The same window shows the address to use, such as `vnc://192.168.1.23`: in DexVNC,
type only `192.168.1.23`.
</details>

<details>
<summary><b>Step 1 on Windows</b></summary>

Windows has no VNC server of its own. Install a free one, such as
[TightVNC](https://www.tightvnc.com/download.php) or [UltraVNC](https://uvnc.com/downloads/ultravnc.html),
and set a password for remote control during setup. The address is the PC's IP address, shown in
**Settings → Network & internet → Properties** (for example `192.168.1.20`).
</details>

<details>
<summary><b>Step 1 on Linux</b></summary>

Install [TigerVNC](https://tigervnc.org) and set a password with `vncpasswd`. It can run a separate
desktop as screen 1 (address `your-pc:1`), or share the screen you are looking at with
`x0vncserver` (address `your-pc`). Your distribution's TigerVNC guide shows how to start it.
</details>

<details>
<summary><b>Step 1 on a cloud server (VPS)</b></summary>

Set up a desktop with TigerVNC as on Linux, but let it listen on the server itself only
(TigerVNC's `localhost` option). Then connect with the **secure tunnel** below: nothing about
screen sharing is open to the internet.
</details>

**Addresses**: `192.168.1.20` connects to the usual port 5900. Add `:1` for screen 1 (port
5901), or `:5901` for any port. Names like `office-pc` work wherever your network knows them.

## Away from home: the secure tunnel

Screen sharing itself is not encrypted. At home or in the office that is normal; over the
internet it is not. Choose **Secure tunnel (SSH)** when you add the computer and DexVNC carries
the screen through an encrypted SSH connection to the server, so screen sharing never has to be
open to the outside.

<p align="center"><img src="docs/readme/screens/ssh-trust.png" width="560" alt="DexVNC asking: Is this really your server? It shows the server's fingerprint and the command that prints it on the server."></p>

- **No passwords for SSH.** DexVNC makes a key for this phone inside Android's secure key store.
  It can sign in, but it can never be copied out of the phone.
- **The first time**, DexVNC shows the server's fingerprint and the command that prints it on
  the server, so you can check you reached the right machine. It then refuses any other.
- **Let the phone in once**: DexVNC copies the phone's key for you and tells you where to paste
  it (`~/.ssh/authorized_keys` on the server).
- On a VPN such as Tailscale, you can also connect directly, without the tunnel.

> [!TIP]
> Allow the phone's key only the one thing it needs. One line in `authorized_keys` does it:
> `restrict,port-forwarding,permitopen="127.0.0.1:5901",command="true" ecdsa-sha2-nistp256 AAAA… dexvnc`

## Every shortcut, one key away

Press <kbd>F8</kbd> while connected to open the menu. Each item has its own key:

| Key | In the <kbd>F8</kbd> menu |
| :---: | --- |
| <kbd>F</kbd> | Full screen on or off |
| <kbd>K</kbd> | Shortcuts go to the computer, or back to DeX |
| <kbd>C</kbd> | Send <kbd>Ctrl</kbd>+<kbd>Alt</kbd>+<kbd>Del</kbd> |
| <kbd>8</kbd> | Send <kbd>F8</kbd> itself |
| <kbd>S</kbd> | Connection stats: frame rate, delay, data |
| <kbd>L</kbd> | Measure how long a key press takes to show |
| <kbd>R</kbd> | Redraw the screen |
| <kbd>D</kbd> | Disconnect |

| Key | On the home screen and in the editor |
| :---: | --- |
| <kbd>Enter</kbd> | Connect to the selected computer |
| <kbd>E</kbd> | Edit it |
| <kbd>Del</kbd> | Delete it |
| <kbd>Shift</kbd>+<kbd>F10</kbd> | More options |
| <kbd>Ctrl</kbd>+<kbd>N</kbd> | Add a computer |
| <kbd>Ctrl</kbd>+<kbd>,</kbd> | Settings |
| <kbd>Ctrl</kbd>+<kbd>Enter</kbd> | Save and connect (in the editor) |
| <kbd>Esc</kbd> | Close or go back |

Copy and paste work both ways between the phone and the computer. Right-click a computer and
choose **Add to home screen** to give it its own icon.

## A closer look

<table>
  <tr>
    <td width="50%"><img src="docs/readme/screens/home-light.png" alt="The home screen: each computer is a tile with a colour, a letter, its address and when it was last used."><br><sub><b>Your computers at a glance.</b> A colour and a letter for each, and the keys that work right now along the bottom.</sub></td>
    <td width="50%"><img src="docs/readme/screens/add-computer.png" alt="The Add a computer form, with a plain explanation under each field."><br><sub><b>Plain words, no jargon.</b> Every field says what it is for, and the address is checked as you type.</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="docs/readme/screens/desktop-menu.png" alt="A connected desktop with the F8 menu open over it."><br><sub><b>The computer fills the screen.</b> <kbd>F8</kbd> brings up everything else.</sub></td>
    <td width="50%"><img src="docs/readme/screens/not-answering.png" alt="Design Mac isn't answering: check that it is switched on and online, with buttons to edit the computer or try again."><br><sub><b>Problems explain themselves.</b> What happened, why, and the button that fixes it.</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="docs/readme/screens/home-dark.png" alt="The home screen in dark mode."><br><sub><b>Light and dark</b>, following your phone.</sub></td>
    <td width="50%"><img src="docs/readme/screens/welcome.png" alt="The first screen: use another computer from here, explained in three steps."><br><sub><b>A welcome that explains it</b> to someone who has never heard of VNC.</sub></td>
  </tr>
</table>

## Private by design

- No account, no ads, no analytics. DexVNC talks only to the computers you add.
- Passwords are encrypted with a key in Android's secure key store, and are left out of backups.
- DexVNC never retries a wrong password by itself: many computers lock everyone out after a few.

## Questions

<details>
<summary><b>What is VNC?</b></summary>

A standard way for one computer to show its screen to another and take its keyboard and mouse
in return. Macs and Linux have it, Windows gets it with a free app. DexVNC is the other end:
the window you look through.
</details>

<details>
<summary><b>What is a VPS, and do I need one?</b></summary>

A VPS is a computer you rent in a data centre. You don't need one: DexVNC works just as well with
the PC under your desk. If you do have one, it makes a great always-on desktop you can reach from
anywhere through the secure tunnel.
</details>

<details>
<summary><b>Does it work without DeX?</b></summary>

It runs in any Android window, but it is made for a keyboard and a mouse or touchpad. Touchscreen
control is not supported.
</details>

<details>
<summary><b>Which sign-in does it support?</b></summary>

A VNC password, or none. Servers that only offer a user name and password sign-in (some Linux
and enterprise setups) need VNC password sign-in turned on.
</details>

## Under the hood

- **Engine**: TigerVNC 1.16.2's protocol core in C++, with continuous updates, fence-based flow
  control and multi-threaded Tight/JPEG decoding through libjpeg-turbo.
- **Picture**: drawn straight into a `SurfaceView` buffer, only the parts that changed. On a
  Galaxy S23 Ultra, decoding an update takes 0.18 ms (median) and showing it about 0.5 ms.
- **Keyboard**: keysyms from Android's own layout, dead keys composed on the phone, system
  shortcuts captured with Android's keyboard capture (or Samsung's API on older One UI).
- **Session**: a foreground service keeps the connection alive while you switch DeX windows,
  and reconnects by itself, with a countdown, when the network drops.

Read more in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), [docs/PLAN.md](docs/PLAN.md) and the
[design system](docs/design/README.md).

## Build it yourself

```bash
git clone --recursive https://github.com/mariusschober/DexVNC.git
```

```bash
cd DexVNC && ./gradlew :app:assembleDebug :app:testDebugUnitTest
```

You need JDK 17 and the Android SDK with NDK 27.0.12077973 and CMake 3.22.1. The APK lands in
`app/build/outputs/apk/debug/`. `scripts/deploy.sh` builds, installs and opens it on a phone
over USB or Wireless debugging.

## License

DexVNC is free software under the [GNU General Public License v3.0 or later](LICENSE). It is
built on TigerVNC (GPL-2.0-or-later), libjpeg-turbo (IJG, BSD-3-Clause, zlib), pixman (MIT),
JSch (BSD-3-Clause) and AndroidX, Material Components and Kotlin (Apache-2.0); see
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). This software is based in part on the work of
the Independent JPEG Group.

<sub>DexVNC is an independent project, not affiliated with or endorsed by Samsung. Samsung,
Galaxy and Samsung DeX are trademarks of Samsung Electronics Co., Ltd. VNC is a registered
trademark of RealVNC Ltd.</sub>
