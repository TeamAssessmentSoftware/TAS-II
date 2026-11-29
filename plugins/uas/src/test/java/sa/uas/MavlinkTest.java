package sa.uas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Checks MAVLink framing and decoding against frames pymavlink wrote. */
class MavlinkTest {

    private static JsonArray frames() throws IOException {
        try (InputStream in = MavlinkTest.class.getResourceAsStream("/vectors/mavlink.json")) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject()
                .getAsJsonArray("frames");
        }
    }

    private static List<Mavlink.Frame> read(byte[] bytes) {
        List<Mavlink.Frame> out = new ArrayList<>();
        new Mavlink.Reader().feed(bytes, bytes.length, out::add);
        return out;
    }

    @Test
    void everyPymavlinkFrameDecodesToItsFields() throws IOException {
        JsonArray all = frames();
        assertThat(all.size()).isGreaterThanOrEqualTo(15);
        for (JsonElement el : all) {
            JsonObject v = el.getAsJsonObject();
            String what = v.get("version").getAsString() + " " + v.get("name").getAsString();
            List<Mavlink.Frame> got = read(HexFormat.of().parseHex(v.get("hex").getAsString()));
            assertThat(got).as(what).hasSize(1);
            Mavlink.Frame f = got.get(0);
            assertThat(f.messageId()).as(what).isEqualTo(v.get("id").getAsInt());
            assertThat(f.system()).as(what).isEqualTo(7);
            assertThat(f.component()).as(what).isEqualTo(1);
            JsonObject x = v.getAsJsonObject("fields");
            Mavlink.Message m = Mavlink.decode(f).orElseThrow();
            switch (m) {
                case Mavlink.Heartbeat h -> {
                    assertThat(h.type()).isEqualTo(x.get("type").getAsInt());
                    assertThat(h.autopilot()).isEqualTo(x.get("autopilot").getAsInt());
                    assertThat(h.baseMode()).isEqualTo(x.get("base_mode").getAsInt());
                    assertThat(h.customMode()).isEqualTo(x.get("custom_mode").getAsLong());
                    assertThat(h.armed()).isTrue();
                }
                case Mavlink.SysStatus s -> {
                    assertThat(s.voltageMv()).isEqualTo(x.get("voltage_battery").getAsInt());
                    assertThat(s.currentCa()).isEqualTo(x.get("current_battery").getAsInt());
                    assertThat(s.remainingPercent()).isEqualTo(x.get("battery_remaining").getAsInt());
                }
                case Mavlink.GpsRaw g -> {
                    assertThat(g.fixType()).isEqualTo(x.get("fix_type").getAsInt());
                    assertThat(g.satellites()).isEqualTo(x.get("satellites_visible").getAsInt());
                    assertThat(g.lat()).isEqualTo(x.get("lat").getAsInt());
                    assertThat(g.lon()).isEqualTo(x.get("lon").getAsInt());
                    assertThat(g.altMm()).isEqualTo(x.get("alt").getAsInt());
                    Integer ellipsoid = x.has("alt_ellipsoid") && x.get("alt_ellipsoid").getAsInt() != 0
                        ? x.get("alt_ellipsoid").getAsInt() : null;
                    assertThat(g.altEllipsoidMm()).as(what).isEqualTo(ellipsoid);
                }
                case Mavlink.Attitude a -> {
                    assertThat(a.roll()).isCloseTo(x.get("roll").getAsFloat(), within(1e-6f));
                    assertThat(a.pitch()).isCloseTo(x.get("pitch").getAsFloat(), within(1e-6f));
                    assertThat(a.yaw()).isCloseTo(x.get("yaw").getAsFloat(), within(1e-6f));
                }
                case Mavlink.GlobalPosition p -> {
                    assertThat(p.lat()).isEqualTo(x.get("lat").getAsInt());
                    assertThat(p.lon()).isEqualTo(x.get("lon").getAsInt());
                    assertThat(p.altMm()).isEqualTo(x.get("alt").getAsInt());
                    assertThat(p.relativeAltMm()).isEqualTo(x.get("relative_alt").getAsInt());
                    assertThat(p.vx()).isEqualTo(x.get("vx").getAsInt());
                    assertThat(p.vy()).isEqualTo(x.get("vy").getAsInt());
                    assertThat(p.vz()).isEqualTo(x.get("vz").getAsInt());
                    assertThat(p.headingCdeg()).isEqualTo(x.get("hdg").getAsInt());
                }
                case Mavlink.VfrHud h -> {
                    assertThat(h.groundspeed()).isCloseTo(x.get("groundspeed").getAsFloat(), within(1e-5f));
                    assertThat(h.heading()).isEqualTo(x.get("heading").getAsInt());
                    assertThat(h.throttle()).isEqualTo(x.get("throttle").getAsInt());
                    assertThat(h.alt()).isCloseTo(x.get("alt").getAsFloat(), within(1e-4f));
                    assertThat(h.climb()).isCloseTo(x.get("climb").getAsFloat(), within(1e-5f));
                }
            }
        }
    }

    @Test
    void framesSplitAcrossReadsAndNoiseBetweenThemStillDecode() throws IOException {
        JsonArray all = frames();
        java.io.ByteArrayOutputStream stream = new java.io.ByteArrayOutputStream();
        stream.writeBytes(new byte[] {0x01, (byte) 0xFE, 0x02, 0x33});
        for (JsonElement el : all) {
            stream.writeBytes(HexFormat.of().parseHex(el.getAsJsonObject().get("hex").getAsString()));
        }
        byte[] bytes = stream.toByteArray();
        Mavlink.Reader reader = new Mavlink.Reader();
        List<Mavlink.Frame> got = new ArrayList<>();
        for (int at = 0; at < bytes.length; at += 7) {
            byte[] chunk = java.util.Arrays.copyOfRange(bytes, at, Math.min(bytes.length, at + 7));
            reader.feed(chunk, chunk.length, got::add);
        }
        assertThat(got).hasSize(all.size());
    }

    @Test
    void aCorruptedFrameIsDropped() throws IOException {
        byte[] good = HexFormat.of().parseHex(frames().get(4).getAsJsonObject().get("hex").getAsString());
        byte[] bad = good.clone();
        bad[10] ^= 0x40;
        assertThat(read(bad)).isEmpty();
        assertThat(read(good)).hasSize(1);
    }

    @Test
    void ourHeartbeatIsAValidFrame() {
        byte[] beat = Mavlink.groundStationHeartbeat(9, 255, 190);
        List<Mavlink.Frame> got = read(beat);
        assertThat(got).hasSize(1);
        assertThat(got.get(0).system()).isEqualTo(255);
        assertThat(Mavlink.decode(got.get(0)).orElseThrow()).isInstanceOfSatisfying(Mavlink.Heartbeat.class,
            h -> assertThat(h.type()).isEqualTo(6));
    }

    @Test
    void aVehicleBecomesARotaryWingDroneTrackWithItsHeightAboveTheEllipsoid() throws IOException {
        Vehicle v = new Vehicle(7);
        Instant now = Instant.parse("2026-11-29T12:00:00Z");
        for (JsonElement el : frames()) {
            for (Mavlink.Frame f : read(HexFormat.of().parseHex(el.getAsJsonObject().get("hex").getAsString()))) {
                Mavlink.decode(f).ifPresent(m -> v.apply(m, now));
            }
        }
        assertThat(v.cotType()).isEqualTo("a-f-A-M-H-Q");
        assertThat(v.kind()).isEqualTo("Quadcopter");
        assertThat(v.modeName()).isEqualTo("Loiter");
        assertThat(v.battery).isEqualTo(87);
        assertThat(v.separation).isCloseTo(-32.8, within(1e-9));
        String cot = v.toCot("me.UAS7", "me", "VIPER", now);
        assertThat(cot).contains("type=\"a-f-A-M-H-Q\"").contains("uid=\"me.UAS7\"")
            .contains("callsign=\"UAS 7\"").contains("relation=\"p-p\"").contains("stale=\"2026-11-29T12:00:15.000Z\"");
    }
}
