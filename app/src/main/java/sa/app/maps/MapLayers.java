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

/**
 * The layers on the globes and which globe shows each. Imagery is loaded once and shared; each
 * globe chooses its own visibility and opacity. EDT only.
 */
public final class MapLayers {

    /** A layer as the Maps pane lists it. */
    public static final class Layer {
        final String key;
        final String name;
        final LayerId id;
        final boolean imagery;
        final Map<Integer, Float> opacity = new LinkedHashMap<>();

        Layer(String key, String name, LayerId id, boolean imagery) {
            this.key = key;
            this.name = name;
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
    private final List<Layer> layers = new ArrayList<>();
    private final List<GlobePane> globes = new ArrayList<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private String surface = "ellipsoid";
    // where TerrainServer answers; null when it could not start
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

    /** New globes start showing every layer at full opacity. */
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

    /** Adds a catalogue entry, unless it needs a key that is not set. Returns false when skipped. */
    public boolean addCatalog(String id) {
        if (engine == null || has(id)) {
            return false;
        }
        MapCatalog.Entry e = MapCatalog.entry(id);
        if (e.keySetting() != null && settings.get(e.keySetting(), "").isBlank()) {
            return false;
        }
        switch (e.kind()) {
            case IMAGERY -> add(id, e.name(), engine.addImagery(MapCatalog.imagery(id, settings)), true);
            case MODELS -> add(id, e.name(), engine.addTileset(MapCatalog.tileset(id, settings)), false);
            case SURFACE -> setSurface(id);
        }
        return true;
    }

    public void addCustom(ImagerySource src) {
        if (engine != null) {
            add("custom:" + src.name() + ":" + System.nanoTime(), src.name(), engine.addImagery(src), true);
        }
    }

    public void addCustomTileset(TilesetSource src) {
        if (engine != null) {
            add("custom3d:" + src.name() + ":" + System.nanoTime(), src.name(), engine.addTileset(src), false);
        }
    }

    private void add(String key, String name, LayerId id, boolean imagery) {
        Layer l = new Layer(key, name, id, imagery);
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

    /** Moves an imagery layer up (toward the top of the draw order) or down. */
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

    /** The imagery layers in draw order, bottom first: each draws over the ones before it. */
    public List<Layer> imageryStack() {
        return layers.stream().filter(x -> x.imagery).toList();
    }

    /** Maps ▸ Layer Stack arrows: swaps an imagery layer with the next one up (+1) or down (-1) the stack. */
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

    /** Maps ▸ Layer Stack ▸ Cycle: the top imagery layer goes to the bottom, so the next one shows on top. */
    public void cycle() {
        List<Layer> stack = new java.util.ArrayList<>(imageryStack());
        if (stack.size() > 1) {
            stack.add(0, stack.remove(stack.size() - 1));
            reorder(stack);
        }
    }

    // puts the imagery layers in this order, leaving 3D layers where they are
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

    /** The open-data terrain's address, from TerrainServer once it is listening. */
    public void setTerrainUrl(String url) {
        terrainUrl = url;
    }

    /** The surface the globes start on: the last one chosen, else 3D terrain, so the ground is never flat. */
    public void restoreSurface() {
        String saved = settings.get(SURFACE_KEY, "terrain");
        boolean known = "ellipsoid".equals(saved) || MapCatalog.ENTRIES.stream().anyMatch(e -> e.id().equals(saved));
        setSurface(known ? saved : "terrain");
    }

    public void setSurface(String id) {
        if (engine == null) {
            return;
        }
        // without the terrain server the globe falls back to the ellipsoid, but the choice is kept for next time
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

    /** Whether the globes show the ground's real height, so the camera must stay above it. */
    public boolean hasTerrain() {
        return !"ellipsoid".equals(surface);
    }

    public List<GlobePane> globes() {
        return List.copyOf(globes);
    }

    private void fire() {
        listeners.forEach(Runnable::run);
    }
}
