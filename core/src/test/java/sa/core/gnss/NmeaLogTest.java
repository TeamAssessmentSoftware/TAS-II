package sa.core.gnss;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import sa.core.geo.GeoPoint;
import sa.core.kml.Kml;

class NmeaLogTest {

    @Test
    void aWrittenTrackReadsBack() {
        Instant t0 = Instant.parse("2026-11-29T23:59:58.5Z");
        List<NmeaLog.Sample> track = List.of(
            new NmeaLog.Sample(t0, new GeoPoint(47.0425, -122.8930, 30)),
            new NmeaLog.Sample(t0.plusSeconds(10), new GeoPoint(47.0430, -122.8920, 31)),
            new NmeaLog.Sample(t0.plusSeconds(20), new GeoPoint(-33.8688, 151.2093, 5)));
        String text = NmeaLog.write(track);
        assertThat(text.lines()).hasSize(6).allMatch(l -> Nmea.parse(l).isPresent());
        List<Kml.Feature> back = NmeaLog.read(text, "t");
        assertThat(back).hasSize(1);
        List<GeoPoint> pts = back.get(0).points();
        assertThat(pts).hasSize(3);
        for (int i = 0; i < 3; i++) {
            assertThat(pts.get(i).latitude()).isCloseTo(track.get(i).point().latitude(), within(1e-6));
            assertThat(pts.get(i).longitude()).isCloseTo(track.get(i).point().longitude(), within(1e-6));
        }
        assertThat(text).contains("$GPRMC,235958.500,A,4702.550000,N,12253.580000,W,0.00,0.0,291126,,,A*");
    }
}
