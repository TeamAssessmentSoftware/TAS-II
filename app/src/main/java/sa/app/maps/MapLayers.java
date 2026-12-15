package sa.app.maps;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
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
        final LayerId id;
        final boolean imagery;
        // Where an imagery layer's tiles come from, or null for 3D layers.
        final ImagerySource source;
        final Map<Integer, Float> opacity = new LinkedHashMap<>();
        private volatile double[] bounds;

        Layer(String key, String name, LayerId id, ImagerySource source) {
            this.key = key;
            this.name = name;
            this.id = id;
            this.imagery = source != null;
            this.source = source;
        }

        /** Where the layer's imagery tiles come from, or empty for a 3D layer. */
        public java.util.Optional<ImagerySource> source() {
            return java.util.Optional.ofNullable(source);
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

        /** The area the layer covers as west, south, east and north in degrees, when it is known. */
        public java.util.Optional<double[]> bounds() {
            double[] b = bounds;
            return b == null ? java.util.Optional.empty() : java.util.Optional.of(b.clone());
        }

        public void setBounds(double[] box) {
            bounds = box == null ? null : box.clone();
        }
    }

    private final GlobeEngine engine;
    private final Settings settings;
    private static final String SURFACE_KEY = "map.surface";
    private final List<Layer> layers = new ArrayList<>();
    private final List<GlobePane> globes = new ArrayList<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private List<String> paneOrder = List.of();
    private String surface = "ellipsoid";
    // Terrain server address, or null.
    private Supplier<String> terrainUrl;
    // Borders, which stay above every listed layer.
    private LayerId borders;

    private static final String ORDER = "maps.order";

    public MapLayers(GlobeEngine engine, Settings settings) {
        this.engine = engine;
        this.settings = settings;
        paneOrder = LayerOrder.merge(LayerOrder.decode(settings.get(ORDER, "")), MapCatalog.ENTRIES.stream()
            .filter(e -> e.kind() == MapCatalog.Kind.IMAGERY).map(MapCatalog.Entry::id).toList());
    }

    /** Top-first order of the imagery rows in the Maps pane. */
    public List<String> paneOrder() {
        return paneOrder;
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

    /** Adds a catalog entry and returns false when its key is missing. */
    public boolean addCatalog(String id) {
        if (engine == null || has(id)) {
            return false;
        }
        MapCatalog.Entry e = MapCatalog.entry(id);
        if (e.keySetting() != null && settings.key(e.keySetting()).isBlank()) {
            return false;
        }
        switch (e.kind()) {
            case IMAGERY -> {
                ImagerySource src = MapCatalog.imagery(id, settings);
                add(id, e.name(), engine.addImagery(src), src);
            }
            case MODELS -> add(id, e.name(), engine.addTileset(MapCatalog.tileset(id, settings)), null);
            case SURFACE -> setSurface(id);
        }
        return true;
    }

    /** Adds an imagery layer that is not in the catalog, and returns it, or null without a globe engine. */
    public Layer addCustom(ImagerySource src) {
        if (engine == null) {
            return null;
        }
        String key = "custom:" + src.name() + ":" + System.nanoTime();
        add(key, src.name(), engine.addImagery(src), src);
        return layers.stream().filter(l -> l.key.equals(key)).findFirst().orElse(null);
    }

    /** Draws borders above every other imagery layer, or removes them when the source is null. */
    public void setBorders(ImagerySource src) {
        if (engine == null) {
            return;
        }
        if (borders != null) {
            engine.removeImagery(borders);
        }
        borders = src == null ? null : engine.addImagery(src);
    }

    /** Loads the 3D terrain again, after the heights behind it changed. */
    public void reloadTerrain() {
        if ("terrain".equals(surface)) {
            setSurface("terrain");
        }
    }

    /** Adds a 3D layer that is not in the catalog, and returns it, or null without a globe engine. */
    public Layer addCustomTileset(TilesetSource src) {
        if (engine == null) {
            return null;
        }
        String key = "custom3d:" + src.name() + ":" + System.nanoTime();
        add(key, src.name(), engine.addTileset(src), null);
        return layers.stream().filter(l -> l.key.equals(key)).findFirst().orElse(null);
    }

    private void add(String key, String name, LayerId id, ImagerySource source) {
        Layer l = new Layer(key, name, id, source);
        layers.add(l);
        for (GlobePane g : globes) {
            l.opacity.put(g.view().id(), 1f);
        }
        if (l.imagery) {
            reorder(byPaneOrder());
        } else {
            fire();
        }
    }

    /** Sets the Maps pane's top-first row order and draws the imagery in that order. */
    public void setPaneOrder(List<String> topFirst) {
        paneOrder = List.copyOf(topFirst);
        settings.set(ORDER, LayerOrder.encode(paneOrder));
        if (engine != null && imageryStack().size() > 1) {
            reorder(byPaneOrder());
        } else {
            fire();
        }
    }

    // Imagery bottom first, with layers the pane does not list kept on top in the order they came.
    private List<Layer> byPaneOrder() {
        List<Layer> stack = new java.util.ArrayList<>(imageryStack());
        stack.sort(java.util.Comparator.comparingInt((Layer x) -> {
            int i = paneOrder.indexOf(x.key);
            return i < 0 ? -1 : i;
        }).reversed());
        return stack;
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

    /** Swaps an imagery layer with its neighbor in the stack. */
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

    /** Sets a layer's opacity on every globe. */
    public void setOpacityEverywhere(Layer l, float a) {
        for (GlobePane g : globes) {
            if (g.view() != null) {
                l.opacity.put(g.view().id(), a);
                g.view().setLayerOpacity(l.id, a);
            }
        }
        fire();
    }

    /** Puts a newly added imagery layer where an old one sits in the stack, then removes the old one. */
    public void replace(Layer old, Layer fresh) {
        int i = layers.indexOf(old);
        if (i < 0 || !layers.remove(fresh)) {
            return;
        }
        layers.add(i, fresh);
        remove(old);
        engine.orderImagery(layers.stream().filter(x -> x.imagery).map(x -> x.id).toList());
        fire();
    }

    public String surface() {
        return surface;
    }

    /** Sets where the terrain server address comes from, asked again each time terrain is applied. */
    public void setTerrainUrl(Supplier<String> url) {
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
            engine.setSurface(new TilesetSource.Url("World Terrain", terrainUrl.get(), java.util.Map.of()));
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

    public List<GlobePane> globes() {
        return List.copyOf(globes);
    }

    private void fire() {
        listeners.forEach(Runnable::run);
    }
}
