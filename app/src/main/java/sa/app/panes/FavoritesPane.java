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

    /** A named camera view. */
    public record View(String name, double latitude, double longitude, double height, double heading, double pitch) {
        @Override
        public String toString() {
            return name;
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
        Object name = JOptionPane.showInputDialog(parent, "Name for this view", "Add Favorite",
            JOptionPane.PLAIN_MESSAGE, null, null, "View " + (views.size() + 1));
        if (name == null || name.toString().isBlank()) {
            return;
        }
        views.add(new View(name.toString().strip(), s.latitude(), s.longitude(), s.height(), s.heading(), s.pitch()));
        save(app, views);
        app.notify("Saved the view " + name.toString().strip() + " to Favorites");
    }

    public static JComponent create(AppContext app) {
        DefaultListModel<View> model = new DefaultListModel<>();
        Runnable reload = () -> {
            model.clear();
            load(app).forEach(model::addElement);
        };
        reload.run();
        LISTENERS.add(() -> javax.swing.SwingUtilities.invokeLater(reload));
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
        JButton rename = new JButton("Rename");
        rename.addActionListener(e -> {
            int i = list.getSelectedIndex();
            if (i < 0) {
                return;
            }
            List<View> views = load(app);
            View v = views.get(i);
            Object name = JOptionPane.showInputDialog(list, "New name", "Rename Favorite", JOptionPane.PLAIN_MESSAGE,
                null, null, v.name());
            if (name != null && !name.toString().isBlank()) {
                views.set(i, new View(name.toString().strip(), v.latitude(), v.longitude(), v.height(), v.heading(),
                    v.pitch()));
                save(app, views);
            }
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

    private static void goTo(AppContext app, View v) {
        GlobePane g = app.activeGlobe();
        if (v != null && g != null && g.controller() != null) {
            CameraState now = g.controller().state();
            g.controller().flyTo(new CameraState(v.latitude(), v.longitude(), v.height(), v.heading(), v.pitch(),
                now.fovY()), 1_500);
        }
    }

    private static List<View> load(AppContext app) {
        try {
            View[] views = GSON.fromJson(app.settings.get(KEY, "[]"), View[].class);
            return views == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(views));
        } catch (JsonParseException e) {
            return new ArrayList<>();
        }
    }

    private static void save(AppContext app, List<View> views) {
        app.settings.set(KEY, GSON.toJson(views));
        LISTENERS.forEach(Runnable::run);
    }
}
