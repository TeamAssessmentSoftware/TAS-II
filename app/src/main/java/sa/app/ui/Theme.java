package sa.app.ui;

import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLaf;
import java.awt.Font;
import java.util.HashMap;
import java.util.Map;
import javax.swing.UIManager;

/** Installs FlatLaf dark with the active palette. */
public final class Theme {

    private static Palette palette = Palette.TAKX;

    private static float base = 12f;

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
        // Show label text as typed, never as HTML.
        UIManager.put("LabelUI", PlainLabelUI.class.getName());
        Font f = UIManager.getFont("defaultFont");
        base = f != null ? f.getSize2D() : 12f;
        Keys.enterPressesButtons();
        FlatLaf.updateUI();
    }

    /** Scales a font size laid out against a 12 pixel base to the platform's UI font. */
    public static float size(float designed) {
        return designed * base / 12f;
    }
}
