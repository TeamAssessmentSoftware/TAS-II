package sa.app.maps;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import sa.app.Settings;
import sa.engine.ImagerySource;

/** Guards the imported map catalogue: every entry must turn into a usable map source. */
class MapCatalogTest {

    @Test
    void everyEntryBuildsASource() throws Exception {
        Settings s = new Settings(Files.createTempDirectory("tas2-test").resolve("settings.properties"));
        Set<String> ids = new HashSet<>();
        for (MapCatalog.Entry e : MapCatalog.ENTRIES) {
            assertThat(ids.add(e.id())).as("duplicate id %s", e.id()).isTrue();
            if (e.kind() == MapCatalog.Kind.IMAGERY) {
                ImagerySource src = MapCatalog.imagery(e.id(), s);
                assertThat(src.name()).isEqualTo(e.name());
                if (src instanceof ImagerySource.UrlTemplate u) {
                    assertThat(u.url()).as(e.id()).startsWith("http").doesNotContain("{key}").doesNotContain("{zoom}");
                }
            } else {
                assertThat(MapCatalog.tileset(e.id(), s)).isNotNull();
            }
        }
        // TAKX's public maps plus the keyed ones the owner asked for; nothing else from the old TAS list
        assertThat(MapCatalog.ENTRIES).extracting(MapCatalog.Entry::name).contains("USGS NAIP Plus", "USGS Imagery",
            "USGS Topo", "OpenStreetMap", "Google Satellite", "Bing Aerial");
        assertThat(MapCatalog.ENTRIES).noneMatch(MapCatalog.Entry::regional);
        assertThat(MapCatalog.ENTRIES).extracting(MapCatalog.Entry::name).noneMatch(n -> n.contains("Esri"));
    }

    @Test
    void keyedEntriesNameTheirProvider() {
        Set<String> providers = new HashSet<>();
        MapCatalog.PROVIDERS.forEach(p -> providers.add(p.setting()));
        providers.add(Settings.GOOGLE_KEY);
        providers.add(Settings.ION_TOKEN);
        for (MapCatalog.Entry e : MapCatalog.ENTRIES) {
            if (e.keySetting() != null) {
                assertThat(providers).as(e.id()).contains(e.keySetting());
            }
        }
    }
}
