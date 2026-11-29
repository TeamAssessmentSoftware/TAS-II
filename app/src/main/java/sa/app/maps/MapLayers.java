package sa.app.maps;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import sa.app.Settings;
import sa.app.globe.GlobePane;
import sa.engine.GlobeEngine;
import sa.engine.ImagerySource;
import sa.engine.LayerId;
import sa.engine.TilesetSource;

/** Layers on the globes and which globe shows each. */
public final class MapLayers {

    /** A layer as the Maps pane lists it. */
    public static final class Layer {
        final String key;
        final String name;
        final String credit;
        final LayerId id;
        final boolean imagery;
        final Map<Integer, Float> opacity = new LinkedHashMap<>();

        Layer(String key, String name, String credit, LayerId id, boolean imagery) {
            this.key = key;
            this.name = name;
            this.credit = credit;
            this.id = id;
            this.imagery = imagery;
        }

        public String key() {
            return key;
        }

        public String name() {
            return name;
        }

        public boolean isImagery() {
            return imagery;
        }
    }

    private final GlobeEngine engine;
    private final Settings settings;
    private static final String SURFACE_KEY = "map.surface";
    // Short credit for the elevation data behind 3D terrain and the Elev readout.
    static final String ELEVATION_CREDIT = "Elevation: USGS, NOAA, Copernicus EU-DEM and others";
    private final List<Layer> layers = new ArrayList<>();
    private final List<GlobePane> globes = new ArrayList<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private String surface = "ellipsoid";
    // Terrain server address, or null.
    private String terrainUrl;

    public MapLayers(GlobeEngine engine, Settings settings) {
        this.engine = engine;
        this.settings = settings;
    }

    public boolean available() {
        return engine != null;
    }

    public void addListener(Runnable r) {
        listeners.add(r);
    }

    public List<Layer> layers() {
        return List.copyOf(layers);
    }

    /** Adds a globe showing every layer at full opacity. */
    public void attach(GlobePane globe) {
        globes.add(globe);
        for (Layer l : layers) {
            l.opacity.put(globe.view().id(), 1f);
            globe.view().setLayerOpacity(l.id, 1f);
        }
        fire();
    }

    public void detach(GlobePane globe) {
        globes.remove(globe);
        fire();
    }

    public java.util.Optional<Layer> layer(String key) {
        return layers.stream().filter(l -> l.key.equals(key)).findFirst();
    }

    public boolean has(String key) {
        return layers.stream().anyMatch(l -> l.key.equals(key));
    }

    /** Adds a catalogue entry and returns false when its key is missing. */
    public boolean addCatalog(String id) {
        if (engine == null || has(id)) {
            return false;
        }
        MapCatalog.Entry e = MapCatalog.entry(id);
        if (e.keySetting() != null && settings.key(e.keySetting()).isBlank()) {
            return false;
        }
        switch (e.kind()) {
            case IMAGERY -> add(id, e.name(), creditOf(e), engine.addImagery(MapCatalog.imagery(id, settings)), true);
            case MODELS -> add(id, e.name(), creditOf(e), engine.addTileset(MapCatalog.tileset(id, settings)), false);
            case SURFACE -> setSurface(id);
        }
        return true;
    }

    public void addCustom(ImagerySource src) {
        if (engine != null) {
            add("custom:" + src.name() + ":" + System.nanoTime(), src.name(), src.name(), engine.addImagery(src), true);
        }
    }

    public void addCustomTileset(TilesetSource src) {
        if (engine != null) {
            add("custom3d:" + src.name() + ":" + System.nanoTime(), src.name(), src.name(), engine.addTileset(src),
                false);
        }
    }

    // A catalogue entry's credit text, or its name when the catalogue has none.
    private static String creditOf(MapCatalog.Entry e) {
        String credit = e.spec().has("credit") ? e.spec().get("credit").getAsString().strip() : "";
        return credit.isEmpty() ? e.name() : credit;
    }

    /** Credits for the maps a globe shows, top layer first. */
    public String credits(GlobePane g) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        List<Layer> stack = new ArrayList<>(imageryStack());
        java.util.Collections.reverse(stack);
        for (Layer l : stack) {
            if (opacity(l, g) > 0) {
                out.add(l.credit);
            }
        }
        for (Layer l : layers) {
            if (!l.imagery && opacity(l, g) > 0) {
                out.add(l.credit);
            }
        }
        if (!"ellipsoid".equals(surface) && !"terrain".equals(surface)) {
            out.add(creditOf(MapCatalog.entry(surface)));
        }
        out.add(ELEVATION_CREDIT);
        return String.join(" · ", out);
    }

    private void add(String key, String name, String credit, LayerId id, boolean imagery) {
        Layer l = new Layer(key, name, credit, id, imagery);
        layers.add(l);
        for (GlobePane g : globes) {
            l.opacity.put(g.view().id(), 1f);
        }
        fire();
    }

    public void remove(Layer l) {
        layers.remove(l);
        if (l.imagery) {
            engine.removeImagery(l.id);
        } else {
            engine.removeTileset(l.id);
        }
        fire();
    }

    /** Moves an imagery layer up or down the draw order. */
    public void move(Layer l, int delta) {
        int i = layers.indexOf(l);
        int j = Math.max(0, Math.min(layers.size() - 1, i + delta));
        if (i < 0 || i == j) {
            return;
        }
        layers.remove(i);
        layers.add(j, l);
        engine.orderImagery(layers.stream().filter(x -> x.imagery).map(x -> x.id).toList());
        fire();
    }

    /** Imagery layers in draw order, bottom first. */
    public List<Layer> imageryStack() {
        return layers.stream().filter(x -> x.imagery).toList();
    }

    /** Swaps an imagery layer with its neighbour in the stack. */
    public void restack(Layer l, int delta) {
        List<Layer> stack = new java.util.ArrayList<>(imageryStack());
        int i = stack.indexOf(l);
        int j = i + Integer.signum(delta);
        if (i < 0 || j < 0 || j >= stack.size()) {
            return;
        }
        java.util.Collections.swap(stack, i, j);
        reorder(stack);
    }

    /** Moves the top imagery layer to the bottom. */
    public void cycle() {
        List<Layer> stack = new java.util.ArrayList<>(imageryStack());
        if (stack.size() > 1) {
            stack.add(0, stack.remove(stack.size() - 1));
            reorder(stack);
        }
    }

    // Reorders imagery layers and leaves 3D layers alone.
    private void reorder(List<Layer> stack) {
        java.util.Iterator<Layer> next = stack.iterator();
        for (int k = 0; k < layers.size(); k++) {
            if (layers.get(k).imagery) {
                layers.set(k, next.next());
            }
        }
        engine.orderImagery(stack.stream().map(x -> x.id).toList());
        fire();
    }

    public float opacity(Layer l, GlobePane g) {
        return l.opacity.getOrDefault(g.view().id(), 1f);
    }

    public void setOpacity(Layer l, GlobePane g, float a) {
        l.opacity.put(g.view().id(), a);
        g.view().setLayerOpacity(l.id, a);
        fire();
    }

    public String surface() {
        return surface;
    }

    /** Sets the terrain server address. */
    public void setTerrainUrl(String url) {
        terrainUrl = url;
    }

    /** Restores the last chosen surface, defaulting to 3D terrain. */
    public void restoreSurface() {
        String saved = settings.get(SURFACE_KEY, "terrain");
        boolean known = "ellipsoid".equals(saved) || MapCatalog.ENTRIES.stream().anyMatch(e -> e.id().equals(saved));
        setSurface(known ? saved : "terrain");
    }

    public void setSurface(String id) {
        if (engine == null) {
            return;
        }
        // Falls back to the ellipsoid without the terrain server but keeps the choice.
        String applied = "terrain".equals(id) && terrainUrl == null ? "ellipsoid" : id;
        if ("ellipsoid".equals(applied)) {
            engine.setSurface(new TilesetSource.Ellipsoid("Ellipsoid"));
        } else if ("terrain".equals(applied)) {
            engine.setSurface(new TilesetSource.Url("World Terrain", terrainUrl, java.util.Map.of()));
        } else {
            engine.setSurface(MapCatalog.tileset(applied, settings));
        }
        surface = applied;
        if (applied.equals(id)) {
            settings.set(SURFACE_KEY, id);
        }
        fire();
    }

    /** True when the globes show real terrain heights. */
    public boolean hasTerrain() {
        return !"ellipsoid".equals(surface);
    }

    private java.util.function.Consumer<String> creditSink = c -> {
    };

    public List<GlobePane> globes() {
        return List.copyOf(globes);
    }

    /** Sets where the credits for the maps on every globe go. */
    public void onCredits(java.util.function.Consumer<String> sink) {
        creditSink = sink;
        sink.accept(allCredits());
    }

    // Credits for every globe's maps, each named once.
    private String allCredits() {
        return globes.stream()
            .flatMap(g -> java.util.Arrays.stream(credits(g).split(" · ")))
            .filter(c -> !c.isBlank())
            .distinct()
            .collect(java.util.stream.Collectors.joining(" · "));
    }

    private void fire() {
        creditSink.accept(allCredits());
        listeners.forEach(Runnable::run);
    }
}
