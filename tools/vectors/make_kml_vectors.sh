#!/bin/sh
# Writes core/src/test/resources/kml/expected.txt: what GDAL's KML reader makes of sample.kml, the
# independent reference KmlTest checks the KML reader against. One feature per line:
# folder|name|description|POINT, LINE or POLYGON|lon,lat lon,lat ... (a polygon's outer ring).
set -eu
cd "$(dirname "$0")/../../core/src/test/resources/kml"
ogrinfo -json -features -ro sample.kml | python3 -c '
import json, sys
kinds = {"Point": "POINT", "LineString": "LINE", "Polygon": "POLYGON"}
def parts(g):
    if g["type"] == "GeometryCollection":
        for c in g["geometries"]:
            yield from parts(c)
    else:
        yield g
for layer in json.load(sys.stdin)["layers"]:
    for f in layer["features"]:
        p = f["properties"]
        if not f.get("geometry"):
            continue
        for g in parts(f["geometry"]):
            c = g["coordinates"]
            pts = [c] if g["type"] == "Point" else c if g["type"] == "LineString" else c[0]
            print("|".join([layer["name"], p.get("Name") or "", p.get("Description") or "", kinds[g["type"]],
                            " ".join(f"{q[0]!r},{q[1]!r}" for q in pts)]))
' > expected.txt
echo "wrote expected.txt with $(wc -l < expected.txt) features from $(ogrinfo --version)"
