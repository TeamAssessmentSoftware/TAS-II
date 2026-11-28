package sa.app.maps;

import java.awt.Component;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import javax.swing.filechooser.FileNameExtensionFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.app.AppContext;
import sa.app.globe.GlobePane;
import sa.app.model.FileOverlays;
import sa.app.model.MapItem;
import sa.core.geo.GeoPoint;
import sa.core.geo.Geodesy;
import sa.core.kml.Kml;
import sa.engine.CameraState;

/**
 * The KML/KMZ Import and Export buttons on the Maps and Data tabs, files dropped on a globe and the --import
 * start option. Imported files land under Overlays ▸ File Overlays and the focused globe flies to them.
 */
public final class FileImport {

    private static final Logger LOG = LoggerFactory.getLogger(FileImport.class);
    // KMZ archives are capped at this inside the reader; plain KML files get the same limit here
    private static final long MAX_FILE_BYTES = 64L * 1024 * 1024;
    // file managers on Linux offer text/uri-list; Java turns it into a file list on most, not all
    private static final DataFlavor URI_LIST = uriList();
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm").withZone(ZoneOffset.UTC);

    private FileImport() {
    }

    /** KML/KMZ Import: asks for one or more files and imports them. */
    public static void choose(Component parent, AppContext app) {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("KML/KMZ Import");
        fc.setMultiSelectionEnabled(true);
        fc.setFileFilter(new FileNameExtensionFilter("KML and KMZ files", "kml", "kmz"));
        if (fc.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) {
            List<Path> files = new ArrayList<>();
            for (File f : fc.getSelectedFiles()) {
                files.add(f.toPath());
            }
            open(parent, app, files);
        }
    }

    /**
     * Reads the files off the event thread, then adds each as a file overlay. Files that are not KML or KMZ
     * are reported, not guessed at. {@code parent} null means no dialogs, for --import.
     */
    public static void open(Component parent, AppContext app, List<Path> files) {
        Thread.startVirtualThread(() -> {
            for (Path file : files) {
                String name = file.getFileName().toString();
                try {
                    if (!isKml(file)) {
                        throw new IOException("only KML and KMZ files can be imported so far");
                    }
                    if (Files.size(file) > MAX_FILE_BYTES) {
                        throw new IOException("the file is larger than 64 MB");
                    }
                    List<Kml.Feature> features = Kml.read(file);
                    SwingUtilities.invokeLater(() -> add(app, name, features));
                } catch (IOException | RuntimeException e) {
                    LOG.warn("could not import {}", file, e);
                    String msg = "Could not import " + name + ": " + e.getMessage();
                    app.notify(msg);
                    if (parent != null) {
                        SwingUtilities.invokeLater(() ->
                            JOptionPane.showMessageDialog(parent, msg, "KML/KMZ Import", JOptionPane.WARNING_MESSAGE));
                    }
                }
            }
        });
    }

    /** KML/KMZ Export: writes every item shown on the map to a .kml or .kmz file the user names. */
    public static void export(Component parent, AppContext app) {
        List<MapItem> items = app.store.all().stream().filter(i -> !app.store.isHidden(i.uid())).toList();
        if (items.isEmpty()) {
            JOptionPane.showMessageDialog(parent, "There is nothing on the map to export.", "KML/KMZ Export",
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("KML/KMZ Export");
        FileNameExtensionFilter kml = new FileNameExtensionFilter("KML file (.kml)", "kml");
        FileNameExtensionFilter kmz = new FileNameExtensionFilter("KMZ file (.kmz)", "kmz");
        fc.addChoosableFileFilter(kml);
        fc.addChoosableFileFilter(kmz);
        fc.setFileFilter(kml);
        String docName = sa.app.Product.NAME + " export " + STAMP.format(Instant.now());
        fc.setSelectedFile(new File(docName + ".kml"));
        if (fc.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path out = fc.getSelectedFile().toPath();
        String lower = out.getFileName().toString().toLowerCase(Locale.ROOT);
        boolean zip = lower.endsWith(".kmz") || (!lower.endsWith(".kml") && fc.getFileFilter() == kmz);
        if (!lower.endsWith(".kml") && !lower.endsWith(".kmz")) {
            out = out.resolveSibling(out.getFileName() + (zip ? ".kmz" : ".kml"));
        }
        if (Files.exists(out) && JOptionPane.showConfirmDialog(parent, out.getFileName() + " exists. Replace it?",
            "KML/KMZ Export", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
            return;
        }
        List<Kml.Feature> features = KmlFiles.toFeatures(items);
        try {
            if (zip) {
                Files.write(out, Kml.writeKmz(docName, features));
            } else {
                Files.writeString(out, Kml.write(docName, features));
            }
            app.notify("Exported " + features.size() + " features to " + out);
        } catch (IOException e) {
            LOG.warn("could not export to {}", out, e);
            JOptionPane.showMessageDialog(parent, "Could not write " + out + ": " + e.getMessage(), "KML/KMZ Export",
                JOptionPane.WARNING_MESSAGE);
        }
    }

    /** Lets files be dragged onto the globes, as TAKX imports them. */
    public static void acceptDrops(JComponent target, AppContext app) {
        target.setTransferHandler(new TransferHandler() {
            @Override
            public boolean canImport(TransferSupport s) {
                return s.isDrop() && (s.isDataFlavorSupported(DataFlavor.javaFileListFlavor) || s.isDataFlavorSupported(URI_LIST));
            }

            @Override
            public boolean importData(TransferSupport s) {
                List<Path> files = dropped(s.getTransferable());
                if (files.isEmpty()) {
                    return false;
                }
                open(SwingUtilities.getWindowAncestor(target), app, files);
                return true;
            }
        });
    }

    private static DataFlavor uriList() {
        try {
            return new DataFlavor("text/uri-list;class=java.lang.String");
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    // the files in a drop, from a Java file list or a text/uri-list of file: URIs
    static List<Path> dropped(Transferable t) {
        List<Path> out = new ArrayList<>();
        try {
            if (t.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                for (Object o : (List<?>) t.getTransferData(DataFlavor.javaFileListFlavor)) {
                    out.add(((File) o).toPath());
                }
            } else if (t.isDataFlavorSupported(URI_LIST)) {
                for (String line : ((String) t.getTransferData(URI_LIST)).split("\r?\n")) {
                    if (line.startsWith("file:")) {
                        out.add(Path.of(URI.create(line.strip())));
                    }
                }
            }
        } catch (Exception e) {
            LOG.warn("could not read the dropped files", e);
        }
        return out;
    }

    private static boolean isKml(Path file) {
        String n = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return n.endsWith(".kml") || n.endsWith(".kmz");
    }

    // adds one read file to the map and the Overlays tree, then shows it on the focused globe
    private static void add(AppContext app, String name, List<Kml.Feature> features) {
        String id = UUID.randomUUID().toString().substring(0, 8);
        List<MapItem> items = KmlFiles.toItems(id, features, app.comms.identity(), Instant.now());
        if (items.isEmpty()) {
            app.notify(name + " has no placemarks, lines or polygons to show.");
            return;
        }
        app.store.putAll(items);
        app.files.add(new FileOverlays.Overlay(id, name, items.stream().map(MapItem::uid).toList()));
        app.notify("Imported " + items.size() + " items from " + name);
        goTo(app, items);
    }

    /** Flies the focused globe to show all the given items; Overlays uses it for a whole file. */
    public static void goTo(AppContext app, List<MapItem> items) {
        GlobePane g = app.activeGlobe();
        if (g == null || g.controller() == null || items.isEmpty()) {
            return;
        }
        double minLat = 90;
        double maxLat = -90;
        double minLon = 180;
        double maxLon = -180;
        for (MapItem i : items) {
            List<GeoPoint> pts = new ArrayList<>(List.of(i.position()));
            if (i.shapeOrNull() != null) {
                i.shapeOrNull().lines().forEach(pts::addAll);
            }
            for (GeoPoint p : pts) {
                minLat = Math.min(minLat, p.latitude());
                maxLat = Math.max(maxLat, p.latitude());
                minLon = Math.min(minLon, p.longitude());
                maxLon = Math.max(maxLon, p.longitude());
            }
        }
        double span = Geodesy.inverse(GeoPoint.of(minLat, minLon), GeoPoint.of(maxLat, maxLon)).distanceMetres();
        double height = Math.clamp(span * 1.5, 2_000, 15_000_000);
        g.controller().flyTo(CameraState.lookingDown((minLat + maxLat) / 2, (minLon + maxLon) / 2, height), 1200);
    }
}
