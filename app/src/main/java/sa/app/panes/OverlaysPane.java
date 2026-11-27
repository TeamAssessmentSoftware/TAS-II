package sa.app.panes;

import java.awt.BorderLayout;
import javax.swing.JComponent;
import javax.swing.JPanel;
import sa.app.AppContext;
import sa.app.model.MapItem;
import sa.app.ui.PaneKit;

/** Everything on the map, grouped as TAKX's Overlays pane groups it. */
public final class OverlaysPane {

    private OverlaysPane() {
    }

    public static JComponent create(AppContext app) {
        PaneKit.Stack stack = new PaneKit.Stack();
        add(stack, app, "Contacts", i -> i.kind() == MapItem.Kind.CONTACT);
        add(stack, app, "Markers", i -> i.kind() == MapItem.Kind.MARKER);
        add(stack, app, "Spots and pointers", i -> i.kind() == MapItem.Kind.SPOT);
        return stack.scroller();
    }

    private static void add(PaneKit.Stack stack, AppContext app, String name,
                            java.util.function.Predicate<MapItem> filter) {
        ItemList list = new ItemList(app, filter);
        JPanel body = new JPanel(new BorderLayout());
        body.setOpaque(false);
        body.add(list, BorderLayout.CENTER);
        PaneKit.Section section = new PaneKit.Section(name + " (" + list.itemCount() + ")", body);
        app.store.addListener((item, removed) -> section.setTitle(name + " (" + list.itemCount() + ")"));
        stack.add(section);
    }
}
