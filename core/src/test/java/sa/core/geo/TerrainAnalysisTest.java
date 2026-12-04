package sa.core.geo;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TerrainAnalysisTest {

    // Flat ground 0.01 degrees on a side with a 100 m wall down the middle column.
    private static TerrainAnalysis.Grid wall() {
        int n = 21;
        float[] m = new float[n * n];
        for (int r = 0; r < n; r++) {
            m[r * n + 10] = 100;
        }
        return new TerrainAnalysis.Grid(0, 0, 0.01, 0.01, n, n, m);
    }

    @Test
    void groundBehindAWallIsHidden() {
        TerrainAnalysis.Grid g = wall();
        GeoPoint eye = GeoPoint.of(g.latitudeOf(10), g.longitudeOf(2));
        byte[] seen = TerrainAnalysis.viewshed(g, eye, 2, 5000);
        assertThat(seen[10 * 21 + 5]).isEqualTo(TerrainAnalysis.SEEN);
        assertThat(seen[10 * 21 + 10]).isEqualTo(TerrainAnalysis.SEEN);
        assertThat(seen[10 * 21 + 15]).isEqualTo(TerrainAnalysis.HIDDEN);
    }

    @Test
    void cellsPastTheRadiusAreOutside() {
        TerrainAnalysis.Grid g = wall();
        byte[] seen = TerrainAnalysis.viewshed(g, GeoPoint.of(g.latitudeOf(0), g.longitudeOf(0)), 2, 200);
        assertThat(seen[20 * 21 + 20]).isEqualTo(TerrainAnalysis.OUTSIDE);
    }

    @Test
    void aSlopeCrossesEachContourOnce() {
        int n = 11;
        float[] m = new float[n * n];
        for (int r = 0; r < n; r++) {
            for (int c = 0; c < n; c++) {
                m[r * n + c] = c * 10;
            }
        }
        TerrainAnalysis.Grid g = new TerrainAnalysis.Grid(0, 0, 1, 1, n, n, m);
        boolean[] lines = TerrainAnalysis.contours(g, 50);
        int perRow = 0;
        for (int c = 0; c < n; c++) {
            perRow += lines[3 * n + c] ? 1 : 0;
        }
        assertThat(perRow).isEqualTo(2);
        assertThat(TerrainAnalysis.range(g)).containsExactly(0, 100);
        int[] heat = TerrainAnalysis.heatMap(g, 1, 1, 1);
        assertThat(heat[0] & 0xFFFFFF).isEqualTo(0x0000FF);
        assertThat(heat[n - 1] & 0xFFFFFF).isEqualTo(0xFF0000);
    }
}
