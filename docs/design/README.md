# DexVNC design system

One look across every screen: calm surfaces, one brand blue, clear words. Screens use the
styles below instead of setting sizes and colours on each view.

## Brand

- **Logo**: a window with a pointer reaching into it ("use that computer from here").
  `logo.py` generates the adaptive icon (`ic_launcher_*`), the in-app mark (`logo_mark`) and the
  notification glyph (`ic_notification`) from one geometry. Gradient azure `#3D7BFF` → violet
  `#6B4BFF`; the pointer is white with an ink (`#0B1440`) outline, like a real cursor.
- **Icons**: `icons.py` draws the line icon set (24 dp grid, 1.75 strokes, round caps) and the 15 dp
  chip variants. Add an icon there, never by hand.

## Colour

`palette.py` holds the Material 3 roles for light and dark and checks the WCAG contrast of every
text/background pair; `gen_colors.py` writes `values/colors.xml` and `values/theme_roles.xml`.
The app follows the system's light or dark setting; the viewer is always dark.

| Role | Use |
| --- | --- |
| `colorSurface` | window background |
| `colorSurfaceContainer` | cards (`Widget.DexVNC.Card`, `bg_card`) |
| `colorSurfaceContainerLow` | insets inside cards (`bg_inset`), the hint bar |
| `colorPrimary` | the one main action per screen, links, focus outlines, section titles |
| `colorSecondaryContainer` | chips |
| `colorError` | destructive actions and failures only |
| `colorSuccess` / `colorWarning` | connected / needs attention (theme attrs in `attrs.xml`) |

Computers get a stable avatar colour by id (`ConnectionLook.tint`).

## Type (`styles.xml`)

| Style | Size | Use |
| --- | --- | --- |
| `TextAppearance.DexVNC.Display` | 34 sp medium | welcome headline |
| `TextAppearance.DexVNC.Headline` | 24 sp medium | screen titles |
| `TextAppearance.DexVNC.Title` | 20 sp medium | card titles, tile names (18 sp) |
| `TextAppearance.DexVNC.TitleSmall` | 16 sp medium | row titles, step titles |
| `TextAppearance.DexVNC.Body` | 15 sp | paragraphs |
| `TextAppearance.DexVNC.Help` | 13.5 sp, on-surface-variant | explanations under titles and fields |
| `TextAppearance.DexVNC.Section` | 14 sp medium, primary | headings above a group of cards |
| `TextAppearance.DexVNC.Label` | 12.5 sp medium | chips, small status |
| `TextAppearance.DexVNC.Mono` | 13 sp monospace | addresses, fingerprints, keys |

## Components

- **Card**: `style="@style/Widget.DexVNC.Card"` on a vertical LinearLayout (20 dp corners, 1 dp
  outline-variant stroke, clips its rows).
- **Row**: `Widget.DexVNC.Row` (min 68 dp, 20 dp side padding) holding `Widget.DexVNC.RowIcon`,
  a title (`TitleSmall`) over a description (`Help`), and the control at the end. Rows inside one
  card are separated by a 1 dp `colorOutlineVariant` divider inset 62 dp from the start.
- **Buttons**: `Widget.DexVNC.Button` (filled: the main action), `.Tonal`, `.Outlined`, `.Text`;
  `Widget.DexVNC.IconButton` for toolbar icons. Every button that has a shortcut says so in its
  tooltip, e.g. "Save (Ctrl+S)".
- **Chip**: `Widget.DexVNC.Chip` with a 15 dp `ic_chip_*` icon.
- **Keycaps**: `KeyHints.render(row, listOf(KeyHint(listOf("Ctrl", "S"), "Save")))` fills the hint
  bar that sits at the bottom of every screen (1 dp divider above, `colorSurfaceContainerLow`,
  28 dp side padding, 12 dp vertical).
- **Column**: `ui.design.MaxWidthLinearLayout` with `app:columnMaxWidth` keeps forms and text
  readable in wide DeX windows (forms: 760 dp).
- **Top bar** (secondary screens): back icon button (`ic_arrow_back`, tooltip "Back (Esc)") +
  `Headline` title, 20 dp padding, same look as the home header.

## Voice

Write for someone who has never heard of VNC or SSH.

- Say what it does for them, then the technical name if they must recognise it:
  "Screen-sharing password (VNC)", "Secure tunnel (SSH)".
- "Computer", not host or server, unless it really is the SSH server.
- Short sentences. Name the key: "Press F8", "Enter tries again".
- Errors say what happened, why it matters, and the one next step.
- No exclamation marks, no "please", no "successfully".
