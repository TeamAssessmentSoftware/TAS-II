package sa.app.gps;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import sa.core.gnss.GnssFix;

/** Tests reading fixes from gpsd's TPV reports. */
class GpsdGpsTest {

    @Test
    void readsAThreeDimensionalFix() {
        GnssFix f = GpsdGps.fix(JsonParser.parseString("{\"class\":\"TPV\",\"mode\":3,\"lat\":38.8895,\"lon\":-77.0353,"
            + "\"altHAE\":-12.5,\"altMSL\":20.1,\"track\":271.5,\"speed\":3.25,\"eph\":4.2}").getAsJsonObject(), 9);
        assertThat(f).isEqualTo(new GnssFix(38.8895, -77.0353, 20.1, -12.5, 271.5, 3.25, 4.2, 9, "3D"));
        assertThat(f.moving()).isTrue();
    }

    @Test
    void usesTheOlderAltitudeAndErrorFields() {
        GnssFix f = GpsdGps.fix(JsonParser.parseString("{\"class\":\"TPV\",\"mode\":2,\"lat\":1,\"lon\":2,\"alt\":30,"
            + "\"epx\":3,\"epy\":4}").getAsJsonObject(), -1);
        assertThat(f.altitudeMsl()).isEqualTo(30);
        assertThat(f.accuracy()).isEqualTo(5);
        assertThat(f.heightHae()).isNaN();
        assertThat(f.moving()).isFalse();
    }

    @Test
    void noFixGivesNothing() {
        assertThat(GpsdGps.fix(JsonParser.parseString("{\"class\":\"TPV\",\"mode\":1}").getAsJsonObject(), 0)).isNull();
    }
}
