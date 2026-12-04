package sa.app.ui.dock;

import java.util.function.Supplier;
import javax.swing.JComponent;

/** Dockable pane whose content is built when first opened. */
public record Pane(String id, String title, String icon, Side side, Supplier<JComponent> content) {

    public enum Side { LEFT, RIGHT, BOTTOM }
}
