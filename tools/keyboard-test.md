# Keyboard on-device checklist

Manual test of the keyboard translator on a Galaxy S23 Ultra in Samsung DeX, with a physical
**Spanish** keyboard, against an Xvnc server with the `de` layout. Unit tests cover the logic;
this list covers what only the device and the real server can show.

## Setup

1. Set the physical keyboard layout to **Spanish** in the Android settings for the hardware
   keyboard. The viewer translates keys with the layout Android reports, so a wrong layout gives
   wrong characters even though the translation is right.
2. Start a terminal (xterm) and a text editor on the remote desktop, and open a browser.
3. Build and deploy as usual, then open the viewer and focus the remote window.

## Characters (type in the text editor; keyboard in Spanish layout)

| Type | Expected on the remote |
|---|---|
| `ñ`, `Ñ`, `ç` | ñ, Ñ, ç |
| `´` then `a`, `e`, `i`, `o`, `u` | á, é, í, ó, ú |
| `` ` `` then `a` | à |
| `¨` then `u` | ü |
| `^` then `a` | â |
| `´` then space | `´` alone (the spacing accent, no space) |
| `´` then Esc, then `a` | `a` (Esc cancels the dead key) |
| `´` then `k` | `´k` |
| AltGr + `2` | `@` |
| AltGr + `E` | `€` |
| AltGr with the keys that print `#`, `[`, `]`, `{`, `}`, backslash, vertical bar and `~` on the Spanish layout | those characters |
| Shift + `1`, Shift + `2` | `!`, `"` |

Also check that releasing Shift before the digit key does not change the character already typed
(hold Shift, press `1`, release Shift first, then release `1`): one `!` and no stuck Shift.

## Shortcuts and control keys

| Action | Expected |
|---|---|
| Ctrl+C in a running `sleep 100` in xterm | the sleep stops |
| Ctrl+Z in xterm | the job suspends |
| Ctrl+Shift+T in the browser | a new tab opens |
| Alt+Tab with keyboard capture on | the remote switches windows |
| Super (Windows) key | reaches the remote (for example, opens its launcher) |
| F1 to F12 in xterm, under `cat -v` | escape sequences such as `^[OP` for F1 (no key is lost) |
| F8 | opens the viewer menu and is not sent |
| Shift+F8 | is sent to the remote |
| Print, Pause | Print Screen and Pause on the remote |
| Esc, Tab, Enter, Backspace, Delete | act as on a local keyboard |
| Home, End, Page Up, Page Down, Insert | act as on a local keyboard (in xterm, Emacs or the editor) |
| Arrow keys | move the cursor, not type numbers |
| Volume keys, Back, Home (phone buttons) | act on the phone, not the remote |

## Keypad

| NumLock on the phone | Expected |
|---|---|
| On | keypad digits, `.`, `/`, `*`, `-`, `+` and Enter type on the remote |
| Off | keypad 7, 8, 9, 4, 5, 6, 1, 2, 3, 0 move the cursor (Home, Up, Page Up, ...) |

## Repeat and focus

| Action | Expected |
|---|---|
| Hold `a` in the text editor | repeats at the phone's repeat rate, then stops on release |
| Hold Shift, switch away with the phone, come back, type `a` | lowercase `a`, no stuck Shift (focus loss releases everything) |
| Caps Lock on the phone, then leave and return to the viewer | remote Caps Lock matches the phone; typing gives the same case |
| Num Lock on the phone differs from the remote, then return to the viewer | remote Num Lock follows the phone |

## Menu

| Action | Expected |
|---|---|
| Menu: Send Ctrl+Alt+Del | the remote receives Ctrl+Alt+Del |
| Menu: Send F8 | F8 reaches the remote |
