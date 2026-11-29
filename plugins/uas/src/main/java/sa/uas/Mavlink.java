package sa.uas;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/** MAVLink v1 and v2 framing and the handful of telemetry messages a ground station shows. */
final class Mavlink {

    static final int HEARTBEAT = 0;
    static final int SYS_STATUS = 1;
    static final int GPS_RAW_INT = 24;
    static final int ATTITUDE = 30;
    static final int GLOBAL_POSITION_INT = 33;
    static final int VFR_HUD = 74;

    private static final int V1 = 0xFE;
    private static final int V2 = 0xFD;
    private static final int SIGNED = 0x01;
    private static final int SIGNATURE = 13;

    // Each message's CRC seed and full payload length with extensions, from the common dialect.
    private static final Map<Integer, int[]> INFO = Map.of(HEARTBEAT, new int[] {50, 9}, SYS_STATUS, new int[] {124, 43},
        GPS_RAW_INT, new int[] {24, 52}, ATTITUDE, new int[] {39, 28}, GLOBAL_POSITION_INT, new int[] {104, 28},
        VFR_HUD, new int[] {20, 20});

    private Mavlink() {
    }

    /** One checked frame: who sent it and its payload, padded with the zeros MAVLink 2 leaves off. */
    record Frame(int version, int sequence, int system, int component, int messageId, byte[] payload) {
    }

    sealed interface Message permits Heartbeat, SysStatus, GpsRaw, Attitude, GlobalPosition, VfrHud {
    }

    /** Vehicle type, autopilot, armed flag, flight mode number and state. */
    record Heartbeat(int type, int autopilot, int baseMode, long customMode, int systemStatus) implements Message {
        boolean armed() {
            return (baseMode & 0x80) != 0;
        }
    }

    /** Battery voltage in millivolts, current in centiamps and charge left in percent, or -1 when unknown. */
    record SysStatus(int voltageMv, int currentCa, int remainingPercent) implements Message {
    }

    /** GPS fix type, satellites, position in 1e-7 degrees, height above sea level and above the ellipsoid in mm. */
    record GpsRaw(int fixType, int satellites, int lat, int lon, int altMm, Integer altEllipsoidMm) implements Message {
    }

    /** Roll, pitch and yaw in radians. */
    record Attitude(float roll, float pitch, float yaw) implements Message {
    }

    /** Fused position in 1e-7 degrees, height above sea level and home in mm, velocity in cm/s, heading in cdeg. */
    record GlobalPosition(int lat, int lon, int altMm, int relativeAltMm, int vx, int vy, int vz, int headingCdeg)
        implements Message {
    }

    /** Air and ground speed in m/s, heading in degrees, throttle in percent, height in m and climb in m/s. */
    record VfrHud(float airspeed, float groundspeed, int heading, int throttle, float alt, float climb) implements Message {
    }

    /** Splits a byte stream into checked frames, keeping a partial frame for the next call. */
    static final class Reader {
        private byte[] buf = new byte[0];

        void feed(byte[] data, int length, Consumer<Frame> out) {
            byte[] all = Arrays.copyOf(buf, buf.length + length);
            System.arraycopy(data, 0, all, buf.length, length);
            int at = 0;
            while (at < all.length) {
                int stx = all[at] & 0xFF;
                if (stx != V1 && stx != V2) {
                    at++;
                    continue;
                }
                int header = stx == V1 ? 6 : 10;
                if (all.length - at < header) {
                    break;
                }
                int len = all[at + 1] & 0xFF;
                boolean signed = stx == V2 && (all[at + 2] & SIGNED) != 0;
                int total = header + len + 2 + (signed ? SIGNATURE : 0);
                if (all.length - at < total) {
                    break;
                }
                Optional<Frame> f = check(all, at, stx, len, header);
                if (f.isPresent()) {
                    out.accept(f.get());
                    at += total;
                } else {
                    at++;
                }
            }
            buf = Arrays.copyOfRange(all, at, all.length);
        }
    }

    // A frame when its CRC matches, or empty for bad data and messages the plugin does not know.
    private static Optional<Frame> check(byte[] b, int at, int stx, int len, int header) {
        int id = stx == V1 ? b[at + 5] & 0xFF
            : (b[at + 7] & 0xFF) | (b[at + 8] & 0xFF) << 8 | (b[at + 9] & 0xFF) << 16;
        int[] info = INFO.get(id);
        if (info == null) {
            return Optional.empty();
        }
        int crc = crc(b, at + 1, header - 1 + len);
        crc = accumulate(info[0], crc);
        int wire = (b[at + header + len] & 0xFF) | (b[at + header + len + 1] & 0xFF) << 8;
        if (crc != wire) {
            return Optional.empty();
        }
        byte[] payload = Arrays.copyOf(Arrays.copyOfRange(b, at + header, at + header + len), Math.max(len, info[1]));
        int seq = b[at + (stx == V1 ? 2 : 4)] & 0xFF;
        int sys = b[at + (stx == V1 ? 3 : 5)] & 0xFF;
        int comp = b[at + (stx == V1 ? 4 : 6)] & 0xFF;
        return Optional.of(new Frame(stx == V1 ? 1 : 2, seq, sys, comp, id, payload));
    }

    /** The message a frame carries, or empty for one the plugin does not read. */
    static Optional<Message> decode(Frame f) {
        ByteBuffer p = ByteBuffer.wrap(f.payload()).order(ByteOrder.LITTLE_ENDIAN);
        return Optional.ofNullable(switch (f.messageId()) {
            case HEARTBEAT -> new Heartbeat(p.get(4) & 0xFF, p.get(5) & 0xFF, p.get(6) & 0xFF,
                p.getInt(0) & 0xFFFFFFFFL, p.get(7) & 0xFF);
            case SYS_STATUS -> new SysStatus(p.getShort(14) & 0xFFFF, p.getShort(16), p.get(30));
            case GPS_RAW_INT -> new GpsRaw(p.get(28) & 0xFF, p.get(29) & 0xFF, p.getInt(8), p.getInt(12), p.getInt(16),
                f.version() == 2 && f.payload().length >= 34 && hasExtension(f) ? p.getInt(30) : null);
            case ATTITUDE -> new Attitude(p.getFloat(4), p.getFloat(8), p.getFloat(12));
            case GLOBAL_POSITION_INT -> new GlobalPosition(p.getInt(4), p.getInt(8), p.getInt(12), p.getInt(16),
                p.getShort(20), p.getShort(22), p.getShort(24), p.getShort(26) & 0xFFFF);
            case VFR_HUD -> new VfrHud(p.getFloat(0), p.getFloat(4), p.getShort(16), p.getShort(18) & 0xFFFF,
                p.getFloat(8), p.getFloat(12));
            default -> null;
        });
    }

    // MAVLink 2 senders that fill alt_ellipsoid send its bytes, and a zero height above the ellipsoid is not real.
    private static boolean hasExtension(Frame f) {
        ByteBuffer p = ByteBuffer.wrap(f.payload()).order(ByteOrder.LITTLE_ENDIAN);
        return p.getInt(30) != 0;
    }

    /** A MAVLink 2 heartbeat from a ground station, which asks many autopilots to stream their telemetry. */
    static byte[] groundStationHeartbeat(int sequence, int system, int component) {
        byte[] payload = new byte[9];
        payload[4] = 6;
        payload[5] = 8;
        payload[8] = 3;
        return frameV2(sequence, system, component, HEARTBEAT, payload);
    }

    // Writes a MAVLink 2 frame, leaving off trailing zeros of the payload as the protocol does.
    static byte[] frameV2(int sequence, int system, int component, int id, byte[] payload) {
        int len = payload.length;
        while (len > 1 && payload[len - 1] == 0) {
            len--;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(V2);
        out.write(len);
        out.write(0);
        out.write(0);
        out.write(sequence & 0xFF);
        out.write(system);
        out.write(component);
        out.write(id & 0xFF);
        out.write(id >> 8 & 0xFF);
        out.write(id >> 16 & 0xFF);
        out.write(payload, 0, len);
        byte[] head = out.toByteArray();
        int crc = accumulate(INFO.get(id)[0], crc(head, 1, head.length - 1));
        out.write(crc & 0xFF);
        out.write(crc >> 8 & 0xFF);
        return out.toByteArray();
    }

    // CRC-16/MCRF4XX over a run of bytes, as MAVLink computes it.
    static int crc(byte[] b, int from, int count) {
        int crc = 0xFFFF;
        for (int i = from; i < from + count; i++) {
            crc = accumulate(b[i] & 0xFF, crc);
        }
        return crc;
    }

    private static int accumulate(int data, int crc) {
        int tmp = (data ^ (crc & 0xFF)) & 0xFF;
        tmp = (tmp ^ (tmp << 4)) & 0xFF;
        return ((crc >> 8) ^ (tmp << 8) ^ (tmp << 3) ^ (tmp >> 4)) & 0xFFFF;
    }
}
