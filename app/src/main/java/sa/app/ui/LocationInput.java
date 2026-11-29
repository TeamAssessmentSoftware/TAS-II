package sa.app.ui;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import sa.core.coord.CoordParser;

/** Shows the parsed position under a location field and enables OK only while the text parses. */
public final class LocationInput {

    private LocationInput() {
    }

    public static void bind(JTextField field, JLabel parsed, JButton ok) {
        Runnable update = () -> {
            String line = CoordParser.describe(field.getText());
            parsed.setText(line == null ? " " : line);
            ok.setEnabled(line != null);
        };
        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                update.run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                update.run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                update.run();
            }
        });
        update.run();
    }
}
