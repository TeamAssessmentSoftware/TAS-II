package sa.app.ui;

import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Insets;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import javax.swing.plaf.basic.BasicHTML;
import javax.swing.text.View;

/** HTML label that wraps its text to the width it is given. */
final class WrapLabel extends JLabel {

    // Separate copy of the text used only for measuring.
    private View measure;
    private String measuredText;
    private Font measuredFont;

    WrapLabel(String html) {
        putClientProperty("html.disable", Boolean.FALSE);
        setText(html);
    }

    @Override
    public Dimension getPreferredSize() {
        Dimension natural = super.getPreferredSize();
        if (isPreferredSizeSet() || !isHtml()) {
            return natural;
        }
        int room = room();
        int width = room > 0 ? Math.min(natural.width, room) : natural.width;
        return new Dimension(width, heightAt(getWidth() > 0 ? getWidth() : width));
    }

    @Override
    public Dimension getMinimumSize() {
        Dimension min = super.getMinimumSize();
        if (isMinimumSizeSet() || !isHtml()) {
            return min;
        }
        return new Dimension(min.width, heightAt(getWidth() > 0 ? getWidth() : super.getPreferredSize().width));
    }

    // Keeps the maximum height in step with the wrapped height.
    @Override
    public Dimension getMaximumSize() {
        Dimension max = super.getMaximumSize();
        if (isMaximumSizeSet() || !isHtml()) {
            return max;
        }
        return new Dimension(max.width, getPreferredSize().height);
    }

    // Lays out again after a width change, since the height depends on it.
    @Override
    public void setBounds(int x, int y, int w, int h) {
        boolean newWidth = w != getWidth();
        super.setBounds(x, y, w, h);
        if (newWidth && isHtml()) {
            SwingUtilities.invokeLater(this::revalidate);
        }
    }

    private boolean isHtml() {
        return getClientProperty(BasicHTML.propertyKey) != null;
    }

    private int heightAt(int width) {
        String text = getText();
        if (measure == null || !text.equals(measuredText) || !getFont().equals(measuredFont)) {
            measure = BasicHTML.createHTMLView(this, text);
            measuredText = text;
            measuredFont = getFont();
        }
        Insets in = getInsets();
        measure.setSize(Math.max(1, width - in.left - in.right), 0);
        return (int) Math.ceil(measure.getPreferredSpan(View.Y_AXIS)) + in.top + in.bottom;
    }

    // Width available inside the parent.
    private int room() {
        Container p = getParent();
        if (p == null || p.getWidth() <= 0) {
            return 0;
        }
        Insets in = p.getInsets();
        int room = p.getWidth() - in.left - in.right;
        if (p.getLayout() instanceof FlowLayout flow) {
            room -= 2 * flow.getHgap();
        }
        return Math.max(1, room);
    }
}
