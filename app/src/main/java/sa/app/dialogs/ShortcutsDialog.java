package sa.app.dialogs;

import java.awt.Component;
import java.awt.Dimension;
import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.DefaultTableModel;

/** Lists the keyboard and touch controls. */
public final class ShortcutsDialog {

    private static final String[][] ROWS = {
        {"F6, Shift+F6", "Next or previous part of the window"},
        {"F10", "Ribbon"},
        {"Ctrl+1 to Ctrl+9", "Ribbon tab"},
        {"Tab, arrows", "Next control"},
        {"Enter, Space", "Press the control"},
        {"Esc", "Cancel, or go back to the map"},
        {"Arrows", "Move the map"},
        {"Ctrl+arrows", "Move the map a little"},
        {"Shift+arrows", "Turn and tilt the map"},
        {"+, -, Page Up, Page Down", "Zoom"},
        {"Home", "North up, straight down"},
        {"Space", "Click the middle of the map"},
        {"Shift+F10, Menu", "Right-click the middle of the map"},
        {"Enter", "Finish a drawing"},
        {"Backspace", "Remove the last point of a drawing"},
        {"Delete", "Delete the selected item"},
        {"Ctrl+F", "Go to a location"},
        {"Ctrl+E", "Detach or attach the panel or workspace"},
        {"Ctrl+M", "Enlarge or restore the panel or workspace"},
        {"F11", "Full screen"},
        {"Drag with one finger", "Move the map or scroll a list"},
        {"Pinch or twist", "Zoom or turn the map"},
        {"Drag with two fingers", "Tilt the map"},
        {"Press and hold", "Open the menu of an item"},
    };

    private ShortcutsDialog() {
    }

    public static void show(Component parent) {
        JTable table = new JTable(new DefaultTableModel(ROWS, new String[] {"Keys or touch", "Action"}) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        });
        table.setRowHeight(table.getRowHeight() + 4);
        JScrollPane scroll = new JScrollPane(table);
        scroll.setPreferredSize(new Dimension(560, 460));
        JOptionPane.showMessageDialog(parent, scroll, "Keyboard Shortcuts", JOptionPane.PLAIN_MESSAGE);
    }
}
