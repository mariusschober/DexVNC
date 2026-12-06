"""DexVNC line icons: one 24 x 24 grid, 1.75 strokes, round caps and joins.

Writes res/drawable/ic_<name>.xml (tinted with ?attr/colorControlNormal unless the user sets a tint)
and an SVG contact sheet for review. Usage: python3 icons.py <res/drawable dir> [<sheet.svg>]
"""
import math
import os
import sys

STROKE = 1.75


def gear():
    """Eight-tooth gear outline around (12, 12)."""
    points = []
    teeth = 8
    for i in range(teeth):
        a = 2 * math.pi * i / teeth
        for da, r in ((-0.30, 7.0), (-0.17, 9.6), (0.17, 9.6), (0.30, 7.0)):
            points.append((12 + r * math.cos(a + da), 12 + r * math.sin(a + da)))
    head, *rest = points
    return f"M{head[0]:.2f},{head[1]:.2f}" + "".join(f"L{x:.2f},{y:.2f}" for x, y in rest) + "Z"


def circle(cx, cy, r):
    return f"M{cx - r:g},{cy:g}a{r:g},{r:g} 0 1 0 {2 * r:g},0a{r:g},{r:g} 0 1 0 {-2 * r:g},0"


def rrect(x0, y0, x1, y1, r):
    return (
        f"M{x0 + r:g},{y0:g}H{x1 - r:g}a{r:g},{r:g} 0 0 1 {r:g},{r:g}V{y1 - r:g}a{r:g},{r:g} 0 0 1 {-r:g},{r:g}"
        f"H{x0 + r:g}a{r:g},{r:g} 0 0 1 {-r:g},{-r:g}V{y0 + r:g}a{r:g},{r:g} 0 0 1 {r:g},{-r:g}Z"
    )


DOT = "h0.01"

# name: (stroked path, filled path or None)
ICONS = {
    "add": ("M12,5v14M5,12h14", None),
    "arrow_back": ("M19,12H5M11,6l-6,6l6,6", None),
    "arrow_forward": ("M5,12h14M13,6l6,6l-6,6", None),
    "more": (None, circle(12, 5.5, 1.7) + circle(12, 12, 1.7) + circle(12, 18.5, 1.7)),
    "settings": (gear() + circle(12, 12, 3), None),
    "lock": (rrect(5, 10.5, 19, 20.5, 2.5) + "M8.5,10.5V8a3.5,3.5 0 0 1 7,0v2.5M12,14.5v2", None),
    "visibility": ("M2.5,12c2.2,-4.2 5.4,-6.5 9.5,-6.5s7.3,2.3 9.5,6.5c-2.2,4.2 -5.4,6.5 -9.5,6.5s-7.3,-2.3 -9.5,-6.5z"
                   + circle(12, 12, 3), None),
    "desktop": (rrect(3, 4, 21, 16, 2.5) + "M8.5,20h7M12,16v4", None),
    "fullscreen": ("M4,9V4h5M15,4h5v5M20,15v5h-5M9,20H4v-5", None),
    "fullscreen_exit": ("M9,4v5H4M15,4v5h5M20,15h-5v5M4,15h5v5", None),
    "keyboard": (rrect(2.5, 6, 21.5, 18, 2.5) + f"M6.5,10{DOT}M10,10{DOT}M14,10{DOT}M17.5,10{DOT}M8,14h8", None),
    "refresh": ("M19.5,12a7.5,7.5 0 1 1 -2.2,-5.3M19.5,4.5v4h-4", None),
    "power": ("M12,3.5v7.5M6.7,6.6a7.5,7.5 0 1 0 10.6,0", None),
    "speed": ("M4.6,17.5a8.5,8.5 0 1 1 14.8,0M12,14l3.8,-4.6M12,14" + DOT, None),
    "timer": (circle(12, 13.5, 7.5) + "M12,13.5V9.5M9.5,2.5h5M18.5,6.5l1.5,-1.5", None),
    "wifi": ("M2.5,9a14,14 0 0 1 19,0M5.6,12.4a9.5,9.5 0 0 1 12.8,0M8.8,15.8a5,5 0 0 1 6.4,0M12,19.2" + DOT, None),
    "wifi_off": ("M2.5,9a14,14 0 0 1 19,0M5.6,12.4a9.5,9.5 0 0 1 12.8,0M8.8,15.8a5,5 0 0 1 6.4,0M12,19.2" + DOT
                 + "M3.5,3.5l17,17", None),
    "key": (circle(7.5, 16.5, 4) + "M10.3,13.7L20,4M16.5,7.5l2.5,2.5M14,10l2,2", None),
    "shield": ("M12,3l7.5,3v5.5c0,4.6 -3.1,8.1 -7.5,9.5c-4.4,-1.4 -7.5,-4.9 -7.5,-9.5V6z" + "M9,12l2.2,2.2L15.2,10", None),
    "copy": (rrect(8.5, 8.5, 20, 20, 2.5) + "M15.5,8.5V6a2,2 0 0 0 -2,-2H6a2,2 0 0 0 -2,2v7.5a2,2 0 0 0 2,2h2.5", None),
    "share": (circle(17.5, 5.5, 2.5) + circle(6.5, 12, 2.5) + circle(17.5, 18.5, 2.5)
              + "M8.7,10.8l6.6,-4M8.7,13.2l6.6,4", None),
    "warning": ("M10.3,4.2L2.9,17.5a2,2 0 0 0 1.7,3h14.8a2,2 0 0 0 1.7,-3L13.7,4.2a2,2 0 0 0 -3.4,0z"
                "M12,9.5v4.5M12,17" + DOT, None),
    "error": (circle(12, 12, 9) + "M12,7.5v5.5M12,16.5" + DOT, None),
    "check_circle": (circle(12, 12, 9) + "M8,12.3l2.7,2.7L16,9.7", None),
    "repeat": ("M17,2.5l3,3l-3,3M20,5.5H9a4.5,4.5 0 0 0 -4.5,4.5v0.5M7,21.5l-3,-3l3,-3M4,18.5h11"
               "a4.5,4.5 0 0 0 4.5,-4.5v-0.5", None),
    "launch": ("M14,4h6v6M20,4l-8.5,8.5M18,14v4a2,2 0 0 1 -2,2H6a2,2 0 0 1 -2,-2V8a2,2 0 0 1 2,-2h4", None),
    "help": (circle(12, 12, 9) + "M9.5,9.3a2.6,2.6 0 1 1 3.8,2.3c-0.8,0.4 -1.3,1 -1.3,1.9v0.5M12,17" + DOT, None),
    "info": (circle(12, 12, 9) + "M12,11v5.5M12,7.8" + DOT, None),
    "close": ("M6,6l12,12M18,6L6,18", None),
    "edit": ("M4,20l1.2,-4.6L15.6,5a2.1,2.1 0 0 1 3,3L8.2,18.4zM13.5,7l3.5,3.5", None),
    "delete": ("M4,7h16M10,11v6M14,11v6M6,7l1,12.5a1.5,1.5 0 0 0 1.5,1.5h7a1.5,1.5 0 0 0 1.5,-1.5L18,7"
               "M9,7V4.5h6V7", None),
    "pin": ("M9,3.5h6M10,3.5v5.5l-3,3v2h10v-2l-3,-3V3.5M12,14v6.5", None),
    "server": (rrect(3, 3.5, 21, 10.5, 2.5) + rrect(3, 13.5, 21, 20.5, 2.5) + f"M7,7{DOT}M7,17{DOT}", None),
    "person": (circle(12, 8, 4) + "M4.5,20.5a7.5,7.5 0 0 1 15,0", None),
    "image": (rrect(3, 4.5, 21, 19.5, 2.5) + "M3.5,16.5l5,-5l4.5,4.5l2.5,-2.5l5,5" + circle(15.5, 9, 1.5), None),
    "fit": ("M14,4h6v6M20,4l-6,6M10,20H4v-6M4,20l6,-6", None),
    "chart": ("M5,20v-6M10,20V9M15,20v-8M20,20V5", None),
    "tunnel": ("M3,20V11a9,9 0 0 1 18,0v9M7.5,20v-8a4.5,4.5 0 0 1 9,0v8M3,20h18", None),
    "hand": ("M8,13V5.5a1.5,1.5 0 0 1 3,0V11M11,10.5V4a1.5,1.5 0 0 1 3,0v6.5M14,10.5V5.5a1.5,1.5 0 0 1 3,0v7"
             "M17,11a1.5,1.5 0 0 1 3,0v3a7,7 0 0 1 -7,7h-1a6,6 0 0 1 -5,-2.7L4.3,15.2a1.6,1.6 0 0 1 2.6,-1.8L8,15",
             None),
    "pointer": ("M6,3.5v14l3.6,-3.3l2.6,5.8l2.6,-1.1l-2.6,-5.7h5z", None),
}


# Small copies for chips and inline text (15 dp, a heavier stroke so they hold up at that size).
SMALL = {"chip_lock": "lock", "chip_visibility": "visibility", "chip_image": "image", "chip_arrow": "arrow_forward"}


def drawable(stroke, fill, size=24, weight=STROKE):
    paths = []
    if fill:
        paths.append(f'    <path android:fillColor="#FF000000" android:pathData="{fill}" />')
    if stroke:
        paths.append(
            f'    <path android:strokeColor="#FF000000" android:strokeWidth="{weight}" '
            f'android:strokeLineCap="round" android:strokeLineJoin="round" android:pathData="{stroke}" />'
        )
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<!-- Generated by docs/design/icons.py: edit the script, not this file. -->\n"
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        f'    android:width="{size}dp" android:height="{size}dp" android:viewportWidth="24" android:viewportHeight="24"\n'
        '    android:tint="?attr/colorControlNormal">\n' + "\n".join(paths) + "\n</vector>\n"
    )


def sheet(path):
    cols, cell = 8, 48
    rows = math.ceil(len(ICONS) / cols)
    out = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{cols * cell * 3}" height="{rows * (cell + 14) * 3}" '
           f'viewBox="0 0 {cols * cell} {rows * (cell + 14)}"><rect width="100%" height="100%" fill="#171B23"/>']
    for i, (name, (stroke, fill)) in enumerate(ICONS.items()):
        x, y = (i % cols) * cell + 12, (i // cols) * (cell + 14) + 8
        out.append(f'<g transform="translate({x},{y})">')
        if fill:
            out.append(f'<path d="{fill}" fill="#E6E9F0"/>')
        if stroke:
            out.append(f'<path d="{stroke}" fill="none" stroke="#E6E9F0" stroke-width="{STROKE}" '
                       f'stroke-linecap="round" stroke-linejoin="round"/>')
        out.append(f'<text x="12" y="34" font-size="5" fill="#A8B0BF" text-anchor="middle" '
                   f'font-family="Helvetica">{name}</text></g>')
    out.append("</svg>")
    with open(path, "w") as f:
        f.write("\n".join(out))


if __name__ == "__main__":
    target = sys.argv[1]
    for name, (stroke, fill) in ICONS.items():
        with open(os.path.join(target, f"ic_{name}.xml"), "w") as f:
            f.write(drawable(stroke, fill))
    for small, name in SMALL.items():
        with open(os.path.join(target, f"ic_{small}.xml"), "w") as f:
            f.write(drawable(*ICONS[name], size=15, weight=2.2))
    if len(sys.argv) > 2:
        sheet(sys.argv[2])
    print(len(ICONS), "icons")
