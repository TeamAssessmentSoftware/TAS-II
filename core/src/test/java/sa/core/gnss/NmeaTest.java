package sa.core.gnss;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Tests NMEA parsing against pynmea2's reading of the same sentences. */
class NmeaTest {

    private static List<JsonObject> vectors() throws Exception {
        try (var in = new InputStreamReader(NmeaTest.class.getResourceAsStream("/vectors/nmea.json"), StandardCharsets.UTF_8)) {
            List<JsonObject> out = new ArrayList<>();
            JsonParser.parseReader(in).getAsJsonObject().getAsJsonArray("vectors").forEach(e -> out.add(e.getAsJsonObject()));
            return out;
        }
    }

    private static double num(JsonObject v, String key) {
        JsonElement e = v.get(key);
        return e == null || e.isJsonNull() ? Double.NaN : e.getAsDouble();
    }

    private static void same(double actual, double expected, String what) {
        if (Double.isNaN(expected)) {
            assertThat(actual).as(what).isNaN();
        } else {
            assertThat(actual).as(what).isCloseTo(expected, within(1e-9));
        }
    }

    @Test
    void readsEverySentenceAsPynmea2Does() throws Exception {
        List<JsonObject> vectors = vectors();
        assertThat(vectors).hasSizeGreaterThan(300);
        for (JsonObject v : vectors) {
            String s = v.get("sentence").getAsString();
            Optional<Nmea.Sentence> parsed = Nmea.parse(s);
            if (!v.get("valid").getAsBoolean()) {
                assertThat(parsed).as(s).isEmpty();
                continue;
            }
            assertThat(parsed).as(s).isPresent();
            switch (parsed.get()) {
                case Nmea.Gga g -> {
                    same(g.latitude(), num(v, "lat"), s);
                    same(g.longitude(), num(v, "lon"), s);
                    assertThat(g.quality()).as(s).isEqualTo(v.get("quality").getAsInt());
                    assertThat(g.satellites()).as(s).isEqualTo(v.get("satellites").isJsonNull() ? -1 : v.get("satellites").getAsInt());
                    same(g.hdop(), num(v, "hdop"), s);
                    same(g.altitudeMsl(), num(v, "altitude"), s);
                    same(g.geoidSeparation(), num(v, "separation"), s);
                    assertThat(g.time()).as(s).isEqualTo(LocalTime.parse(v.get("time").getAsString().replaceAll("[+-]\\d\\d:\\d\\d$", "")));
                }
                case Nmea.Rmc r -> {
                    same(r.latitude(), num(v, "lat"), s);
                    same(r.longitude(), num(v, "lon"), s);
                    assertThat(r.valid()).as(s).isEqualTo("A".equals(v.get("status").getAsString()));
                    same(r.speedKnots(), num(v, "speedKnots"), s);
                    same(r.course(), num(v, "course"), s);
                }
                case Nmea.Gst t -> {
                    same(t.latitudeError(), num(v, "latError"), s);
                    same(t.longitudeError(), num(v, "lonError"), s);
                    same(t.altitudeError(), num(v, "altError"), s);
                }
                case Nmea.Gsa a -> {
                    assertThat(a.fixType()).as(s).isEqualTo(v.get("fixType").getAsInt());
                    same(a.pdop(), num(v, "pdop"), s);
                    same(a.hdop(), num(v, "hdop"), s);
                    same(a.vdop(), num(v, "vdop"), s);
                }
                case Nmea.Vtg t -> {
                    same(t.course(), num(v, "course"), s);
                    same(t.speedKnots(), num(v, "speedKnots"), s);
                    same(t.speedKmh(), num(v, "speedKmh"), s);
                }
            }
        }
    }

    @Test
    void fixesCombineAnEpochsSentences() throws Exception {
        List<JsonObject> vectors = vectors();
        // The generator writes GGA, RMC, GST, GSA and VTG for one epoch in that order.
        JsonObject gga = vectors.get(0);
        JsonObject rmc = vectors.get(1);
        JsonObject gst = vectors.get(2);
        NmeaFixer fixer = new NmeaFixer();
        GnssFix first = fixer.accept(Nmea.parse(gga.get("sentence").getAsString()).orElseThrow()).orElseThrow();
        same(first.heightHae(), num(gga, "altitude") + num(gga, "separation"), "hae");
        same(first.accuracy(), num(gga, "hdop") * 5.0, "accuracy from HDOP");
        GnssFix second = fixer.accept(Nmea.parse(rmc.get("sentence").getAsString()).orElseThrow()).orElseThrow();
        same(second.speed(), num(rmc, "speedKnots") * 1852.0 / 3600.0, "speed");
        same(second.course(), num(rmc, "course"), "course");
        assertThat(fixer.accept(Nmea.parse(gst.get("sentence").getAsString()).orElseThrow())).isEmpty();
        GnssFix third = fixer.accept(Nmea.parse(gga.get("sentence").getAsString()).orElseThrow()).orElseThrow();
        same(third.accuracy(), Math.hypot(num(gst, "latError"), num(gst, "lonError")), "accuracy from GST");
        assertThat(third.satellites()).isEqualTo(gga.get("satellites").getAsInt());
    }

    // A sentence with its checksum, the exclusive or of every character between $ and *.
    private static String sentence(String body) {
        int sum = 0;
        for (char c : body.toCharArray()) {
            sum ^= c;
        }
        return "$" + body + "*" + String.format("%02X", sum);
    }

    @Test
    void valuesNoReceiverCouldSendAreUnknown() {
        Nmea.Gga far = (Nmea.Gga) Nmea.parse(sentence("GPGGA,123519,9100.000,N,01131.000,E,1,08,0.9,1e308,M,1e308,M,,"))
            .orElseThrow();
        assertThat(far.latitude()).as("91 degrees north").isNaN();
        assertThat(far.longitude()).isCloseTo(11 + 31.0 / 60, within(1e-9));
        assertThat(far.altitudeMsl()).isNaN();
        assertThat(far.geoidSeparation()).isNaN();
        Nmea.Gga minutes = (Nmea.Gga) Nmea.parse(sentence("GPGGA,123519,4860.500,N,01131.000,E,99,120,500,545.4,M,46.9,M,,"))
            .orElseThrow();
        assertThat(minutes.latitude()).as("60 minutes or more").isNaN();
        assertThat(minutes.quality()).as("an unknown quality means no fix").isZero();
        assertThat(minutes.satellites()).isEqualTo(-1);
        assertThat(minutes.hdop()).isNaN();
        Nmea.Rmc r = (Nmea.Rmc) Nmea.parse(sentence("GPRMC,123519,A,4807.038,N,01131.000,E,Infinity,400.0,230394,003.1,W"))
            .orElseThrow();
        assertThat(r.speedKnots()).isNaN();
        assertThat(r.course()).isNaN();
        assertThat(r.latitude()).isCloseTo(48 + 7.038 / 60, within(1e-9));

        NmeaFixer fixer = new NmeaFixer();
        assertThat(fixer.accept(far)).as("no position without a latitude").isEmpty();
        GnssFix fix = fixer.accept(Nmea.parse(sentence("GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,1e308,M,46.9,M,,"))
            .orElseThrow()).orElseThrow();
        assertThat(fix.altitudeMsl()).isNaN();
        assertThat(fix.heightHae()).as("an unknown height stays unknown").isNaN();
        assertThat(fixer.accept(Nmea.parse(sentence("GPGGA,123519,4807.038,N,01131.000,E,-3,08,0.9,545.4,M,46.9,M,,"))
            .orElseThrow())).as("a negative quality is no fix").isEmpty();
    }

    @Test
    void sentencesWithoutAFixGiveNoPosition() throws Exception {
        NmeaFixer fixer = new NmeaFixer();
        for (JsonObject v : vectors()) {
            String s = v.get("sentence").getAsString();
            if (s.contains("GGA,120000.00,,") || s.contains("RMC,120000.00,V")) {
                assertThat(fixer.accept(Nmea.parse(s).orElseThrow())).as(s).isEmpty();
                assertThat(fixer.fixed()).isFalse();
            }
        }
    }
}
