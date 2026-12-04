package sa.core.tiles;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Reads one layer of a Mapbox vector tile. */
public final class VectorTile {

    /** A feature with its x and y pairs per part, where the tile spans 0 to 1. */
    public record Feature(Map<String, Object> properties, List<double[]> parts) {

        public double number(String key) {
            return properties.get(key) instanceof Number n ? n.doubleValue() : 0;
        }

        public String text(String key) {
            return properties.get(key) instanceof String s ? s : "";
        }
    }

    private VectorTile() {
    }

    /** The features of a named layer, or none when the tile lacks it. */
    public static List<Feature> layer(byte[] tile, String name) throws IOException {
        ProtoReader in = new ProtoReader(tile);
        while (in.more()) {
            int tag = (int) in.varint();
            if (tag != (3 << 3 | 2)) {
                in.skip(tag & 7);
                continue;
            }
            List<Feature> found = readLayer(in.message(), name);
            if (found != null) {
                return found;
            }
        }
        return List.of();
    }

    private static List<Feature> readLayer(ProtoReader in, String wanted) throws IOException {
        String name = "";
        double extent = 4096;
        List<ProtoReader> features = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        while (in.more()) {
            int tag = (int) in.varint();
            switch (tag >>> 3) {
                case 1 -> name = in.text();
                case 2 -> features.add(in.message());
                case 3 -> keys.add(in.text());
                case 4 -> values.add(value(in.message()));
                case 5 -> extent = Math.max(1, in.varint());
                default -> in.skip(tag & 7);
            }
        }
        if (!name.equals(wanted)) {
            return null;
        }
        List<Feature> out = new ArrayList<>(features.size());
        for (ProtoReader f : features) {
            out.add(feature(f, keys, values, extent));
        }
        return out;
    }

    private static Feature feature(ProtoReader in, List<String> keys, List<Object> values, double extent)
        throws IOException {
        Map<String, Object> properties = new HashMap<>();
        List<double[]> parts = new ArrayList<>();
        while (in.more()) {
            int tag = (int) in.varint();
            switch (tag >>> 3) {
                case 2 -> {
                    ProtoReader tags = in.message();
                    while (tags.more()) {
                        int k = (int) tags.varint();
                        int v = (int) tags.varint();
                        if (k < 0 || v < 0 || k >= keys.size() || v >= values.size()) {
                            throw new IOException("The tile has a broken property");
                        }
                        properties.put(keys.get(k), values.get(v));
                    }
                }
                case 4 -> geometry(in.message(), extent, parts);
                default -> in.skip(tag & 7);
            }
        }
        return new Feature(properties, parts);
    }

    private static void geometry(ProtoReader in, double extent, List<double[]> parts) throws IOException {
        long x = 0;
        long y = 0;
        List<Double> part = new ArrayList<>();
        while (in.more()) {
            int command = (int) in.varint();
            int kind = command & 7;
            for (int i = command >>> 3; i > 0 && kind != 7; i--) {
                if (kind == 1 && !part.isEmpty()) {
                    parts.add(part.stream().mapToDouble(Double::doubleValue).toArray());
                    part.clear();
                }
                x += signed(in.varint());
                y += signed(in.varint());
                part.add(x / extent);
                part.add(y / extent);
            }
        }
        if (!part.isEmpty()) {
            parts.add(part.stream().mapToDouble(Double::doubleValue).toArray());
        }
    }

    private static Object value(ProtoReader in) throws IOException {
        Object v = "";
        while (in.more()) {
            int tag = (int) in.varint();
            v = switch (tag >>> 3) {
                case 1 -> in.text();
                case 2 -> (double) Float.intBitsToFloat((int) in.fixed(4));
                case 3 -> Double.longBitsToDouble(in.fixed(8));
                case 4, 5 -> (double) in.varint();
                case 6 -> (double) signed(in.varint());
                case 7 -> in.varint() != 0;
                default -> {
                    in.skip(tag & 7);
                    yield v;
                }
            };
        }
        return v;
    }

    private static long signed(long v) {
        return (v >>> 1) ^ -(v & 1);
    }
}
