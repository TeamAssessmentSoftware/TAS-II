package sa.app.ui;

import static org.assertj.core.api.Assertions.assertThat;

import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableCellRenderer;
import org.junit.jupiter.api.Test;

/** Tests that outside text never renders as HTML while our own HTML does. */
class PlainLabelUITest {

    // Client property holding a label's HTML view.
    private static final String HTML_VIEW = "html";

    @Test
    void outsideTextStaysPlainAndOurHtmlStillRenders() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Theme.install(Palette.TAKX);
            String hostile = "<html><img src='http://127.0.0.1:9/track.png'>";
            JLabel label = new JLabel(hostile);
            assertThat(label.getClientProperty(HTML_VIEW)).isNull();

            DefaultTableCellRenderer cell = new DefaultTableCellRenderer();
            cell.setText(hostile);
            assertThat(cell.getClientProperty(HTML_VIEW)).isNull();

            JLabel ours = PlainLabelUI.html("<html><b>Remarks</b></html>");
            assertThat(ours.getClientProperty(HTML_VIEW)).isNotNull();
        });
    }
}
