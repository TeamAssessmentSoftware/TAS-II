package sa.app.ui;

import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLaf;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import javax.swing.UIManager;

/** Installs FlatLaf dark with the active palette. Read the palette back with {@link #palette()}. */
public final class Theme {

    private static Palette palette = Palette.TAKX;

    private Theme() {
    }

    public static Palette palette() {
        return palette;
    }

    public static void install(Palette p) {
        palette = p;
        Map<String, String> d = new HashMap<>();
        d.put("@background", Palette.hex(p.background()));
        d.put("@foreground", Palette.hex(p.text()));
        d.put("@accentColor", Palette.hex(p.accent()));
        d.put("@selectionBackground", Palette.hex(p.accent()));
        d.put("@selectionForeground", Palette.hex(p.onAccent()));
        d.put("Component.focusColor", Palette.hex(p.accent()));
        d.put("Component.arc", "0");
        d.put("Button.arc", "0");
        d.put("TextComponent.arc", "0");
        d.put("Panel.background", Palette.hex(p.background()));
        d.put("PopupMenu.background", Palette.hex(p.chrome()));
        d.put("MenuItem.selectionBackground", Palette.hex(p.accent()));
        d.put("MenuItem.selectionForeground", Palette.hex(p.onAccent()));
        d.put("Separator.foreground", Palette.hex(p.line()));
        d.put("TabbedPane.selectedForeground", Palette.hex(p.accentBold()));
        d.put("TabbedPane.underlineColor", Palette.hex(p.accent()));
        d.put("TabbedPane.inactiveUnderlineColor", Palette.hex(p.line()));
        d.put("ScrollBar.width", "12");
        d.put("Tree.background", Palette.hex(p.background()));
        d.put("List.background", Palette.hex(p.background()));
        d.put("Table.background", Palette.hex(p.background()));
        d.put("ToolTip.background", Palette.hex(p.chrome()));
        FlatLaf.setGlobalExtraDefaults(d);
        FlatDarkLaf.setup();
        // labels and cells show outside text as typed, never as HTML
        UIManager.put("LabelUI", PlainLabelUI.class.getName());
        UIManager.put("defaultFont", pickFont());
        FlatLaf.updateUI();
    }

    // the TAKX look uses Arial/Segoe; fall back to whatever sans the system has
    private static Font pickFont() {
        Set<String> have = Set.of(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
        for (String name : new String[] {"Segoe UI", "Arial", "Liberation Sans", "Noto Sans", "DejaVu Sans"}) {
            if (have.contains(name)) {
                return new Font(name, Font.PLAIN, 12);
            }
        }
        return new Font(Font.SANS_SERIF, Font.PLAIN, 12);
    }
}
