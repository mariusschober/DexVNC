"""DexVNC palette: Material 3 colour roles for light and dark, with WCAG contrast checks."""

DARK = dict(
    primary="#9DB8FF", onPrimary="#0A1F57", primaryContainer="#24408F", onPrimaryContainer="#DDE5FF",
    secondary="#BBC5E3", onSecondary="#253048", secondaryContainer="#2C3650", onSecondaryContainer="#D9E1FA",
    tertiary="#C9B8FF", onTertiary="#2D1870", tertiaryContainer="#44308F", onTertiaryContainer="#E8DFFF",
    error="#FFB4AB", onError="#690005", errorContainer="#8C1D18", onErrorContainer="#FFDAD6",
    background="#0E1117", onBackground="#E6E9F0",
    surface="#0E1117", onSurface="#E6E9F0", onSurfaceVariant="#A8B0BF",
    surfaceContainerLowest="#090B10", surfaceContainerLow="#13161D", surfaceContainer="#171B23",
    surfaceContainerHigh="#1D222B", surfaceContainerHighest="#252B36", surfaceVariant="#252B36",
    surfaceBright="#2E3440", surfaceDim="#0E1117",
    outline="#687183", outlineVariant="#2C323D",
    inverseSurface="#E6E9F0", inverseOnSurface="#1B1F27", inversePrimary="#3461D9",
    success="#5EDB98", onSuccess="#00391D", warning="#FFC961",
)

LIGHT = dict(
    primary="#2F5BD3", onPrimary="#FFFFFF", primaryContainer="#DCE5FF", onPrimaryContainer="#0A1F57",
    secondary="#555F78", onSecondary="#FFFFFF", secondaryContainer="#DCE2F6", onSecondaryContainer="#131C30",
    tertiary="#6447D1", onTertiary="#FFFFFF", tertiaryContainer="#E8DFFF", onTertiaryContainer="#21005E",
    error="#BA1A1A", onError="#FFFFFF", errorContainer="#FFDAD6", onErrorContainer="#410002",
    background="#F6F7FB", onBackground="#161A22",
    surface="#F6F7FB", onSurface="#161A22", onSurfaceVariant="#4A5160",
    surfaceContainerLowest="#FFFFFF", surfaceContainerLow="#F0F2F8", surfaceContainer="#EAEDF4",
    surfaceContainerHigh="#E4E7EF", surfaceContainerHighest="#DEE2EA", surfaceVariant="#DEE2EA",
    surfaceBright="#F6F7FB", surfaceDim="#D7DBE3",
    outline="#767E8E", outlineVariant="#C5CAD5",
    inverseSurface="#2B3039", inverseOnSurface="#EEF0F6", inversePrimary="#9DB8FF",
    success="#0E7341", onSuccess="#FFFFFF", warning="#9A6400",
)


def lum(hex_color):
    def channel(c):
        c = int(c, 16) / 255
        return c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4
    h = hex_color.lstrip("#")
    r, g, b = (channel(h[i:i + 2]) for i in (0, 2, 4))
    return 0.2126 * r + 0.7152 * g + 0.0722 * b


def contrast(a, b):
    la, lb = sorted((lum(a), lum(b)), reverse=True)
    return (la + 0.05) / (lb + 0.05)


PAIRS = [
    ("onPrimary", "primary", 4.5), ("onPrimaryContainer", "primaryContainer", 4.5),
    ("onSecondaryContainer", "secondaryContainer", 4.5), ("onTertiaryContainer", "tertiaryContainer", 4.5),
    ("onErrorContainer", "errorContainer", 4.5), ("onError", "error", 4.5),
    ("onSurface", "surface", 7), ("onSurfaceVariant", "surface", 4.5),
    ("onSurfaceVariant", "surfaceContainer", 4.5), ("onSurfaceVariant", "surfaceContainerHighest", 4.5),
    ("primary", "surface", 4.5), ("primary", "surfaceContainer", 4.5), ("primary", "surfaceContainerHigh", 4.5),
    ("error", "surfaceContainer", 4.5), ("success", "surfaceContainer", 4.5), ("warning", "surfaceContainer", 3),
    ("onSuccess", "success", 4.5),
    ("outline", "surfaceContainer", 3), ("inverseOnSurface", "inverseSurface", 4.5),
]

if __name__ == "__main__":
    bad = 0
    for name, roles in (("dark", DARK), ("light", LIGHT)):
        for fg, bg, need in PAIRS:
            ratio = contrast(roles[fg], roles[bg])
            flag = "" if ratio >= need else "   <-- below %.1f" % need
            bad += bool(flag)
            print(f"{name:5} {fg:22} on {bg:24} {ratio:5.2f}{flag}")
    print("failures:", bad)
