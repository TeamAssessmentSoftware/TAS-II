package sa.app.ui;

import java.awt.Color;

/** The colours a theme is made of. See docs/UX.md for where each is used. */
public record Palette(
    String name,
    Color background,
    Color backgroundLighter,
    Color chrome,
    Color line,
    Color accent,
    Color accentBold,
    Color onAccent,
    Color icon,
    Color text,
    Color textDim,
    Color alert,
    Color ok,
    Color warn,
    Color cyan) {

    public static final Palette TAKX = new Palette("TAKX",
        new Color(0x252526), new Color(0x2D2D30), new Color(0x252526), new Color(0x3F3F46),
        new Color(0xDAD4BC), new Color(0xFFE35E), new Color(0x000000), new Color(0xFFFFFF),
        new Color(0xFFFFFF), new Color(0xA8A8A8), new Color(0xF52D2D), new Color(0x6EB84B),
        new Color(0xE5C321), new Color(0x00FFFF));

    public static final Palette TAS_BLUE = new Palette("TAS Blue",
        new Color(0x252526), new Color(0x2D2D30), new Color(0x1B1B1C), new Color(0x3F3F46),
        new Color(0x007ACC), new Color(0x0097FB), new Color(0xFFFFFF), new Color(0xFFFFFF),
        new Color(0xFFFFFF), new Color(0xA8A8A8), new Color(0xFF2D2D), new Color(0x00B050),
        new Color(0xE5C321), new Color(0x00FFFF));

    public static Palette byName(String name) {
        return TAS_BLUE.name.equalsIgnoreCase(name) ? TAS_BLUE : TAKX;
    }

    public static String hex(Color c) {
        return String.format("#%06X", c.getRGB() & 0xFFFFFF);
    }
}
