#!/usr/bin/env python3
"""Writes the Web Mercator tiles that test areas and paths touch, decided by shapely, pyproj and mercantile."""
import json
import math
import pathlib
import sys

try:
    import mercantile
    import pyproj
    import shapely
    from shapely.geometry import LineString, Polygon, box
except ImportError:
    sys.exit("needs shapely, pyproj and mercantile: python3 -m venv v && v/bin/pip install shapely pyproj mercantile")

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / "core/src/test/resources/vectors/tilecover.json"
WORLD = 2 * math.pi * 6378137.0
MAX_LAT = 85.0511287798066
TO_MERC = pyproj.Transformer.from_crs("EPSG:4326", "EPSG:3857", always_xy=True)
TO_GEO = pyproj.Transformer.from_crs("EPSG:3857", "EPSG:4326", always_xy=True)


def wrap(lon):
    return (lon + 180.0) % 360.0 - 180.0


def project(points):
    """Mercator meters for each point, carrying longitudes on across the date line from one point to the next."""
    out = []
    lon = points[0][1]
    for i, (lat, plon) in enumerate(points):
        if i > 0:
            lon += wrap(plon - points[i - 1][1])
        turns = round((lon - wrap(lon)) / 360.0)
        x, y = TO_MERC.transform(wrap(lon), max(-MAX_LAT, min(MAX_LAT, lat)))
        out.append((x + turns * WORLD, y))
    return out


def tile_box(col, row, z):
    n = 2 ** z
    b = mercantile.xy_bounds(mercantile.Tile(col % n, row, z))
    shift = (col // n) * WORLD
    return box(b.left + shift, b.bottom, b.right + shift, b.top)


def cover(kind, merc, width, z):
    n = 2 ** z
    size = WORLD / n
    if kind == "area":
        shape = Polygon(merc)
        reach = []
        far = 0.0
    else:
        segments = [LineString([merc[i], merc[i + 1]]) for i in range(len(merc) - 1)]
        reach = []
        for i in range(len(merc) - 1):
            _, lat = TO_GEO.transform(0.0, (merc[i][1] + merc[i + 1][1]) / 2)
            reach.append(width / 2 / math.cos(math.radians(lat)))
        far = max(reach)
    xs = [p[0] for p in merc]
    ys = [p[1] for p in merc]
    col0 = math.floor((min(xs) - far + WORLD / 2) / size) - 2
    col1 = math.floor((max(xs) + far + WORLD / 2) / size) + 2
    row0 = max(0, math.floor((WORLD / 2 - max(ys) - far) / size) - 2)
    row1 = min(n - 1, math.floor((WORLD / 2 - min(ys) + far) / size) + 2)
    tiles = set()
    for row in range(row0, row1 + 1):
        for col in range(col0, col1 + 1):
            b = tile_box(col, row, z)
            if kind == "area":
                hit = shape.intersects(b)
            else:
                hit = any(seg.distance(b) <= r for seg, r in zip(segments, reach))
            if hit:
                tiles.add((col % n, row))
    return sorted(tiles, key=lambda t: (t[1], t[0]))


def star(lat, lon, outer, inner, points):
    out = []
    for i in range(points * 2):
        r = outer if i % 2 == 0 else inner
        a = math.pi * i / points
        out.append((lat + r * math.cos(a), lon + r * math.sin(a) / math.cos(math.radians(lat))))
    return out


def circle(lat, lon, radius_deg, steps):
    return [(lat + radius_deg * math.cos(2 * math.pi * i / steps),
             lon + radius_deg * math.sin(2 * math.pi * i / steps) / math.cos(math.radians(lat))) for i in range(steps)]


CASES = [
    ("rectangle near Washington", "area", [(38.95, -77.12), (38.95, -76.95), (38.83, -76.95), (38.83, -77.12)], 0,
     range(9, 15)),
    ("star near Seattle", "area", star(47.6, -122.33, 0.08, 0.03, 5), 0, range(10, 15)),
    ("circle at the equator", "area", circle(0.5, 32.5, 0.045, 48), 0, range(10, 15)),
    ("area across the date line", "area", [(-16.6, 179.6), (-16.5, -179.7), (-17.2, -179.8), (-17.4, 179.7)], 0,
     range(7, 12)),
    ("small square", "area", [(40.0003, -100.0004), (40.0003, -99.9998), (39.9998, -99.9998), (39.9998, -100.0004)], 0,
     range(14, 19)),
    ("path near Denver", "path", [(39.7, -105.2), (39.8, -105.0), (39.75, -104.8), (39.9, -104.7)], 2000,
     range(10, 15)),
    ("path across the date line", "path", [(52.0, 179.8), (52.1, -179.9), (52.3, -179.6)], 3000, range(9, 13)),
]


def main():
    cases = []
    for name, kind, points, width, zooms in CASES:
        merc = project(points)
        cases.append({"name": name, "kind": kind, "points": [[lat, lon] for lat, lon in points], "width": width,
                      "tiles": {str(z): [list(t) for t in cover(kind, merc, width, z)] for z in zooms}})
    OUT.write_text(json.dumps({
        "source": f"shapely {shapely.__version__} intersects and distance, pyproj {pyproj.__version__}"
                  f" (PROJ {pyproj.proj_version_str}) EPSG:3857, mercantile {mercantile.__version__} xy_bounds",
        "cases": cases}, indent=1) + "\n")
    print(f"wrote {sum(len(t) for c in cases for t in c['tiles'].values())} tiles in {len(cases)} cases to {OUT}")


if __name__ == "__main__":
    main()
