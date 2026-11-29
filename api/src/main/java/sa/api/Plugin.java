package sa.api;

/** A TAS II plugin, found by the service loader in a jar in the plugins folder. */
public interface Plugin {

    /** Name shown in the plugin list. */
    String name();

    /** Version shown in the plugin list. */
    default String version() {
        return "1.0";
    }

    /** One sentence about what the plugin does. */
    default String description() {
        return "";
    }

    /** Called once on the Swing event thread after TAS II has started. */
    void start(Host host);

    /** Called on the Swing event thread when TAS II closes or the plugin is turned off. */
    default void stop() {
    }

    /** The plugin's settings page for Plugin Preferences, or null when it has none, built on the Swing event thread. */
    default javax.swing.JComponent preferences() {
        return null;
    }
}
