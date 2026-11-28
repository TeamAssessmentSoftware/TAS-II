package sa.engine.cesium;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CesiumNativeTest {

    @Test
    void xyzRowsMapOntoCesiumNames() {
        assertThat(CesiumNative.toCesiumTemplate("https://t/{z}/{x}/{y}.png")).isEqualTo("https://t/{z}/{x}/{reverseY}.png");
        assertThat(CesiumNative.toCesiumTemplate("https://t/{z}/{x}/{-y}.png")).isEqualTo("https://t/{z}/{x}/{y}.png");
        assertThat(CesiumNative.toCesiumTemplate("https://t/export?bbox={bbox-epsg-3857}&bboxSR=3857"))
            .isEqualTo("https://t/export?bbox={minimumX},{minimumY},{maximumX},{maximumY}&bboxSR=3857");
    }

    @Test
    void headersBecomeLines() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Authorization", "Bearer abc");
        h.put("X-Key", "1");
        assertThat(CesiumNative.headerLines(h)).isEqualTo("Authorization: Bearer abc\nX-Key: 1");
        assertThat(CesiumNative.headerLines(Map.of())).isNull();
    }
}
