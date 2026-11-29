package sa.app;

import static org.assertj.core.api.Assertions.assertThat;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JTextField;
import org.junit.jupiter.api.Test;
import sa.app.ui.LocationInput;

class LocationInputTest {

    @Test
    void okFollowsWhetherTheTextParses() {
        JTextField field = new JTextField();
        JLabel parsed = new JLabel();
        JButton ok = new JButton("OK");
        LocationInput.bind(field, parsed, ok);
        assertThat(ok.isEnabled()).isFalse();
        field.setText("38.8895 -77.0353");
        assertThat(ok.isEnabled()).isTrue();
        assertThat(parsed.getText()).isEqualTo("Decimal Degrees : Lat  38.88950° Lon -77.03530°");
        field.setText("18S UJ 23487 06483");
        assertThat(parsed.getText()).startsWith("MGRS : Lat  38.8");
        field.setText("not a place");
        assertThat(ok.isEnabled()).isFalse();
        assertThat(parsed.getText()).isEqualTo(" ");
    }
}
