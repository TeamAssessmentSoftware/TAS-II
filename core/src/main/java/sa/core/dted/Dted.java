package sa.core.dted;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** DTED elevation cells, the one degree grids of heights above sea level that military mapping uses. */
public final class Dted {

    private static final int UHL = 80;
    private static final int DATA = 80 + 648 + 2700;
    private static final int VOID = -32767;

    private Dted() {
    }

    /** One cell: its south-west corner, post spacing in degrees, post counts, level and the heights. */
    public record Cell(Path file, double west, double south, double lonStep, double latStep, int columns, int rows,
                       int level, ByteBuffer data) {

        public double east() {
            return west + lonStep * (columns - 1);
        }

        public double north() {
            return south + latStep * (rows - 1);
        }

        public boolean covers(double lat, double lon) {
            return lat >= south && lat <= north() && lon >= west && lon <= east();
        }

        /** The height of one post in meters, or NaN where the data is void. */
        public double post(int column, int row) {
            int at = DATA + column * (12 + 2 * rows) + 8 + 2 * row;
            int raw = data.getShort(at) & 0xFFFF;
            int value = (raw & 0x8000) != 0 ? -(raw & 0x7FFF) : raw;
            return value == VOID || raw == 0xFFFF ? Double.NaN : value;
        }

        /** The height at a point from its four nearest posts, or NaN outside the cell or next to void data. */
        public double height(double lat, double lon) {
            if (!covers(lat, lon)) {
                return Double.NaN;
            }
            double x = (lon - west) / lonStep;
            double y = (lat - south) / latStep;
            // Points on the last row or column use the square below them, so the edge reads its own posts exactly.
            int c = Math.min((int) Math.floor(x), columns - 2);
            int r = Math.min((int) Math.floor(y), rows - 2);
            double u = x - c;
            double v = y - r;
            double a = post(c, r);
            double b = post(c + 1, r);
            double d = post(c, r + 1);
            double e = post(c + 1, r + 1);
            return (a * (1 - u) + b * u) * (1 - v) + (d * (1 - u) + e * u) * v;
        }

        /** Post spacing along the ground in meters, the cell's resolution. */
        public double spacingMeters() {
            return latStep * 111_320.0;
        }
    }

    /** Opens a DTED file and maps its heights into memory. */
    public static Cell read(Path file) throws IOException {
        try (FileChannel ch = FileChannel.open(file, StandardOpenOption.READ)) {
            if (ch.size() < DATA) {
                throw new IOException(file.getFileName() + " is too short to be DTED");
            }
            ByteBuffer data = ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size()).order(ByteOrder.BIG_ENDIAN);
            byte[] uhl = new byte[UHL];
            data.get(0, uhl);
            String h = new String(uhl, StandardCharsets.US_ASCII);
            if (!h.startsWith("UHL")) {
                throw new IOException(file.getFileName() + " has no DTED header");
            }
            double west = angle(h.substring(4, 12));
            double south = angle(h.substring(12, 20));
            double lonStep = Integer.parseInt(h.substring(20, 24).trim()) / 36_000.0;
            double latStep = Integer.parseInt(h.substring(24, 28).trim()) / 36_000.0;
            int columns = Integer.parseInt(h.substring(47, 51).trim());
            int rows = Integer.parseInt(h.substring(51, 55).trim());
            if (columns < 2 || rows < 2 || ch.size() < DATA + (long) columns * (12 + 2L * rows)) {
                throw new IOException(file.getFileName() + " is cut short");
            }
            String dsi = new String(uhl.length < 3 ? uhl : readAscii(data, UHL, 648), StandardCharsets.US_ASCII);
            int level = dsi.length() > 64 && dsi.startsWith("DSI") ? levelOf(dsi.substring(59, 64)) : guessLevel(latStep);
            return new Cell(file, west, south, lonStep, latStep, columns, rows, level, data);
        } catch (NumberFormatException | IndexOutOfBoundsException e) {
            throw new IOException(file.getFileName() + " has a damaged DTED header", e);
        }
    }

    // Reads a DDDMMSSH angle such as 0780000W.
    static double angle(String s) {
        String t = s.trim();
        char hemisphere = t.charAt(t.length() - 1);
        String digits = t.substring(0, t.length() - 1);
        int sec = Integer.parseInt(digits.substring(digits.length() - 2));
        int min = Integer.parseInt(digits.substring(digits.length() - 4, digits.length() - 2));
        int deg = Integer.parseInt(digits.substring(0, digits.length() - 4));
        double v = deg + min / 60.0 + sec / 3600.0;
        return hemisphere == 'S' || hemisphere == 'W' ? -v : v;
    }

    private static byte[] readAscii(ByteBuffer data, int at, int length) {
        byte[] b = new byte[length];
        data.get(at, b);
        return b;
    }

    // The DSI record names the level as DTED0, DTED1 or DTED2.
    private static int levelOf(String s) {
        String t = s.trim();
        return t.startsWith("DTED") && t.length() == 5 && Character.isDigit(t.charAt(4)) ? t.charAt(4) - '0' : -1;
    }

    private static int guessLevel(double latStep) {
        double seconds = latStep * 3600;
        return seconds >= 29 ? 0 : seconds >= 2.9 ? 1 : 2;
    }
}
