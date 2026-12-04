package sa.core.cot;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** TAK data packages, the zip files ATAK, WinTAK and TAKX import, holding map items as CoT. */
public final class DataPackages {

    public static final String MANIFEST = "MANIFEST/manifest.xml";
    private static final Pattern ZIP_ENTRY = Pattern.compile("zipEntry=\"([^\"]+)\"");
    private static final int MAX_ENTRY = 16 * 1024 * 1024;
    private static final long MAX_TOTAL = 128L * 1024 * 1024;

    private DataPackages() {
    }

    /** Writes a package with its manifest and one CoT file per event. */
    public static void write(OutputStream out, String uid, String name, List<CotEvent> events) throws IOException {
        write(out, uid, name, events, List.of());
    }

    /** Writes a package with its manifest, one CoT file per event and the given files under files. */
    public static void write(OutputStream out, String uid, String name, List<CotEvent> events,
                             List<java.nio.file.Path> attachments) throws IOException {
        Map<String, CotEvent> entries = new LinkedHashMap<>();
        for (CotEvent e : events) {
            String safe = entryName(e.uid());
            entries.put(safe + "/" + safe + ".cot", e);
        }
        StringBuilder m = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        m.append("<MissionPackageManifest version=\"2\">\n  <Configuration>\n");
        m.append("    <Parameter name=\"uid\" value=\"").append(xml(uid)).append("\"/>\n");
        m.append("    <Parameter name=\"name\" value=\"").append(xml(name)).append("\"/>\n");
        m.append("  </Configuration>\n  <Contents>\n");
        entries.forEach((path, e) -> m.append("    <Content ignore=\"false\" zipEntry=\"").append(xml(path)).append("\">\n")
            .append("      <Parameter name=\"uid\" value=\"").append(xml(e.uid())).append("\"/>\n")
            .append("      <Parameter name=\"isCoT\" value=\"true\"/>\n    </Content>\n"));
        Map<String, java.nio.file.Path> fileEntries = new LinkedHashMap<>();
        for (java.nio.file.Path f : attachments) {
            String safe = entryName(f.getFileName().toString());
            String entry = "files/" + safe;
            for (int i = 2; fileEntries.containsKey(entry); i++) {
                entry = "files/" + i + "_" + safe;
            }
            fileEntries.put(entry, f);
        }
        fileEntries.keySet().forEach(path -> m.append("    <Content ignore=\"false\" zipEntry=\"").append(xml(path))
            .append("\"/>\n"));
        m.append("  </Contents>\n</MissionPackageManifest>\n");
        ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8);
        zip.putNextEntry(new ZipEntry(MANIFEST));
        zip.write(m.toString().getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
        for (Map.Entry<String, CotEvent> en : entries.entrySet()) {
            zip.putNextEntry(new ZipEntry(en.getKey()));
            zip.write(CotXml.write(en.getValue()).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        for (Map.Entry<String, java.nio.file.Path> en : fileEntries.entrySet()) {
            zip.putNextEntry(new ZipEntry(en.getKey()));
            java.nio.file.Files.copy(en.getValue(), zip);
            zip.closeEntry();
        }
        zip.finish();
    }

    /** Reads the CoT events a package's manifest lists, skipping entries that do not parse. */
    public static List<CotEvent> read(InputStream in) throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(in, StandardCharsets.UTF_8)) {
            for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                // Attachments are left in the zip, since only the manifest and CoT files are read here.
                if (!e.isDirectory() && (e.getName().equals(MANIFEST) || e.getName().endsWith(".cot"))) {
                    byte[] data = limited(zip);
                    total += data.length;
                    if (total > MAX_TOTAL) {
                        throw new IOException("the package's CoT files add up to more than " + MAX_TOTAL + " bytes");
                    }
                    files.put(e.getName(), data);
                }
            }
        }
        byte[] manifest = files.get(MANIFEST);
        List<String> listed = new ArrayList<>();
        if (manifest != null) {
            Matcher m = ZIP_ENTRY.matcher(new String(manifest, StandardCharsets.UTF_8));
            while (m.find()) {
                listed.add(unxml(m.group(1)));
            }
        } else {
            files.keySet().stream().filter(n -> n.endsWith(".cot")).forEach(listed::add);
        }
        List<CotEvent> out = new ArrayList<>();
        for (String path : listed) {
            byte[] data = files.get(path);
            if (data != null && path.endsWith(".cot")) {
                try {
                    out.add(CotXml.parse(new String(data, StandardCharsets.UTF_8)));
                } catch (RuntimeException e) {
                    // A broken entry does not stop the rest.
                }
            }
        }
        return out;
    }

    // A zip entry name from a UID or file name, with path separators, reserved characters and parent steps replaced.
    static String entryName(String name) {
        String safe = name.replaceAll("[\\\\/:*?\"<>|]", "_").replace("..", "__");
        return safe.isBlank() ? "_" : safe;
    }

    private static byte[] limited(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int n;
        while ((n = in.read(chunk)) > 0) {
            if (buf.size() + n > MAX_ENTRY) {
                throw new IOException("a file in the package is larger than " + MAX_ENTRY + " bytes");
            }
            buf.write(chunk, 0, n);
        }
        return buf.toByteArray();
    }

    private static String xml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String unxml(String s) {
        return s.replace("&quot;", "\"").replace("&gt;", ">").replace("&lt;", "<").replace("&amp;", "&");
    }
}
