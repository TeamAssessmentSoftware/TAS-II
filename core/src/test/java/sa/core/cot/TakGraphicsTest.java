package sa.core.cot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import org.junit.jupiter.api.Test;
import sa.core.coord.Mgrs;
import sa.core.cot.TakGraphics.Glyph;
import sa.core.cot.TakGraphics.Shape;
import sa.core.cot.TakGraphics.ShapeKind;
import sa.core.geo.GeoPoint;
import sa.core.geo.Geodesy;

/**
 * Reads real ATAK 5.6 packets (test resources atak56/) and checks the shapes and styles against what ATAK's
 * own details pane showed for the same items: radius, width, length, range, bearing and MGRS positions.
 */
class TakGraphicsTest {

    private static CotEvent packet(String name) throws IOException {
        try (InputStream in = TakGraphicsTest.class.getResourceAsStream("/atak56/" + name)) {
            byte[] b = in.readAllBytes();
            return TakProtocol.decodeMesh(b, b.length);
        }
    }

    private static Shape shape(String name) throws IOException {
        return TakGraphics.shape(packet(name)).orElseThrow();
    }

    private static double metres(GeoPoint a, GeoPoint b) {
        return Geodesy.inverse(a, b).distanceMetres();
    }

    @Test
    void circleHasAtakRadiusAndCentre() throws IOException {
        Shape s = shape("circle.bin");
        assertThat(s.kind()).isEqualTo(ShapeKind.CIRCLE);
        // ATAK: Radius 493 m, Center Location 18S UJ 26428 06158, white at 50% fill
        assertThat(s.rings()).hasSize(1);
        assertThat(s.rings().get(0).alongMetres()).isCloseTo(493, within(0.5));
        assertThat(Mgrs.format(s.centre())).isEqualTo("18S UJ 26428 06158");
        assertThat(s.strokeArgb()).isEqualTo(0xFFFFFFFF);
        assertThat(s.fillArgb()).isNotNull();
        assertThat(s.labelsOn()).isTrue();
    }

    @Test
    void rectangleHasAtakSides() throws IOException {
        Shape s = shape("rectangle.bin");
        assertThat(s.kind()).isEqualTo(ShapeKind.RECTANGLE);
        List<GeoPoint> c = s.lines().get(0);
        assertThat(c).hasSize(4);
        // ATAK: Width 672 m, Length 348 m; it was recoloured red before sending
        double a = metres(c.get(0), c.get(1));
        double b = metres(c.get(1), c.get(2));
        assertThat(Math.max(a, b)).isCloseTo(672, within(1.0));
        assertThat(Math.min(a, b)).isCloseTo(348, within(1.0));
        assertThat(s.strokeArgb()).isEqualTo(0xFFFF0000);
        assertThat(Mgrs.format(s.centre())).isEqualTo("18S UJ 27593 06170");
    }

    @Test
    void closedShapeIsPolygonAndOpenOneIsLine() throws IOException {
        Shape polygon = shape("polygon.bin");
        assertThat(polygon.kind()).isEqualTo(ShapeKind.POLYGON);
        assertThat(polygon.closed()).isTrue();
        assertThat(polygon.fillArgb()).isNotNull();
        assertThat(Mgrs.format(polygon.centre())).isEqualTo("18S UJ 23004 06016");

        Shape line = shape("polyline.bin");
        assertThat(line.kind()).isEqualTo(ShapeKind.POLYLINE);
        assertThat(line.closed()).isFalse();
        assertThat(line.lines().get(0)).hasSize(4);
        assertThat(line.fillArgb()).isNull();
        assertThat(Mgrs.format(line.centre())).isEqualTo("18S UJ 22737 06129");
    }

    @Test
    void ellipseKeepsItsLongSideEastWest() throws IOException {
        Shape s = shape("ellipse.bin");
        assertThat(s.kind()).isEqualTo(ShapeKind.ELLIPSE);
        TakGraphics.Ring r = s.rings().get(0);
        // drawn with a 150 m east-west edge and 80 m depth; ATAK showed it wide and short
        GeoPoint east = Geodesy.direct(s.centre(), r.bearingDegrees() + 90, r.acrossMetres());
        GeoPoint north = Geodesy.direct(s.centre(), r.bearingDegrees(), r.alongMetres());
        assertThat(Math.abs(east.latitude() - s.centre().latitude())).isLessThan(1e-5);
        assertThat(metres(s.centre(), east)).isCloseTo(75.7, within(0.5));
        assertThat(metres(s.centre(), north)).isCloseTo(40.2, within(0.5));
    }

    @Test
    void rangeAndBearingLineEndsWhereAtakSaid() throws IOException {
        Shape s = shape("range-bearing-line.bin");
        assertThat(s.kind()).isEqualTo(ShapeKind.RANGE_BEARING_LINE);
        List<GeoPoint> l = s.lines().get(0);
        // ATAK: 18S UJ 23344 06436 to 18S UJ 23456 06378, R 127 m, B 116°T
        assertThat(Mgrs.format(l.get(0))).isEqualTo("18S UJ 23344 06436");
        assertThat(Mgrs.format(l.get(1))).isEqualTo("18S UJ 23456 06378");
        Geodesy.Inverse inv = Geodesy.inverse(l.get(0), l.get(1));
        assertThat(inv.distanceMetres()).isCloseTo(127, within(0.6));
        assertThat(inv.initialBearing()).isCloseTo(116, within(0.6));
    }

    @Test
    void rangeAndBearingCircle() throws IOException {
        Shape s = shape("range-bearing-circle.bin");
        assertThat(s.kind()).isEqualTo(ShapeKind.RANGE_BEARING_CIRCLE);
        // ATAK: Radius 37 m, 18S UJ 23304 06365
        assertThat(s.rings().get(0).alongMetres()).isCloseTo(37, within(0.5));
        assertThat(Mgrs.format(s.centre())).isEqualTo("18S UJ 23304 06365");
    }

    @Test
    void freehandStrokesComeFromNestedEvents() throws IOException {
        Shape s = shape("freehand.bin");
        assertThat(s.kind()).isEqualTo(ShapeKind.FREEHAND);
        assertThat(s.lines()).hasSize(1);
        assertThat(s.lines().get(0)).hasSizeGreaterThanOrEqualTo(2);
        // ATAK drew this stroke red although the outer event's strokeColor says white
        assertThat(s.strokeArgb()).isEqualTo(0xFFFF0000);
    }

    @Test
    void battlePositionIsARectangle() throws IOException {
        assertThat(shape("battle-position.bin").kind()).isEqualTo(ShapeKind.RECTANGLE);
    }

    @Test
    void pointsAreNotShapes() throws IOException {
        assertThat(TakGraphics.shape(packet("marker-hostile.bin"))).isEmpty();
        assertThat(TakGraphics.shape(packet("sa-atak.bin"))).isEmpty();
    }

    private static final CotBuilders.Identity ME = new CotBuilders.Identity("TAS2-test", "TESTER", "Cyan",
        "Team Member", "pc", "Linux", "TAS II", "0.1.0");

    // what we write must read back the same through both wire formats ATAK uses
    private static Shape roundTrip(Shape s) {
        CotEvent sent = CotBuilders.shape("u-1", s, "Shape", ME, java.time.Instant.parse("2026-11-28T07:00:00Z"));
        Shape viaXml = TakGraphics.shape(CotXml.parse(CotXml.write(sent))).orElseThrow();
        byte[] mesh = TakProtocol.encodeMesh(sent, 1);
        Shape viaProto = TakGraphics.shape(TakProtocol.decodeMesh(mesh, mesh.length)).orElseThrow();
        // heights are NaN when a vertex has none, and NaN must count as equal here
        assertThat(viaProto).usingRecursiveComparison()
            .withEqualsForType((x, y) -> Double.compare(x, y) == 0, Double.class).isEqualTo(viaXml);
        return viaXml;
    }

    @Test
    void everyShapeWeWriteReadsBackTheSame() throws IOException {
        for (String name : List.of("circle.bin", "rectangle.bin", "polygon.bin", "polyline.bin", "ellipse.bin",
            "freehand.bin", "range-bearing-line.bin", "range-bearing-circle.bin")) {
            Shape atak = shape(name);
            Shape ours = roundTrip(atak);
            assertThat(ours.kind()).as(name).isEqualTo(atak.kind());
            assertThat(ours.strokeArgb()).as(name).isEqualTo(atak.strokeArgb());
            assertThat(ours.fillArgb()).as(name).isEqualTo(atak.closed() ? atak.fillArgb() : null);
            assertThat(metres(ours.centre(), atak.centre())).as(name).isLessThan(0.01);
            for (int r = 0; r < atak.rings().size(); r++) {
                assertThat(ours.rings().get(r).alongMetres()).isCloseTo(atak.rings().get(r).alongMetres(), within(1e-6));
                assertThat(ours.rings().get(r).acrossMetres()).isCloseTo(atak.rings().get(r).acrossMetres(), within(1e-6));
                assertThat(ours.rings().get(r).bearingDegrees())
                    .isCloseTo(atak.rings().get(r).bearingDegrees(), within(1e-6));
            }
            for (int l = 0; l < atak.lines().size(); l++) {
                List<GeoPoint> a = atak.lines().get(l);
                List<GeoPoint> b = ours.lines().get(l);
                assertThat(b).as(name).hasSameSizeAs(a);
                for (int i = 0; i < a.size(); i++) {
                    assertThat(metres(a.get(i), b.get(i))).as(name + " vertex " + i).isLessThan(0.05);
                }
            }
        }
    }

    @Test
    void ellipseWiderThanLongIsWrittenWithSwappedAxes() {
        Shape wide = new Shape(ShapeKind.ELLIPSE, GeoPoint.of(38.88, -77.03), List.of(),
            List.of(new TakGraphics.Ring(40, 75, 180)), 0xFFFF0000, 3f, TakGraphics.StrokeStyle.SOLID, 0x96FF0000, false);
        CotEvent e = CotBuilders.shape("u-2", wide, "Ellipse", ME, java.time.Instant.now());
        XmlElement ellipse = e.detailChild("shape").orElseThrow().child("ellipse").orElseThrow();
        // the same form ATAK wrote for its own wide ellipse in ellipse.bin
        assertThat(ellipse.attr("swapAxis")).isEqualTo("true");
        assertThat(Double.parseDouble(ellipse.attr("major"))).isEqualTo(150.0);
        assertThat(Double.parseDouble(ellipse.attr("minor"))).isEqualTo(80.0);
        assertThat(roundTrip(wide).rings().get(0).bearingDegrees()).isCloseTo(180, within(1e-9));
    }

    @Test
    void atakAlertIsAnAlertGlyph() throws IOException {
        CotEvent alert = packet("alert-911.bin");
        assertThat(alert.type()).isEqualTo("b-a-o-tbl");
        assertThat(TakGraphics.pointStyle(alert).glyph()).isEqualTo(Glyph.ALERT);
        assertThat(alert.detailChild("emergency").orElseThrow().attr("type")).isEqualTo("911 Alert");
        assertThat(packet("alert-cancel.bin").uid()).isEqualTo(alert.uid());
    }

    @Test
    void pointStylesFollowAtak() throws IOException {
        assertThat(TakGraphics.pointStyle(packet("marker-hostile.bin")).glyph()).isEqualTo(Glyph.FRAME);
        assertThat(TakGraphics.pointStyle(packet("control-point.bin")).glyph()).isEqualTo(Glyph.CONTROL_POINT);
        assertThat(TakGraphics.pointStyle(packet("initial-point.bin")).glyph()).isEqualTo(Glyph.INITIAL_POINT);
        assertThat(TakGraphics.pointStyle(packet("waypoint.bin")).glyph()).isEqualTo(Glyph.WAYPOINT);
        assertThat(TakGraphics.pointStyle(packet("sensor.bin")).glyph()).isEqualTo(Glyph.SENSOR);
        assertThat(TakGraphics.pointStyle(packet("observation-post.bin")).glyph()).isEqualTo(Glyph.OBSERVATION_POST);

        TakGraphics.PointStyle red = TakGraphics.pointStyle(packet("spot-red.bin"));
        assertThat(red.glyph()).isEqualTo(Glyph.SPOT);
        assertThat(red.color()).isEqualTo(0xFFFF0000);

        assertThat(TakGraphics.pointStyle(packet("spot-label.bin")).glyph()).isEqualTo(Glyph.LABEL);

        TakGraphics.PointStyle ref = TakGraphics.pointStyle(packet("reference-point.bin"));
        assertThat(ref.glyph()).isEqualTo(Glyph.REFERENCE);
        assertThat(ref.color()).isEqualTo(0xFF0000FF);
        assertThat(ref.textColor()).isEqualTo(0xFFFFFFFF);

        TakGraphics.PointStyle airport = TakGraphics.pointStyle(packet("iconset-airport.bin"));
        assertThat(airport.glyph()).isEqualTo(Glyph.ICON);
        assertThat(airport.iconPath()).endsWith("/Google/airports.png");
    }
}
