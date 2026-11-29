package sa.app.maps;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;

/** Writes map tiles into an MBTiles file, adding to any tiles it already holds. */
final class MbTilesWriter implements AutoCloseable {

    // Tiles written between commits.
    private static final int BATCH = 64;

    private final Connection db;
    private final PreparedStatement has;
    private final PreparedStatement put;
    private int pending;
    private String format;

    /** Opens or creates the file and records its name, credit and whether it holds terrain heights. */
    MbTilesWriter(Path file, String name, String credit, boolean heights) throws IOException {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            db = new org.sqlite.SQLiteConfig().createConnection("jdbc:sqlite:" + file.toAbsolutePath());
            try (Statement s = db.createStatement()) {
                s.execute("CREATE TABLE IF NOT EXISTS metadata (name TEXT, value TEXT)");
                s.execute("CREATE UNIQUE INDEX IF NOT EXISTS metadata_name ON metadata (name)");
                s.execute("CREATE TABLE IF NOT EXISTS tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER,"
                    + " tile_data BLOB)");
                s.execute("CREATE UNIQUE INDEX IF NOT EXISTS tile_index ON tiles (zoom_level, tile_column, tile_row)");
            }
            db.setAutoCommit(false);
            has = db.prepareStatement("SELECT 1 FROM tiles WHERE zoom_level = ? AND tile_column = ? AND tile_row = ?");
            put = db.prepareStatement("INSERT OR REPLACE INTO tiles (zoom_level, tile_column, tile_row, tile_data)"
                + " VALUES (?, ?, ?, ?)");
            format = meta("format");
            setMeta("name", name);
            setMeta("version", "1.1");
            setMeta("type", heights ? "baselayer" : "overlay");
            if (credit != null && !credit.isBlank()) {
                setMeta("attribution", credit);
            }
            if (heights) {
                setMeta("encoding", "terrarium");
            }
            db.commit();
        } catch (SQLException e) {
            throw new IOException("could not open " + file.getFileName() + ": " + e.getMessage(), e);
        }
    }

    /** Whether the file already holds a tile, given in XYZ rows counted from the north. */
    synchronized boolean has(int z, int x, int y) throws IOException {
        try {
            has.setInt(1, z);
            has.setInt(2, x);
            has.setInt(3, (1 << z) - 1 - y);
            try (ResultSet r = has.executeQuery()) {
                return r.next();
            }
        } catch (SQLException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    /** Saves one tile's image bytes, given in XYZ rows counted from the north. */
    synchronized void put(int z, int x, int y, byte[] image) throws IOException {
        try {
            put.setInt(1, z);
            put.setInt(2, x);
            put.setInt(3, (1 << z) - 1 - y);
            put.setBytes(4, image);
            put.executeUpdate();
            if (format == null) {
                String type = TileServer.imageType(image);
                format = type == null ? null : type.substring("image/".length()).replace("jpeg", "jpg");
            }
            if (++pending >= BATCH) {
                db.commit();
                pending = 0;
            }
        } catch (SQLException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    /** Records the zooms the file now holds, its format, and its extent grown to take in the given bounds. */
    synchronized void finish(double[] bounds) throws IOException {
        try {
            try (Statement s = db.createStatement();
                 ResultSet r = s.executeQuery("SELECT min(zoom_level), max(zoom_level), count(*) FROM tiles")) {
                if (r.next() && r.getInt(3) > 0) {
                    setMeta("minzoom", Integer.toString(r.getInt(1)));
                    setMeta("maxzoom", Integer.toString(r.getInt(2)));
                }
            }
            if (format != null) {
                setMeta("format", format);
            }
            double[] b = {bounds[0], bounds[1], bounds[2], bounds[3]};
            // A box across the date line is saved as all longitudes, since MBTiles bounds cannot wrap.
            if (b[2] > 180 || b[0] < -180) {
                b[0] = -180;
                b[2] = 180;
            }
            String old = meta("bounds");
            if (old != null) {
                String[] p = old.split(",");
                if (p.length == 4) {
                    b[0] = Math.min(b[0], Double.parseDouble(p[0].trim()));
                    b[1] = Math.min(b[1], Double.parseDouble(p[1].trim()));
                    b[2] = Math.max(b[2], Double.parseDouble(p[2].trim()));
                    b[3] = Math.max(b[3], Double.parseDouble(p[3].trim()));
                }
            }
            setMeta("bounds", String.format(Locale.ROOT, "%.7f,%.7f,%.7f,%.7f", b[0], b[1], b[2], b[3]));
            db.commit();
            pending = 0;
        } catch (SQLException | NumberFormatException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private String meta(String name) throws SQLException {
        try (PreparedStatement q = db.prepareStatement("SELECT value FROM metadata WHERE name = ?")) {
            q.setString(1, name);
            try (ResultSet r = q.executeQuery()) {
                return r.next() ? r.getString(1) : null;
            }
        }
    }

    private void setMeta(String name, String value) throws SQLException {
        try (PreparedStatement q = db.prepareStatement("INSERT OR REPLACE INTO metadata (name, value) VALUES (?, ?)")) {
            q.setString(1, name);
            q.setString(2, value);
            q.executeUpdate();
        }
    }

    @Override
    public synchronized void close() throws IOException {
        try {
            db.commit();
            db.close();
        } catch (SQLException e) {
            throw new IOException(e.getMessage(), e);
        }
    }
}
