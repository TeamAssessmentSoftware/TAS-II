package sa.app.panes;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ListSelectionModel;
import sa.app.AppContext;
import sa.app.globe.GlobePane;
import sa.app.ui.PaneKit;
import sa.engine.CameraState;

/** Saved map views, added from the Maps tab and listed in the Favorites pane. */
public final class FavoritesPane {

    /** A named camera view kept for this user or for the open project only. */
    public record View(String name, double latitude, double longitude, double height, double heading, double pitch,
                       boolean project) {
        @Override
        public String toString() {
            return project ? name + "  (project)" : name;
        }
    }

    private static final String KEY = "favorites.views";
    private static final Gson GSON = new Gson();
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    private FavoritesPane() {
    }

    /** Asks for a name and saves the active workspace's view. */
    public static void addCurrent(AppContext app, Component parent) {
        GlobePane g = app.activeGlobe();
        if (g == null || g.controller() == null) {
            return;
        }
        CameraState s = g.controller().state();
        List<View> views = load(app);
        edit(parent, "Add Favorite", new View("View " + (views.size() + 1), s.latitude(), s.longitude(), s.height(),
            s.heading(), s.pitch(), false)).ifPresent(v -> {
                views.add(v);
                save(app, views);
                app.notify("Saved the view " + v.name() + " to Favorites");
            });
    }

    /** Opens Manage Favorites in its own window. */
    public static void manage(AppContext app, Component parent) {
        javax.swing.JDialog d = new javax.swing.JDialog(javax.swing.SwingUtilities.getWindowAncestor(parent),
            "Manage Favorites");
        d.setModalityType(java.awt.Dialog.ModalityType.MODELESS);
        JComponent body = create(app);
        body.setPreferredSize(new java.awt.Dimension(420, 360));
        d.setContentPane(body);
        d.pack();
        d.setLocationRelativeTo(parent);
        d.setVisible(true);
    }

    // Asks for a view's name, place, elevation, heading, tilt and scope until they are valid or canceled.
    private static java.util.Optional<View> edit(Component parent, String title, View start) {
        javax.swing.JTextField name = new javax.swing.JTextField(start.name(), 20);
        javax.swing.JTextField where = new javax.swing.JTextField(sa.core.coord.CoordFormat.MGRS.format(start.latitude(),
            start.longitude()), 20);
        javax.swing.JSpinner height = spinner(start.height(), 1, 50_000_000, 100);
        javax.swing.JSpinner heading = spinner(((start.heading() % 360) + 360) % 360, 0, 359.9, 1);
        javax.swing.JSpinner tilt = spinner(Math.max(0, Math.min(90, start.pitch() + 90)), 0, 90, 1);
        javax.swing.JComboBox<String> scope = new javax.swing.JComboBox<>(new String[] {"User", "Project"});
        scope.setSelectedIndex(start.project() ? 1 : 0);
        PaneKit.focusWhenShown(name);
        JPanel form = PaneKit.column();
        for (Object[] row : new Object[][] {{"Name", name}, {"Location", where}, {"Elevation (m)", height},
            {"Heading (°T)", heading}, {"Tilt (°)", tilt}, {"Save for", scope}}) {
            form.add(PaneKit.stretch(new javax.swing.JLabel((String) row[0]), new JComponent[] {(JComponent) row[1]}));
        }
        while (JOptionPane.showConfirmDialog(parent, form, title, JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            try {
                sa.core.geo.GeoPoint p = sa.core.coord.CoordParser.parse(where.getText());
                if (name.getText().isBlank()) {
                    throw new IllegalArgumentException("Enter a name");
                }
                return java.util.Optional.of(new View(name.getText().strip(), p.latitude(), p.longitude(),
                    ((Number) height.getValue()).doubleValue(), ((Number) heading.getValue()).doubleValue(),
                    ((Number) tilt.getValue()).doubleValue() - 90, scope.getSelectedIndex() == 1));
            } catch (IllegalArgumentException ex) {
                JOptionPane.showMessageDialog(parent, ex.getMessage() == null || ex.getMessage().isBlank()
                    ? "Cannot read that location" : ex.getMessage(), title, JOptionPane.WARNING_MESSAGE);
            }
        }
        return java.util.Optional.empty();
    }

    private static javax.swing.JSpinner spinner(double value, double low, double high, double step) {
        javax.swing.JSpinner sp = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(
            Math.max(low, Math.min(high, value)), low, high, step));
        sp.setEditor(new javax.swing.JSpinner.NumberEditor(sp, "0.#"));
        return sp;
    }

    public static JComponent create(AppContext app) {
        DefaultListModel<View> model = new DefaultListModel<>();
        Runnable reload = () -> {
            model.clear();
            load(app).forEach(model::addElement);
        };
        reload.run();
        LISTENERS.add(() -> javax.swing.SwingUtilities.invokeLater(reload));
        app.projects.onName(n -> javax.swing.SwingUtilities.invokeLater(reload));
        JList<View> list = new JList<>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JButton go = new JButton("Go To");
        go.addActionListener(e -> goTo(app, list.getSelectedValue()));
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    goTo(app, list.getSelectedValue());
                }
            }
        });
        JButton rename = new JButton("Edit");
        rename.addActionListener(e -> {
            int i = list.getSelectedIndex();
            if (i < 0) {
                return;
            }
            List<View> views = load(app);
            edit(list, "Edit Favorite", views.get(i)).ifPresent(v -> {
                views.set(i, v);
                save(app, views);
            });
        });
        JButton delete = new JButton("Delete");
        delete.addActionListener(e -> {
            int i = list.getSelectedIndex();
            if (i >= 0) {
                List<View> views = load(app);
                views.remove(i);
                save(app, views);
            }
        });
        JButton add = new JButton("Add");
        add.setToolTipText("Save the active workspace's view");
        add.addActionListener(e -> addCurrent(app, list));
        JPanel page = new JPanel(new BorderLayout(0, 6));
        page.setBorder(BorderFactory.createEmptyBorder(8, 6, 8, 6));
        page.add(PaneKit.row(go, rename, delete, add), BorderLayout.NORTH);
        page.add(new JScrollPane(list), BorderLayout.CENTER);
        page.add(PaneKit.hint("Double-click a view to fly the active workspace there."), BorderLayout.SOUTH);
        return page;
    }

    /** Saved views for this user and the open project, user views first. */
    public static List<View> views(AppContext app) {
        return load(app);
    }

    /** Runs the listener whenever the saved views or the open project change. */
    public static void onChange(AppContext app, Runnable listener) {
        LISTENERS.add(listener);
        app.projects.onName(n -> listener.run());
    }

    /** Flies the active workspace to a saved view. */
    public static void goTo(AppContext app, View v) {
        GlobePane g = app.activeGlobe();
        if (v != null && g != null && g.controller() != null) {
            CameraState now = g.controller().state();
            g.controller().flyTo(new CameraState(v.latitude(), v.longitude(), v.height(), v.heading(), v.pitch(),
                now.fovY()), 1_500);
        }
    }

    // User views first, then the open project's.
    private static List<View> load(AppContext app) {
        List<View> out = new ArrayList<>(read(app.settings.get(KEY, "[]"), false));
        out.addAll(read(app.settings.get(projectKey(app), "[]"), true));
        return out;
    }

    private static List<View> read(String json, boolean project) {
        try {
            View[] views = GSON.fromJson(json, View[].class);
            List<View> out = new ArrayList<>();
            for (View v : views == null ? new View[0] : views) {
                out.add(new View(v.name(), v.latitude(), v.longitude(), v.height(), v.heading(), v.pitch(), project));
            }
            return out;
        } catch (JsonParseException e) {
            return new ArrayList<>();
        }
    }

    private static void save(AppContext app, List<View> views) {
        app.settings.set(KEY, GSON.toJson(views.stream().filter(v -> !v.project()).toList()));
        app.settings.set(projectKey(app), GSON.toJson(views.stream().filter(View::project).toList()));
        LISTENERS.forEach(Runnable::run);
    }

    private static String projectKey(AppContext app) {
        return KEY + ".project." + app.projects.current().getFileName();
    }
}
