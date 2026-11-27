package sa.app.panes;

import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;
import javax.swing.ButtonGroup;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import sa.app.AppContext;
import sa.app.globe.GlobePane;
import sa.app.globe.Symbols;
import sa.app.model.MapItem;
import sa.app.ui.PaneKit;
import sa.core.coord.CoordParser;
import sa.core.cot.Affiliation;
import sa.core.cot.CotBuilders;
import sa.core.cot.CotEvent;
import sa.core.geo.GeoPoint;

/**
 * Point Dropper: pick an affiliation, then click the map or type a position. Points are named the
 * way TAK clients name them, from the affiliation and the UTC time.
 */
public final class PointDropperPane {

    private static final DateTimeFormatter NAME_TIME = DateTimeFormatter.ofPattern("dd.HHmmss", Locale.ROOT)
        .withZone(ZoneOffset.UTC);

    private PointDropperPane() {
    }

    public static JComponent create(AppContext app) {
        PaneKit.Stack stack = new PaneKit.Stack();
        Affiliation[] choice = {Affiliation.HOSTILE};
        ButtonGroup group = new ButtonGroup();
        JPanel palette = new JPanel(new java.awt.GridLayout(2, 2, 4, 4));
        palette.setOpaque(false);
        for (Affiliation a : new Affiliation[] {Affiliation.HOSTILE, Affiliation.FRIEND, Affiliation.NEUTRAL,
            Affiliation.UNKNOWN}) {
            JToggleButton b = new JToggleButton(label(a), null, a == choice[0]);
            b.setIcon(new FrameSwatch(a));
            b.addActionListener(e -> choice[0] = a);
            group.add(b);
            palette.add(b);
        }
        JTextField prefix = new JTextField(10);
        prefix.setToolTipText("Leave empty to name points the TAK way (R.27.072540)");
        JTextField where = new JTextField(13);
        JLabel status = new JLabel(" ");

        Runnable[] arm = new Runnable[1];
        java.util.function.Consumer<GeoPoint> drop = p -> {
            drop(app, choice[0], prefix.getText().trim(), p);
            status.setText("Placed at " + sa.core.coord.Mgrs.format(p));
            arm[0].run();
        };
        arm[0] = () -> {
            GlobePane g = app.activeGlobe();
            if (g != null && app.docks.isOpen("pointdropper")) {
                g.armPick("Click the map to place a " + label(choice[0]).toLowerCase(Locale.ROOT)
                    + " point (Esc to stop)", drop);
            }
        };
        JPanel body = PaneKit.column();
        body.add(PaneKit.row(palette));
        body.add(PaneKit.row(new JLabel("Name prefix"), prefix));
        body.add(PaneKit.row(new JLabel("Location"), where, PaneKit.command("Place", "add_location_alt", () -> {
            try {
                drop.accept(CoordParser.parse(where.getText()));
            } catch (IllegalArgumentException ex) {
                status.setText("Cannot read that position: " + ex.getMessage());
            }
        })));
        body.add(PaneKit.row(PaneKit.command("Click on map", "location_searching", arm[0])));
        body.add(PaneKit.row(status));
        stack.add(new PaneKit.Section("Point Dropper", body));

        JPanel recent = new JPanel(new java.awt.BorderLayout());
        recent.setOpaque(false);
        recent.add(new ItemList(app, i -> i.origin() == MapItem.Origin.MINE && i.kind() == MapItem.Kind.MARKER));
        stack.add(new PaneKit.Section("Recently added", recent));

        app.docks.addListener((id, open) -> {
            if ("pointdropper".equals(id)) {
                if (open) {
                    arm[0].run();
                } else if (app.activeGlobe() != null) {
                    app.activeGlobe().cancelPick();
                }
            }
        });
        return stack.scroller();
    }

    public static void drop(AppContext app, Affiliation a, String prefix, GeoPoint p) {
        Instant now = Instant.now();
        String type = "a-" + a.code() + "-G";
        String name = (prefix.isEmpty() ? letter(a) : prefix) + "." + NAME_TIME.format(now);
        String uid = UUID.randomUUID().toString();
        CotEvent e = CotBuilders.marker(uid, type, name, p.latitude(), p.longitude(), "", app.comms.identity(), now);
        app.store.put(MapItem.from(e, MapItem.Origin.MINE));
        app.comms.publish(e);
    }

    private static String letter(Affiliation a) {
        return switch (a) {
            case HOSTILE -> "R";
            case FRIEND -> "F";
            case NEUTRAL -> "N";
            default -> "U";
        };
    }

    private static String label(Affiliation a) {
        return switch (a) {
            case HOSTILE -> "Hostile";
            case FRIEND -> "Friendly";
            case NEUTRAL -> "Neutral";
            default -> "Unknown";
        };
    }

    private record FrameSwatch(Affiliation a) implements javax.swing.Icon {
        @Override
        public void paintIcon(java.awt.Component c, Graphics g0, int x, int y) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Symbols.frame(g, a, x + 12, y + 11, 15);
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
