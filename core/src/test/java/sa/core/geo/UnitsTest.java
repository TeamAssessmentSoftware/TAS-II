package sa.core.geo;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class UnitsTest {

    @AfterEach
    void reset() {
        Units.set(Units.Range.METRIC, Units.Bearing.DEGREES);
    }

    @Test
    void writesEachUnitSystem() {
        Units.set(Units.Range.METRIC, Units.Bearing.DEGREES);
        assertThat(Units.distance(950)).isEqualTo("950 m");
        assertThat(Units.distance(13_600)).isEqualTo("13.60 km");
        assertThat(Units.bearing(99.66, true)).isEqualTo("99.7°T");
        Units.set(Units.Range.IMPERIAL, Units.Bearing.MILS);
        assertThat(Units.distance(1609.344 * 2)).isEqualTo("2.00 mi");
        assertThat(Units.distance(30)).isEqualTo("98 ft");
        assertThat(Units.bearing(90, false)).isEqualTo("1600 mils");
        Units.set(Units.Range.NAUTICAL, Units.Bearing.DEGREES);
        assertThat(Units.distance(1852 * 3)).isEqualTo("3.00 nm");
        assertThat(Units.bearing(-10, false)).isEqualTo("350°T");
    }
}
