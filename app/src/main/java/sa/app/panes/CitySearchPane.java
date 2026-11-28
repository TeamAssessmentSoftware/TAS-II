package sa.app.panes;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import sa.app.AppContext;
import sa.app.Product;
import sa.app.globe.GlobePane;
import sa.app.model.MapItem;
import sa.app.ui.Icons;
import sa.app.ui.PaneKit;
import sa.core.cot.CotEvent;
import sa.core.cot.XmlElement;
import sa.core.geo.GeoPoint;

/** City Search pane that finds places through Nominatim. */
public final class CitySearchPane {

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private static final String PLACEMARK_TYPE = "b-m-p-s-m";

    private record Result(String name, GeoPoint point, String uid) {
    }

    private CitySearchPane() {
    }

    public static JComponent create(AppContext app) {
        JTextField query = new JTextField(16);
        JButton search = new JButton("Search");
        JLabel status = new JLabel(" ");
        List<Result> results = new ArrayList<>();
        DefaultTableModel model = new DefaultTableModel(new String[] {"Name"}, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
        JTable table = new JTable(model);
        table.setFillsViewportHeight(true);

        // Flies to the chosen result.
        Runnable goTo = () -> {
            int r = table.getSelectedRow();
            GlobePane g = app.activeGlobe();
            if (r >= 0 && g != null && g.controller() != null) {
                g.controller().lookAt(results.get(r).point(), 20_000);
            }
        };
        // Removes this pane's placemarks.
        Runnable clearPlacemarks = () -> {
            results.forEach(res -> app.store.remove(res.uid()));
            results.clear();
            model.setRowCount(0);
        };
        Runnable run = () -> {
            String q = query.getText().trim();
            if (q.isEmpty()) {
                return;
            }
            status.setText("Searching...");
            search.setEnabled(false);
            Thread.ofVirtual().start(() -> {
                try {
                    List<Result> found = lookup(q);
                    SwingUtilities.invokeLater(() -> {
                        clearPlacemarks.run();
                        for (Result res : found) {
                            results.add(res);
                            model.addRow(new Object[] {res.name()});
                            app.store.put(placemark(res));
                        }
                        status.setText(found.isEmpty() ? "No places found." : found.size() + " found.");
                        search.setEnabled(true);
                    });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> {
                        status.setText("Search failed: " + ex.getMessage());
                        search.setEnabled(true);
                    });
                }
            });
        };
        search.addActionListener(e -> run.run());
        query.addActionListener(e -> run.run());
        table.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) {
                    goTo.run();
                }
            }
        });
        JButton goButton = new JButton("Go To", Icons.get("public", 16));
        goButton.addActionListener(e -> goTo.run());
        JButton clear = new JButton("Clear Placemarks", Icons.get("remove", 16));
        clear.addActionListener(e -> clearPlacemarks.run());

        JPanel top = PaneKit.column();
        top.add(PaneKit.row(new JLabel("Search World Cities")));
        top.add(PaneKit.row(new JLabel("For"), query, search));
        top.add(PaneKit.row(goButton, clear));
        top.add(PaneKit.row(status));
        JPanel body = new JPanel(new java.awt.BorderLayout());
        body.setOpaque(false);
        body.add(new JScrollPane(table), java.awt.BorderLayout.CENTER);
        // Nominatim's usage policy asks for this credit wherever its results are shown.
        body.add(PaneKit.hint("Search by Nominatim. Data © OpenStreetMap contributors, ODbL."), java.awt.BorderLayout.SOUTH);
        return PaneKit.pane(top, body);
    }

    // Queries Nominatim for up to 20 places.
    private static List<Result> lookup(String q) throws Exception {
        String url = "https://nominatim.openstreetmap.org/search?format=json&limit=20&q="
            + URLEncoder.encode(q, StandardCharsets.UTF_8);
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
            .header("User-Agent", Product.userAgent()).GET().build();
        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("HTTP " + resp.statusCode());
        }
        JsonArray arr = JsonParser.parseString(resp.body()).getAsJsonArray();
        List<Result> out = new ArrayList<>();
        int n = 0;
        for (JsonElement el : arr) {
            var o = el.getAsJsonObject();
            double lat = Double.parseDouble(o.get("lat").getAsString());
            double lon = Double.parseDouble(o.get("lon").getAsString());
            out.add(new Result(o.get("display_name").getAsString(), GeoPoint.of(lat, lon), "citysearch-" + (n++)));
        }
        return out;
    }

    // Local placemark for a result.
    private static MapItem placemark(Result r) {
        Instant now = Instant.now();
        String shortName = r.name().split(",")[0];
        XmlElement detail = new XmlElement("detail", Map.of(),
            List.of(XmlElement.of("contact", Map.of("callsign", shortName))), "");
        CotEvent e = new CotEvent(r.uid(), PLACEMARK_TYPE, "h-e", now, now, now.plusSeconds(86_400),
            r.point().latitude(), r.point().longitude(), CotEvent.UNKNOWN, CotEvent.UNKNOWN, CotEvent.UNKNOWN,
            detail, null, null, null);
        return MapItem.from(e, MapItem.Origin.MINE);
    }
}
