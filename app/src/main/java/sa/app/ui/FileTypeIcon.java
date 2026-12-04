package sa.app.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import javax.swing.Icon;

/** Document symbol with a colored file type badge and an import or export arrow. */
public final class FileTypeIcon implements Icon {

    private final int size;
    private final String badge;
    private final Color color;
    private final boolean export;
    private final boolean enabled;

    private FileTypeIcon(int size, String badge, Color color, boolean export, boolean enabled) {
        this.size = size;
        this.badge = badge;
        this.color = color;
        this.export = export;
        this.enabled = enabled;
    }

    /** Icon for a data format such as CSV, GPX, KML, NMEA or RML. */
    public static FileTypeIcon of(String format, int size, boolean export) {
        return switch (format) {
            case "CSV" -> new FileTypeIcon(size, "CSV", new Color(0x1E9E4A), export, true);
            case "NMEA" -> new FileTypeIcon(size, "GPS", new Color(0x1C7FD6), export, true);
            default -> new FileTypeIcon(size, "XML", new Color(0x3F3FA8), export, true);
        };
    }

    /** Same icon drawn in gray for a disabled button. */
    public FileTypeIcon disabled() {
        return new FileTypeIcon(size, badge, color, export, false);
    }

    @Override
    public void paintIcon(Component c, Graphics g0, int x, int y) {
        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.translate(x, y);
        double s = size / 30.0;
        g.scale(s, s);
        Color paper = enabled ? Color.WHITE : new Color(110, 110, 110);
        Color fold = enabled ? new Color(170, 170, 170) : new Color(80, 80, 80);
        Path2D.Double page = new Path2D.Double();
        page.moveTo(3, 1);
        page.lineTo(14, 1);
        page.lineTo(20, 7);
        page.lineTo(20, 24);
        page.lineTo(3, 24);
        page.closePath();
        g.setColor(paper);
        g.fill(page);
        Path2D.Double corner = new Path2D.Double();
        corner.moveTo(14, 1);
        corner.lineTo(14, 7);
        corner.lineTo(20, 7);
        corner.closePath();
        g.setColor(fold);
        g.fill(corner);
        g.setColor(enabled ? color : new Color(90, 90, 90));
        g.fillRect(0, 13, 18, 8);
        g.setColor(Color.WHITE);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 6));
        FontMetrics fm = g.getFontMetrics();
        g.drawString(badge, (18 - fm.stringWidth(badge)) / 2f, 19.5f);
        g.setColor(new Color(30, 30, 30));
        g.fillRect(18, 17, 12, 13);
        g.setColor(paper);
        g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
        Path2D.Double box = new Path2D.Double();
        box.moveTo(19, 21);
        box.lineTo(19, 29);
        box.lineTo(27, 29);
        box.lineTo(27, 26);
        g.draw(box);
        if (export) {
            g.drawLine(22, 26, 29, 19);
            g.drawLine(24, 19, 29, 19);
            g.drawLine(29, 19, 29, 24);
        } else {
            g.drawLine(29, 19, 22, 26);
            g.drawLine(22, 21, 22, 26);
            g.drawLine(22, 26, 27, 26);
        }
        g.dispose();
    }

    @Override
    public int getIconWidth() {
        return size;
    }

    @Override
    public int getIconHeight() {
        return size;
    }
}
