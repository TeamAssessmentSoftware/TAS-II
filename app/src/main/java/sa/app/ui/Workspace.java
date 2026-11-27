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

/**
 * The centre of the window: Globe 1, and Globe 2 beside it when opened. Each globe has its own
 * camera and layer choices; the last one clicked is the one ribbon tools act on.
 */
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
    private Holder active;
    private boolean vertical;
    private boolean linked;
    private boolean syncing;

    public Workspace(GlobeEngine engine, String failure, MapItemStore store, Self self, sa.app.model.Drawings drawings) {
        super(new BorderLayout());
        this.engine = engine;
        this.failure = failure;
        this.store = store;
        this.self = self;
        this.drawings = drawings;
        setBackground(Theme.palette().chrome());
    }

    /** Runs for every globe, including ones already open. */
    public void onGlobe(Consumer<GlobePane> c) {
        created.add(c);
        globes.forEach(h -> c.accept(h.pane));
    }

    public void onChange(Runnable r) {
        changed.add(r);
    }

    public GlobePane addGlobe() {
        if (globes.size() >= MAX_GLOBES) {
            return globes.get(globes.size() - 1).pane;
        }
        CameraState start = active == null
            ? CameraState.lookingDown(39.5, -98.35, 9_000_000)
            : active.pane.controller() == null ? CameraState.lookingDown(39.5, -98.35, 9_000_000)
            : active.pane.controller().state();
        GlobeView view = engine == null ? null : engine.createView(start);
        GlobePane pane = new GlobePane(view, failure, store, self, drawings);
        Holder h = new Holder(globes.size() + 1, pane);
        globes.add(h);
        if (pane.controller() != null) {
            pane.controller().addMoveListener(s -> follow(h, s));
        }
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

    public void setVertical(boolean v) {
        vertical = v;
        rebuild();
    }

    public boolean isVertical() {
        return vertical;
    }

    /** Globe 2 follows Globe 1, and the other way round. */
    public void setLinked(boolean on) {
        linked = on;
        if (on && globes.size() > 1 && globes.get(0).pane.controller() != null) {
            follow(globes.get(0), globes.get(0).pane.controller().state());
        }
        fire();
    }

    public boolean isLinked() {
        return linked;
    }

    private void follow(Holder from, CameraState s) {
        if (!linked || syncing) {
            return;
        }
        syncing = true;
        try {
            for (Holder h : globes) {
                if (h != from && h.pane.controller() != null) {
                    h.pane.controller().set(s);
                }
            }
        } finally {
            syncing = false;
        }
    }

    private void activate(Holder h) {
        active = h;
        for (Holder g : globes) {
            g.setActive(g == h && globes.size() > 1);
        }
        fire();
    }

    private void rebuild() {
        removeAll();
        if (globes.size() == 1) {
            add(globes.get(0), BorderLayout.CENTER);
        } else {
            JSplitPane split = new JSplitPane(vertical ? JSplitPane.VERTICAL_SPLIT : JSplitPane.HORIZONTAL_SPLIT,
                globes.get(0), globes.get(1));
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
        private JLabel closeLabel;
        private int number;

        Holder(int number, GlobePane pane) {
            super(new BorderLayout());
            this.pane = pane;
            Palette p = Theme.palette();
            // a sand tab on a dark strip, as TAKX heads each globe
            bar.setBackground(p.chrome());
            bar.setBorder(BorderFactory.createEmptyBorder(1, 0, 1, 4));
            tab.setBackground(p.accent());
            tab.setBorder(BorderFactory.createEmptyBorder(3, 10, 3, 8));
            title.setFont(title.getFont().deriveFont(Font.PLAIN, 12f));
            title.setForeground(p.onAccent());
            title.setIcon(Icons.get("public", 14, p.onAccent()));
            tab.add(title);
            bar.add(tab, BorderLayout.WEST);
            JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
            right.setOpaque(false);
            JLabel close = new JLabel(Icons.get("close", 13, p.onAccent()));
            close.setToolTipText("Close this globe");
            close.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            close.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    closeGlobe(pane);
                }
            });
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
        }

        void setNumber(int n) {
            number = n;
            title.setText(n == 1 ? "Primary Globe" : "Globe: " + n);
            closeLabel.setVisible(n > 1);
        }

        void setActive(boolean on) {
            pane.setActive(on);
        }
    }
}
