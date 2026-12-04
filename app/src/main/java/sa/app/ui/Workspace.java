package sa.app.ui;

import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import sa.app.globe.GlobePane;
import sa.app.model.MapItemStore;
import sa.app.model.Self;
import sa.engine.CameraState;
import sa.engine.GlobeEngine;
import sa.engine.GlobeView;

/** The globe workspace with one or two globes side by side. */
public final class Workspace extends JPanel {

    public static final int MAX_GLOBES = 2;

    private final GlobeEngine engine;
    private final String failure;
    private final MapItemStore store;
    private final Self self;
    private final sa.app.model.Drawings drawings;
    private final List<Holder> globes = new ArrayList<>();
    private final List<Consumer<GlobePane>> created = new CopyOnWriteArrayList<>();
    private final List<Runnable> changed = new CopyOnWriteArrayList<>();
    private final List<java.util.function.Consumer<Boolean>> enlargeListeners = new CopyOnWriteArrayList<>();
    private final java.util.Map<Holder, javax.swing.JFrame> windows = new java.util.HashMap<>();
    private Holder active;
    private Holder enlarged;

    public Workspace(GlobeEngine engine, String failure, MapItemStore store, Self self, sa.app.model.Drawings drawings) {
        super(new BorderLayout());
        this.engine = engine;
        this.failure = failure;
        this.store = store;
        this.self = self;
        this.drawings = drawings;
        setBackground(Theme.palette().chrome());
    }

    /** Runs an action for every globe, now and later. */
    public void onGlobe(Consumer<GlobePane> c) {
        created.add(c);
        globes.forEach(h -> c.accept(h.pane));
    }

    public void onChange(Runnable r) {
        changed.add(r);
    }

    /** Runs an action with true when a workspace fills the window and false when it goes back. */
    public void onEnlarge(Consumer<Boolean> c) {
        enlargeListeners.add(c);
    }

    /** Moves the focused workspace into its own window, or back into the main window. */
    public void toggleDetachedActive() {
        if (active != null) {
            toggleDetached(active);
        }
    }

    /** Makes the focused workspace fill the main window, or puts the panels back. */
    public void toggleEnlargedActive() {
        if (active != null) {
            toggleEnlarged(active);
        }
    }

    /** Whether a globe is in its own window. */
    public boolean isDetached(GlobePane pane) {
        return windows.keySet().stream().anyMatch(h -> h.pane == pane);
    }

    /** Whether a workspace fills the main window. */
    public boolean isEnlarged() {
        return enlarged != null;
    }

    public GlobePane addGlobe() {
        if (globes.size() >= MAX_GLOBES) {
            return globes.get(globes.size() - 1).pane;
        }
        // A new globe opens on the whole Earth above the focused globe's spot.
        CameraState start = active == null || active.pane.controller() == null
            ? CameraState.lookingDown(39.5, -98.35, 9_000_000)
            : CameraState.lookingDown(active.pane.controller().state().latitude(),
                active.pane.controller().state().longitude(), 15_000_000);
        GlobeView view = engine == null ? null : engine.createView(start);
        GlobePane pane = new GlobePane(view, failure, store, self, drawings);
        Holder h = new Holder(globes.size() + 1, pane);
        globes.add(h);
        pane.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                activate(h);
            }
        });
        created.forEach(c -> c.accept(pane));
        rebuild();
        activate(h);
        return pane;
    }

    public void closeGlobe(GlobePane pane) {
        if (globes.size() <= 1) {
            return;
        }
        Holder h = globes.stream().filter(x -> x.pane == pane).findFirst().orElse(null);
        if (h == null) {
            return;
        }
        if (windows.containsKey(h)) {
            attach(h);
        }
        if (enlarged == h) {
            setEnlarged(null);
        }
        globes.remove(h);
        if (pane.view() != null) {
            pane.view().close();
        }
        for (int i = 0; i < globes.size(); i++) {
            globes.get(i).setNumber(i + 1);
        }
        rebuild();
        activate(globes.get(0));
    }

    public List<GlobePane> globes() {
        return globes.stream().map(h -> h.pane).toList();
    }

    public GlobePane active() {
        return active == null ? null : active.pane;
    }

    private void toggleDetached(Holder h) {
        if (windows.containsKey(h)) {
            attach(h);
        } else {
            detach(h);
        }
    }

    // Moves a workspace into a window of its own that can go on another screen.
    private void detach(Holder h) {
        if (enlarged == h) {
            setEnlarged(null);
        }
        java.awt.Rectangle at = h.isShowing()
            ? new java.awt.Rectangle(h.getLocationOnScreen(), h.getSize()) : new java.awt.Rectangle(100, 100, 900, 600);
        java.awt.Window owner = javax.swing.SwingUtilities.getWindowAncestor(this);
        javax.swing.JFrame w = new javax.swing.JFrame(sa.app.Product.NAME + " " + h.title.getText());
        if (owner != null) {
            w.setIconImages(owner.getIconImages());
        }
        w.setDefaultCloseOperation(javax.swing.WindowConstants.DO_NOTHING_ON_CLOSE);
        w.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                attach(h);
            }

            @Override
            public void windowActivated(java.awt.event.WindowEvent e) {
                activate(h);
            }
        });
        windows.put(h, w);
        rebuild();
        w.getRootPane().registerKeyboardAction(e -> attach(h), sa.app.ui.dock.DockManager.DETACH_KEY,
            JComponent.WHEN_IN_FOCUSED_WINDOW);
        w.getRootPane().registerKeyboardAction(e -> toggleEnlarged(h), sa.app.ui.dock.DockManager.ENLARGE_KEY,
            JComponent.WHEN_IN_FOCUSED_WINDOW);
        w.setContentPane(h);
        h.refreshButtons();
        w.setBounds(at.x + 40, at.y + 40, Math.max(480, at.width), Math.max(360, at.height));
        w.setVisible(true);
    }

    // Puts a workspace from its own window back beside the others.
    private void attach(Holder h) {
        javax.swing.JFrame w = windows.remove(h);
        if (w == null) {
            return;
        }
        w.setContentPane(new JPanel());
        w.dispose();
        h.refreshButtons();
        rebuild();
    }

    // Fills the main window with one workspace, or maximizes its own window when it has one.
    private void toggleEnlarged(Holder h) {
        javax.swing.JFrame w = windows.get(h);
        if (w != null) {
            w.setExtendedState(w.getExtendedState() ^ java.awt.Frame.MAXIMIZED_BOTH);
            return;
        }
        setEnlarged(enlarged == h ? null : h);
    }

    private void setEnlarged(Holder h) {
        boolean was = enlarged != null;
        enlarged = h;
        globes.forEach(Holder::refreshButtons);
        rebuild();
        if (was != (h != null)) {
            enlargeListeners.forEach(c -> c.accept(h != null));
        }
    }
    private void activate(Holder h) {
        active = h;
        for (Holder g : globes) {
            g.setActive(g == h);
        }
        fire();
    }

    private void rebuild() {
        removeAll();
        List<Holder> here = enlarged != null ? List.of(enlarged)
            : globes.stream().filter(h -> !windows.containsKey(h)).toList();
        if (here.isEmpty()) {
            JLabel away = new JLabel("The workspace is in its own window. Press Ctrl+E there to put it back.",
                JLabel.CENTER);
            away.setForeground(Theme.palette().textDim());
            add(away, BorderLayout.CENTER);
        } else if (here.size() == 1) {
            add(here.get(0), BorderLayout.CENTER);
        } else {
            JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                here.get(0), here.get(1));
            split.setResizeWeight(0.5);
            split.setDividerSize(5);
            split.setBorder(null);
            split.setContinuousLayout(true);
            add(split, BorderLayout.CENTER);
            javax.swing.SwingUtilities.invokeLater(() -> split.setDividerLocation(0.5));
        }
        revalidate();
        repaint();
        fire();
    }

    private void fire() {
        changed.forEach(Runnable::run);
    }

    private final class Holder extends JPanel {
        final GlobePane pane;
        private final JLabel title = new JLabel();
        private final JPanel bar = new JPanel(new BorderLayout());
        private final JPanel tab = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        private final JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 2));
        private JLabel closeLabel;
        private int number;

        Holder(int number, GlobePane pane) {
            super(new BorderLayout());
            this.pane = pane;
            Palette p = Theme.palette();
            // Tab strip above each globe.
            bar.setBackground(p.chrome());
            bar.setBorder(BorderFactory.createEmptyBorder(1, 0, 1, 4));
            tab.setBackground(p.accent());
            tab.setBorder(BorderFactory.createEmptyBorder(3, 10, 3, 8));
            title.setFont(title.getFont().deriveFont(Font.PLAIN, Theme.size(12f)));
            title.setForeground(p.onAccent());
            title.setIcon(Icons.get("public", 14, p.onAccent()));
            tab.add(title);
            bar.add(tab, BorderLayout.WEST);
            right.setOpaque(false);
            JLabel close = new JLabel(Icons.get("close", 13, p.onAccent()));
            close.setToolTipText("Close this workspace");
            close.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            close.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    closeGlobe(pane);
                }
            });
            Keys.clickable(close, () -> closeGlobe(pane));
            tab.add(close);
            bar.add(right, BorderLayout.EAST);
            bar.addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    activate(Holder.this);
                }
            });
            add(bar, BorderLayout.NORTH);
            add(pane, BorderLayout.CENTER);
            closeLabel = close;
            setNumber(number);
            refreshButtons();
        }

        // Shows the disconnect and enlarge buttons for where this workspace is now.
        void refreshButtons() {
            right.removeAll();
            boolean away = windows.containsKey(this);
            boolean big = !away && enlarged == this;
            right.add(button(away ? "login" : "open_in_new", away ? "Put this workspace back into the frame (Ctrl+E)"
                : "Disconnect this workspace from the frame (Ctrl+E)", () -> toggleDetached(this)));
            right.add(button(big ? "filter_none" : "crop_square", big ? "Restore this workspace to its size (Ctrl+M)"
                : "Make this workspace as big as possible (Ctrl+M)", () -> toggleEnlarged(this)));
            right.revalidate();
            right.repaint();
        }

        private JLabel button(String icon, String tip, Runnable action) {
            JLabel l = new JLabel(Icons.get(icon, 14, Theme.palette().textDim()));
            l.setToolTipText(tip);
            l.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            l.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    activate(Holder.this);
                    action.run();
                }
            });
            Keys.clickable(l, () -> {
                activate(Holder.this);
                action.run();
            });
            return l;
        }

        void setNumber(int n) {
            number = n;
            title.setText("Workspace " + n);
            closeLabel.setVisible(n > 1);
        }

        void setActive(boolean on) {
            pane.setActive(on);
        }
    }
}
