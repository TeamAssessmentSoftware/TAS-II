package sa.app.dialogs;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import sa.app.AppContext;
import sa.app.model.MapItem;
import sa.core.coord.CoordFormat;
import sa.core.cot.CotEvent;
import sa.core.cot.CotXml;
import sa.core.cot.XmlElement;

/** The Device Log and Configure windows for one map item. */
public final class ItemDialogs {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss'Z'", Locale.ROOT)
        .withZone(ZoneOffset.UTC);

    private ItemDialogs() {
    }

    /** Lists the messages TAS II has had for an item, newest first, with the CoT of the one picked. */
    public static void deviceLog(Component parent, AppContext app, MapItem item) {
        List<MapItem> versions = new ArrayList<>();
        app.store.get(item.uid()).ifPresent(versions::add);
        versions.addAll(app.store.history(item.uid()));
        DefaultTableModel model = new DefaultTableModel(new String[] {"Time", "Source", "Type", "How", "Position"}, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
        for (MapItem v : versions) {
            CotEvent e = v.lastEvent();
            model.addRow(new Object[] {e == null || e.time() == null ? "" : TIME.format(e.time()),
                v.origin().name().toLowerCase(Locale.ROOT), v.cotType(), e == null ? "" : e.how(),
                v.position() == null ? "" : CoordFormat.MGRS.format(v.position())});
        }
        JTable table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JTextArea raw = new JTextArea(8, 60);
        raw.setEditable(false);
        raw.setLineWrap(true);
        raw.setFont(new Font(Font.MONOSPACED, Font.PLAIN, Math.round(sa.app.ui.Theme.size(11f))));
        table.getSelectionModel().addListSelectionListener(ev -> {
            int r = table.getSelectedRow();
            CotEvent e = r < 0 ? null : versions.get(r).lastEvent();
            raw.setText(e == null ? "" : CotXml.write(e));
            raw.setCaretPosition(0);
        });
        if (!versions.isEmpty()) {
            table.setRowSelectionInterval(0, 0);
        }
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(table), new JScrollPane(raw));
        split.setResizeWeight(0.5);
        split.setPreferredSize(new Dimension(760, 460));
        JPanel page = new JPanel(new BorderLayout(0, 6));
        page.add(new JLabel(versions.size() + " messages kept for " + item.title() + ", newest first"),
            BorderLayout.NORTH);
        page.add(split, BorderLayout.CENTER);
        JOptionPane.showMessageDialog(parent, page, "Device Log: " + item.title(), JOptionPane.PLAIN_MESSAGE);
    }

    /** Renames an item and changes its remarks, and returns the changed item or null when canceled. */
    public static MapItem configure(Component parent, MapItem item, Instant now) {
        CotEvent e = item.lastEvent();
        if (e == null) {
            return null;
        }
        JTextField name = new JTextField(item.title(), 24);
        JTextArea remarks = new JTextArea(item.remarks(), 4, 24);
        remarks.setLineWrap(true);
        remarks.setWrapStyleWord(true);
        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(3, 0, 3, 8);
        c.anchor = GridBagConstraints.NORTHWEST;
        form.add(new JLabel("Name"), c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        form.add(name, c);
        c.gridx = 0;
        c.gridy = 1;
        c.fill = GridBagConstraints.NONE;
        form.add(new JLabel("Remarks"), c);
        c.gridx = 1;
        c.fill = GridBagConstraints.BOTH;
        form.add(new JScrollPane(remarks), c);
        if (JOptionPane.showConfirmDialog(parent, form, "Configure " + item.title(), JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
            return null;
        }
        String title = name.getText().isBlank() ? item.title() : name.getText().strip();
        return MapItem.from(withNameAndRemarks(e, title, remarks.getText().strip(), item.origin(), now), item.origin());
    }

    // The event with its contact callsign and remarks replaced, stamped now when it is ours.
    static CotEvent withNameAndRemarks(CotEvent e, String title, String text, MapItem.Origin origin, Instant now) {
        List<XmlElement> children = new ArrayList<>();
        boolean named = false;
        for (XmlElement child : e.detail().children()) {
            if (child.name().equals("contact")) {
                Map<String, String> attrs = new java.util.LinkedHashMap<>(child.attributes());
                attrs.put("callsign", title);
                children.add(new XmlElement("contact", attrs, child.children(), child.text()));
                named = true;
            } else if (!child.name().equals("remarks")) {
                children.add(child);
            }
        }
        if (!named) {
            children.add(0, XmlElement.of("contact", Map.of("callsign", title)));
        }
        if (!text.isEmpty()) {
            children.add(new XmlElement("remarks", Map.of(), List.of(), text));
        }
        XmlElement detail = new XmlElement(e.detail().name(), e.detail().attributes(), children, e.detail().text());
        boolean mine = origin == MapItem.Origin.MINE;
        return new CotEvent(e.uid(), e.type(), e.how(), mine ? now : e.time(), mine ? now : e.start(),
            e.stale(), e.lat(), e.lon(), e.hae(), e.ce(), e.le(), detail, e.access(), e.qos(), e.opex());
    }
}
