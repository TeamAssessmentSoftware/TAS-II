package sa.app.model;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.core.cot.CotEvent;
import sa.core.cot.CotXml;

/**
 * The map's content as a project file, the way TAKX keeps projects: our own items, imported files and received
 * items their sender marked archive (routes, shapes), each as the CoT it came as. Live contact positions are
 * left out. ProjectFiles loads one at start, saves after changes and on exit, and runs New, Open, Save and
 * Save As.
 *
 * <p>Format, UTF-8 lines: {@code TASII-PROJECT 1}; {@code overlay <id> <name> <uids>} per imported file;
 * {@code item <origin> <hidden 0|1> <CoT XML>} per item, with name, uids and XML in base64.
 */
public final class Project {

    public static final String EXTENSION = "tasii";
    private static final String MAGIC = "TASII-PROJECT 1";
    private static final Logger LOG = LoggerFactory.getLogger(Project.class);

    /** What a project file holds once read. */
    public record Content(List<MapItem> items, Set<String> hidden, List<FileOverlays.Overlay> overlays) {
    }

    private Project() {
    }

    /** Whether an item belongs in the project: everything but contacts and received items not marked archive. */
    public static boolean keeps(MapItem i) {
        if (i.lastEvent() == null || i.kind() == MapItem.Kind.CONTACT) {
            return false;
        }
        return switch (i.origin()) {
            case MINE, FILE -> true;
            case MESH, SERVER -> i.lastEvent().detailChild("archive").isPresent();
        };
    }

    public static void save(Path file, MapItemStore store, FileOverlays files) throws IOException {
        StringBuilder sb = new StringBuilder(MAGIC).append('\n');
        for (FileOverlays.Overlay o : files.all()) {
            sb.append("overlay ").append(o.id()).append(' ').append(b64(o.name())).append(' ')
                .append(b64(String.join("\n", o.uids()))).append('\n');
        }
        for (MapItem i : store.all()) {
            if (keeps(i)) {
                sb.append("item ").append(i.origin()).append(' ').append(store.isHidden(i.uid()) ? 1 : 0).append(' ')
                    .append(b64(CotXml.write(i.lastEvent()))).append('\n');
            }
        }
        Path dir = file.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        // written beside it and moved over it, so a crash mid-write never leaves half a project
        Path tmp = dir.resolve(file.getFileName() + ".tmp");
        Files.writeString(tmp, sb, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Reads a project; a line that does not parse is skipped and logged, since files can come from others. An
     * item stays ours only if its CoT names {@code selfUid} as creator; others load as file items, so deleting
     * them never sends a delete for someone else's item.
     */
    public static Content read(Path file, String selfUid) throws IOException {
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        if (lines.isEmpty() || !lines.get(0).equals(MAGIC)) {
            throw new IOException(file.getFileName() + " is not a TAS II project");
        }
        List<MapItem> items = new ArrayList<>();
        Set<String> hidden = new HashSet<>();
        List<FileOverlays.Overlay> overlays = new ArrayList<>();
        for (int n = 1; n < lines.size(); n++) {
            String[] f = lines.get(n).split(" ");
            try {
                if (f[0].equals("overlay") && f.length == 4) {
                    overlays.add(new FileOverlays.Overlay(f[1], unb64(f[2]), Arrays.asList(unb64(f[3]).split("\n"))));
                } else if (f[0].equals("item") && f.length == 4) {
                    MapItem.Origin origin = MapItem.Origin.valueOf(f[1]);
                    CotEvent e = CotXml.parse(unb64(f[3]));
                    if (origin == MapItem.Origin.MINE && !createdBy(e, selfUid)) {
                        origin = MapItem.Origin.FILE;
                    }
                    items.add(MapItem.from(e, origin));
                    if (f[2].equals("1")) {
                        hidden.add(e.uid());
                    }
                }
            } catch (RuntimeException e) {
                LOG.warn("skipped line {} of {}: {}", n + 1, file, e.getMessage());
            }
        }
        return new Content(items, hidden, overlays);
    }

    // shapes and routes name their creator in <creator>, markers in their parent link
    private static boolean createdBy(CotEvent e, String uid) {
        if (e.detailChild("creator").map(c -> uid.equals(c.attr("uid"))).orElse(false)) {
            return true;
        }
        return e.detail().children().stream().anyMatch(c -> c.name().equals("link") && "p-p".equals(c.attr("relation"))
            && uid.equals(c.attr("uid")));
    }

    private static String b64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String unb64(String s) {
        return new String(Base64.getDecoder().decode(s), StandardCharsets.UTF_8);
    }
}
