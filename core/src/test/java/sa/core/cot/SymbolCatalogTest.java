package sa.core.cot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SymbolCatalogTest {

    @Test
    void bundledCatalogHasUniqueWellFormedCodes() {
        List<SymbolCatalog.Node> all = SymbolCatalog.search(SymbolCatalog.load(), "", "");
        assertThat(all).hasSizeGreaterThan(40);
        Set<String> seen = new HashSet<>();
        for (SymbolCatalog.Node n : all) {
            assertThat(n.code()).matches("[AGSUPF](-[A-Z])*");
            assertThat(seen.add(n.code())).as(n.code()).isTrue();
        }
    }

    @Test
    void searchAndDimensionFilterNarrowTheList() {
        List<SymbolCatalog.Node> roots = SymbolCatalog.load();
        List<SymbolCatalog.Node> infantry = SymbolCatalog.search(roots, "infan", "");
        assertThat(infantry).extracting(SymbolCatalog.Node::code).containsExactly("G-U-C-I");
        assertThat(infantry.get(0).cotType(Affiliation.HOSTILE)).isEqualTo("a-h-G-U-C-I");
        assertThat(SymbolCatalog.search(roots, "", "A")).allMatch(n -> n.code().startsWith("A"));
    }
}
