#!/usr/bin/env python3
"""Writes core/src/test/resources/vectors/coords.json from independent libraries.

pyproj (PROJ) gives UTM, the mgrs package (NGA GEOTRANS) gives MGRS and UPS grid
references, GeographicLib gives geodesic range and bearing. Never edit the JSON by hand.

    python3 -m venv .venv && .venv/bin/pip install pyproj mgrs geographiclib
    .venv/bin/python tools/vectors/make_core_vectors.py
"""
import json
import pathlib
import random

import mgrs
import pyproj
from geographiclib.geodesic import Geodesic

OUT = pathlib.Path(__file__).resolve().parents[2] / "core/src/test/resources/vectors/coords.json"


def points():
    fixed = [
        (38.8895, -77.0353), (0.0, 0.0), (-33.8568, 151.2153), (60.0, 5.0), (61.5, 11.9),
        (78.2, 15.6), (78.2, 8.9), (78.2, 20.9), (83.9, 30.0), (-79.99, -100.0), (47.0, -122.999999),
        (47.0, -123.000001), (-0.000001, 33.0), (51.4778, -0.0015), (64.1355, -21.8954),
        (85.0, 120.0), (-85.0, -45.0), (89.9, 10.0), (-89.9, 170.0), (84.5, -30.0), (-80.5, 45.0),
    ]
    rnd = random.Random(20261127)
    for _ in range(300):
        fixed.append((rnd.uniform(-80, 84), rnd.uniform(-180, 180)))
    return fixed


def utm(lat, lon, zone):
    north = lat >= 0
    crs = pyproj.CRS.from_dict({"proj": "utm", "zone": zone, "ellps": "WGS84", "south": not north})
    t = pyproj.Transformer.from_crs("EPSG:4326", crs, always_xy=True)
    e, n = t.transform(lon, lat)
    return {"zone": zone, "north": north, "easting": e, "northing": n}


def main():
    m = mgrs.MGRS()
    geod = Geodesic.WGS84
    cases = []
    for lat, lon in points():
        ref = m.toMGRS(lat, lon, MGRSPrecision=5)
        case = {"lat": lat, "lon": lon, "mgrs": ref}
        if -80 <= lat < 84:
            case["utm"] = utm(lat, lon, int(ref[:2]))
        sw_lat, sw_lon = m.toLatLon(ref)
        case["mgrsSouthWest"] = {"lat": sw_lat, "lon": sw_lon}
        cases.append(case)

    rnd = random.Random(42)
    geodesics = []
    pairs = [((-37.95103341666667, 144.42486788888889), (-37.65282113888889, 143.92649552777778))]
    for _ in range(200):
        pairs.append(((rnd.uniform(-89, 89), rnd.uniform(-180, 180)), (rnd.uniform(-89, 89), rnd.uniform(-180, 180))))
    for (a, b) in pairs:
        g = geod.Inverse(a[0], a[1], b[0], b[1])
        d = geod.Direct(a[0], a[1], g["azi1"], g["s12"])
        geodesics.append({
            "from": a, "to": b, "distance": g["s12"],
            "azimuth1": g["azi1"] % 360, "azimuth2": g["azi2"] % 360,
            "direct": {"lat": d["lat2"], "lon": d["lon2"]},
        })

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps({
        "_source": "tools/vectors/make_core_vectors.py: pyproj %s, mgrs, geographiclib" % pyproj.__version__,
        "points": cases, "geodesics": geodesics,
    }, indent=1) + "\n")
    print("wrote", OUT, len(cases), "points", len(geodesics), "geodesics")


if __name__ == "__main__":
    main()
