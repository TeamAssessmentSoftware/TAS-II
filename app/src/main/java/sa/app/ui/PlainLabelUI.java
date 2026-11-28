package sa.app.ui;

import com.formdev.flatlaf.ui.FlatLabelUI;
import com.formdev.flatlaf.ui.FlatUIUtils;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.plaf.ComponentUI;

/**
 * Makes every label, and so every table, list and tree cell, show its text as typed. Swing renders any text
 * that starts with {@code <html>} as HTML, which can load images from the network: a callsign, chat message,
 * KML name or geocoder result from outside could then make TAS II contact a server of the sender's choosing.
 * Theme installs it; labels meant to be HTML come from {@link #html(String)}.
 */
public final class PlainLabelUI extends FlatLabelUI {

    private static final String HTML_DISABLE = "html.disable";

    private PlainLabelUI(boolean shared) {
        super(shared);
    }

    // FlatLaf's own factory pattern: one shared UI unless the label carries its own style
    public static ComponentUI createUI(JComponent c) {
        return FlatUIUtils.canUseSharedUI(c)
            ? FlatUIUtils.createSharedUI(PlainLabelUI.class, () -> new PlainLabelUI(true))
            : new PlainLabelUI(false);
    }

    @Override
    public void installUI(JComponent c) {
        if (c.getClientProperty(HTML_DISABLE) == null) {
            c.putClientProperty(HTML_DISABLE, Boolean.TRUE);
        }
        super.installUI(c);
    }

    /** A label that renders HTML, for our own markup only; escape anything that came from outside. */
    public static JLabel html(String html) {
        JLabel l = new JLabel();
        l.putClientProperty(HTML_DISABLE, Boolean.FALSE);
        l.setText(html);
        return l;
    }
}
