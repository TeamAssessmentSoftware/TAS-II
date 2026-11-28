package sa.app.ui;

import com.formdev.flatlaf.ui.FlatLabelUI;
import com.formdev.flatlaf.ui.FlatUIUtils;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.plaf.ComponentUI;

/** Label UI that shows text as typed, so outside text cannot render as HTML. */
public final class PlainLabelUI extends FlatLabelUI {

    private static final String HTML_DISABLE = "html.disable";

    private PlainLabelUI(boolean shared) {
        super(shared);
    }

    // Shares one UI unless the label has its own style.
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

    /** Makes a wrapping HTML label, for our own markup only. */
    public static JLabel html(String html) {
        return new WrapLabel(html);
    }
}
