package sa.core.coord;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;
import sa.core.geo.GeoPoint;

class CoordFormatTest {

    @Test
    void formatsEachKind() {
        assertThat(CoordFormat.DD.format(47.5, -122.25)).isEqualTo("47.50000° N  122.25000° W");
        assertThat(CoordFormat.DMS.format(47.5, -122.25)).isEqualTo("47°30'00.0\"N  122°15'00.0\"W");
        assertThat(CoordFormat.DDM.format(-33.8568, 151.2153)).isEqualTo("33°51.408'S  151°12.918'E");
        assertThat(CoordFormat.UTM.format(38.8895, -77.0353)).isEqualTo("18N 323478mE 4306483mN");
    }

    @Test
    void secondsRollOverInsteadOfShowingSixty() {
        // 9.99999° is 9°59'59.96", which rounds up to the next degree
        assertThat(CoordFormat.dms(9.99999, true)).isEqualTo("10°00'00.0\"N");
    }

    @Test
    void parsesWhatPeopleType() {
        GeoPoint a = CoordParser.parse("47.5, -122.25");
        assertThat(a.latitude()).isEqualTo(47.5);
        assertThat(a.longitude()).isEqualTo(-122.25);

        GeoPoint b = CoordParser.parse("47 30 0 N 122 15 0 W");
        assertThat(b.latitude()).isCloseTo(47.5, within(1e-12));
        assertThat(b.longitude()).isCloseTo(-122.25, within(1e-12));

        GeoPoint c = CoordParser.parse("N47 30.0 W122 15.0");
        assertThat(c.latitude()).isCloseTo(47.5, within(1e-12));
        assertThat(c.longitude()).isCloseTo(-122.25, within(1e-12));

        GeoPoint d = CoordParser.parse("47°30'00.0\"N 122°15'00.0\"W");
        assertThat(d.longitude()).isCloseTo(-122.25, within(1e-12));

        GeoPoint e = CoordParser.parse("18S UJ 23478 06483");
        assertThat(e.latitude()).isCloseTo(38.8895, within(1e-4));

        GeoPoint f = CoordParser.parse("18N 323478 4306483");
        assertThat(f.longitude()).isCloseTo(-77.0353, within(1e-4));
    }

    @Test
    void rejectsNonsense() {
        assertThatThrownBy(() -> CoordParser.parse("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CoordParser.parse("hello")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CoordParser.parse("95 10")).isInstanceOf(IllegalArgumentException.class);
    }
}
