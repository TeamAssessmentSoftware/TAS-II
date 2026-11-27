package sa.app.ui.dock;

import java.util.function.Supplier;
import javax.swing.JComponent;

/** A dockable pane. Its content is built the first time it opens. */
public record Pane(String id, String title, String icon, Side side, Supplier<JComponent> content) {

    public enum Side { LEFT, RIGHT, BOTTOM }
}
