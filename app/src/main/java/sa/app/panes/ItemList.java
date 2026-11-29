package sa.app.panes;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.Icon;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.ListCellRenderer;
import sa.app.AppContext;
import sa.app.globe.GlobePane;
import sa.app.globe.Symbols;
import sa.app.model.MapItem;
import sa.app.ui.Theme;
import sa.core.coord.CoordFormat;
import sa.core.cot.Affiliation;
import sa.core.geo.Geodesy;

/** List of map items with symbol, MGRS, range and bearing. */
final class ItemList extends JList<MapItem> {

    private final AppContext app;
    private final Predicate<MapItem> filter;
    private final DefaultListModel<MapItem> model = new DefaultListModel<>();

    ItemList(AppContext app, Predicate<MapItem> filter) {
        this.app = app;
        this.filter = filter;
        setModel(model);
        setCellRenderer(new Renderer());
        setVisibleRowCount(6);
        setBackground(Theme.palette().background());
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                MapItem item = getSelectedValue();
                if (item == null) {
                    return;
                }
                app.store.select(item.uid());
                GlobePane g = app.activeGlobe();
                if (g != null && g.controller() != null) {
                    g.controller().lookAt(item.position(), Math.min(g.controller().state().height(), 20_000));
                }
            }
        });
        app.store.addListener((item, removed) -> refresh());
        refresh();
    }

    int itemCount() {
        return model.size();
    }

    void refresh() {
        List<MapItem> items = app.store.all().stream().filter(filter).toList();
        MapItem sel = getSelectedValue();
        model.clear();
        items.forEach(model::addElement);
        if (sel != null) {
            setSelectedValue(app.store.get(sel.uid()).orElse(null), false);
        }
    }

    private final class Renderer extends JPanel implements ListCellRenderer<MapItem> {
        private final JLabel title = new JLabel();
        private final JLabel detail = new JLabel();

        Renderer() {
            super(new BorderLayout(6, 0));
            setBorder(BorderFactory.createEmptyBorder(3, 4, 3, 4));
            JPanel text = new JPanel(new BorderLayout());
            text.setOpaque(false);
            title.setFont(title.getFont().deriveFont(java.awt.Font.BOLD));
            detail.setFont(detail.getFont().deriveFont(Theme.size(11f)));
            text.add(title, BorderLayout.NORTH);
            text.add(detail, BorderLayout.SOUTH);
            add(text, BorderLayout.CENTER);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends MapItem> list, MapItem v, int index,
                                                      boolean selected, boolean focus) {
            removeAll();
            add(new JLabel(new FrameIcon(v.affiliation())), BorderLayout.WEST);
            JPanel text = new JPanel(new BorderLayout());
            text.setOpaque(false);
            text.add(title, BorderLayout.NORTH);
            text.add(detail, BorderLayout.SOUTH);
            add(text, BorderLayout.CENTER);
            title.setText(v.title());
            String where = CoordFormat.MGRS.format(v.position());
            String rb = app.self.position() == null ? "" : rangeBearing(Geodesy.inverse(app.self.position(), v.position()));
            detail.setText(where + (rb.isEmpty() ? "" : "   " + rb));
            setBackground(selected ? Theme.palette().line() : Theme.palette().background());
            title.setForeground(Theme.palette().text());
            detail.setForeground(Theme.palette().textDim());
            return this;
        }
    }

    /** Distance in miles, with two decimals under ten miles. */
    static String distance(double meters) {
        double mi = meters / 1609.344;
        return String.format(Locale.ROOT, mi < 10 ? "%.2f mi" : "%.0f mi", mi);
    }

    static String rangeBearing(Geodesy.Inverse r) {
        double mi = r.distanceMeters() / 1609.344;
        return String.format(Locale.ROOT, mi < 10 ? "%.2f mi %03.0f°T" : "%.0f mi %03.0f°T", mi, r.initialBearing());
    }

    private record FrameIcon(Affiliation a) implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g0, int x, int y) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Symbols.frame(g, a, x + 12, y + 11, 14);
            g.dispose();
        }

        @Override
        public int getIconWidth() {
            return 24;
        }

        @Override
        public int getIconHeight() {
            return 22;
        }
    }
}
