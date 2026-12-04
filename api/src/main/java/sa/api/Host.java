package sa.api;

import java.util.List;
import javax.swing.JComponent;

/** What TAS II offers a plugin, usable from the Swing event thread. */
public interface Host {

    /** Version of TAS II. */
    String version();

    /** Adds a button to a ribbon tab, creating the tab when it does not exist. */
    void addButton(String tab, String label, String tooltip, Runnable action);

    /** Opens a docked pane with the given content, on the right or the left. */
    void showPane(String id, String title, JComponent content, boolean right);

    /** Shows a line in System Messages. */
    void notify(String message);

    /** Our own position, or null without one. */
    MapPoint self();

    /** Every item on the map that has a position. */
    List<MapPoint> items();

    /** Adds or moves a point of ours on the map. */
    void putPoint(MapPoint point);

    /** Removes an item from the map. */
    void remove(String uid);

    /** Calls back on the Swing event thread whenever an item is added, changed or removed. */
    void onItemsChanged(Runnable listener);

    /** Sends a CoT event, written as XML, to the mesh and connected servers. */
    void sendCot(String xml);

    /** Our own uid, the one our position reports carry. */
    String selfUid();

    /** Adds or updates an item from a CoT event, written as XML, on our own map only; it is live and never saved. */
    void putCot(String xml);

    /** Centers the active workspace on an item. */
    void goTo(String uid);
}
