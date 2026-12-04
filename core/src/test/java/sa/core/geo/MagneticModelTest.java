package sa.core.geo;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class MagneticModelTest {

    @Test
    void matchesNoaaTestValues() throws Exception {
        MagneticModel m = MagneticModel.wmm2025();
        int checked = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
            MagneticModelTest.class.getResourceAsStream("/vectors/wmm2025-test-values.txt"), StandardCharsets.US_ASCII))) {
            for (String line; (line = r.readLine()) != null;) {
                if (line.startsWith("#") || line.isBlank()) {
                    continue;
                }
                String[] f = line.trim().split("\\s+");
                double year = Double.parseDouble(f[0]);
                MagneticModel.Field field = m.field(Double.parseDouble(f[2]), Double.parseDouble(f[3]),
                    Double.parseDouble(f[1]), year);
                String at = line.substring(0, 40);
                assertEquals(Double.parseDouble(f[7]), field.north(), 0.05, "X at " + at);
                assertEquals(Double.parseDouble(f[8]), field.east(), 0.05, "Y at " + at);
                assertEquals(Double.parseDouble(f[9]), field.down(), 0.05, "Z at " + at);
                assertEquals(Double.parseDouble(f[4]), field.declination(), 0.006, "D at " + at);
                assertEquals(Double.parseDouble(f[5]), field.inclination(), 0.006, "I at " + at);
                checked++;
            }
        }
        assertEquals(true, checked >= 10, "test values read");
    }
}
