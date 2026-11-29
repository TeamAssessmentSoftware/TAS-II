package sa.app.panes;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import sa.app.AppContext;
import sa.app.model.Playback;
import sa.app.ui.PaneKit;

/** Playback pane that replays recorded positions along a timeline. */
public final class PlaybackPane {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss'Z'", Locale.ROOT)
        .withZone(ZoneOffset.UTC);
    private static final int STEPS = 1000;
    private static final int TICK_MS = 100;

    private PlaybackPane() {
    }

    public static JComponent create(AppContext app) {
        Playback playback = app.drawings.playback;
        JSlider timeline = new JSlider(0, STEPS, STEPS);
        JLabel start = new JLabel(" ");
        JLabel end = new JLabel(" ");
        JLabel now = new JLabel("Live");
        now.setFont(now.getFont().deriveFont(java.awt.Font.BOLD));
        JComboBox<String> speed = new JComboBox<>(new String[] {"1x", "2x", "4x", "8x", "16x", "60x"});
        boolean[] moving = {false};

        // Shows the span and where the replayed moment sits in it.
        Runnable show = () -> {
            Instant[] span = playback.span();
            start.setText(span == null ? "Nothing recorded yet" : TIME.format(span[0]));
            end.setText(span == null ? " " : TIME.format(span[1]));
            Instant c = playback.cursor();
            now.setText(c == null ? "Live" : "Playback " + TIME.format(c));
            if (span != null && !timeline.getValueIsAdjusting()) {
                moving[0] = true;
                long total = Math.max(1, Duration.between(span[0], span[1]).toMillis());
                long at = c == null ? total : Duration.between(span[0], c).toMillis();
                timeline.setValue((int) Math.max(0, Math.min(STEPS, at * STEPS / total)));
                moving[0] = false;
            }
        };
        timeline.addChangeListener(e -> {
            Instant[] span = playback.span();
            if (moving[0] || span == null) {
                return;
            }
            long total = Duration.between(span[0], span[1]).toMillis();
            playback.seek(span[0].plusMillis(total * timeline.getValue() / STEPS));
        });
        Timer timer = new Timer(TICK_MS, null);
        timer.addActionListener(e -> {
            Instant[] span = playback.span();
            Instant c = playback.cursor();
            if (span == null || c == null) {
                timer.stop();
                return;
            }
            int factor = Integer.parseInt(((String) speed.getSelectedItem()).replace("x", ""));
            Instant next = c.plusMillis((long) TICK_MS * factor);
            if (!next.isBefore(span[1])) {
                next = span[1];
                timer.stop();
            }
            playback.seek(next);
        });
        JButton play = PaneKit.tool("play_arrow", null, "Play", () -> {
            Instant[] span = playback.span();
            if (span == null) {
                return;
            }
            if (playback.cursor() == null || !playback.cursor().isBefore(span[1])) {
                playback.seek(span[0]);
            }
            timer.start();
        });
        JButton pause = PaneKit.tool("pause", null, "Pause", timer::stop);
        JButton stop = PaneKit.tool("stop", null, "Stop and go to the start", () -> {
            timer.stop();
            Instant[] span = playback.span();
            if (span != null) {
                playback.seek(span[0]);
            }
        });
        JButton first = PaneKit.tool("skip_previous", null, "Start", () -> {
            Instant[] span = playback.span();
            if (span != null) {
                playback.seek(span[0]);
            }
        });
        JButton last = PaneKit.tool("skip_next", null, "End", () -> {
            Instant[] span = playback.span();
            if (span != null) {
                playback.seek(span[1]);
            }
        });
        JButton live = PaneKit.command("Go Live", "sensors", () -> {
            timer.stop();
            playback.seek(null);
        });
        playback.addListener(() -> SwingUtilities.invokeLater(show));
        app.store.addListener((item, removed) -> SwingUtilities.invokeLater(show));

        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 2));
        controls.setOpaque(false);
        controls.add(play);
        controls.add(pause);
        controls.add(stop);
        controls.add(first);
        controls.add(last);
        controls.add(new JLabel("Speed"));
        controls.add(speed);
        controls.add(live);
        controls.add(now);
        JPanel bar = new JPanel(new BorderLayout(6, 0));
        bar.setOpaque(false);
        bar.add(start, BorderLayout.WEST);
        bar.add(timeline, BorderLayout.CENTER);
        bar.add(end, BorderLayout.EAST);
        show.run();
        return PaneKit.pane(controls, bar);
    }
}
