#!/usr/bin/env python3
"""Writes the expected GPX, CSV and NMEA import results, read by GDAL and pynmea2."""
import json
import pathlib
import subprocess

import pynmea2

DIR = pathlib.Path(__file__).resolve().parents[2] / "core/src/test/resources/import"


def ogr(path, *options):
    out = subprocess.run(["ogrinfo", "-json", "-features", "-ro", *options, str(path)],
                         check=True, capture_output=True, text=True).stdout
    return {layer["name"]: layer.get("features", []) for layer in json.loads(out)["layers"]}


def num(v):
    return None if v in (None, "") else float(v)


def gpx():
    layers = ogr(DIR / "sample.gpx")
    out = []
    for f in layers["waypoints"]:
        p = f["properties"]
        lon, lat = f["geometry"]["coordinates"][:2]
        out.append({"kind": "POINT", "name": p.get("name"), "description": p.get("desc"),
                    "points": [[lat, lon, num(p.get("ele"))]]})
    routes = {f["properties"].get("route_fid", f.get("id")): f["properties"] for f in layers["routes"]}
    grouped = {}
    for f in layers["route_points"]:
        p = f["properties"]
        lon, lat = f["geometry"]["coordinates"][:2]
        grouped.setdefault(p["route_fid"], []).append([lat, lon, num(p.get("ele"))])
    for i, (fid, pts) in enumerate(sorted(grouped.items())):
        r = list(routes.values())[i]
        out.append({"kind": "LINE", "name": r.get("name"), "description": r.get("desc"), "points": pts})
    tracks = [f["properties"] for f in layers["tracks"]]
    segments = {}
    for f in layers["track_points"]:
        p = f["properties"]
        lon, lat = f["geometry"]["coordinates"][:2]
        segments.setdefault((p["track_fid"], p["track_seg_id"]), []).append([lat, lon, num(p.get("ele"))])
    for (fid, seg), pts in sorted(segments.items()):
        t = tracks[fid]
        out.append({"kind": "LINE", "name": t.get("name"), "description": t.get("desc"), "points": pts})
    return out


def csv():
    layers = ogr(DIR / "sample.csv", "-oo", "X_POSSIBLE_NAMES=Longitude", "-oo", "Y_POSSIBLE_NAMES=Latitude",
                 "-oo", "KEEP_GEOM_COLUMNS=NO")
    out = []
    for f in next(iter(layers.values())):
        p = f["properties"]
        lon, lat = f["geometry"]["coordinates"][:2]
        out.append({"kind": "POINT", "name": p.get("Name"), "description": p.get("Remarks") or None,
                    "points": [[lat, lon, num(p.get("Altitude"))]]})
    return out


def nmea():
    points, last_hae = [], None
    for line in (DIR / "sample.nmea").read_text().splitlines():
        try:
            m = pynmea2.parse(line, check=True)
        except (pynmea2.ParseError, pynmea2.ChecksumError):
            continue
        if m.sentence_type == "GGA" and int(m.gps_qual or 0) > 0 and m.lat:
            last_hae = float(m.altitude) + float(m.geo_sep)
            p = [m.latitude, m.longitude, last_hae]
        elif m.sentence_type == "RMC" and m.status == "A" and m.lat:
            p = [m.latitude, m.longitude, last_hae]
        else:
            continue
        if not points or points[-1][:2] != p[:2]:
            points.append(p)
    return [{"kind": "LINE", "name": "sample", "description": None, "points": points}]


def shp(name):
    out = subprocess.run(["ogr2ogr", "-f", "GeoJSON", "-t_srs", "EPSG:4326", "/vsistdout/", str(DIR / f"{name}.shp")],
                         check=True, capture_output=True, text=True).stdout
    features = []
    for f in json.loads(out)["features"]:
        g, n = f["geometry"], f["properties"].get("NAME")
        if g["type"] == "Point":
            parts = [("POINT", [g["coordinates"]])]
        elif g["type"] == "LineString":
            parts = [("LINE", g["coordinates"])]
        elif g["type"] == "MultiLineString":
            parts = [("LINE", c) for c in g["coordinates"]]
        elif g["type"] == "Polygon":
            parts = [("POLYGON", g["coordinates"][0])]
        else:
            parts = [("POLYGON", poly[0]) for poly in g["coordinates"]]
        for kind, coords in parts:
            features.append({"kind": kind, "name": n, "points": [[c[1], c[0], None] for c in coords]})
    return features


def main():
    for layer in ("points", "lines", "areas", "utm"):
        (DIR / f"shp-{layer}.json").write_text(json.dumps(shp(layer), indent=1) + "\n")
        print(f"wrote shp-{layer}.json")
    for name, make in (("gpx", gpx), ("csv", csv), ("nmea", nmea)):
        (DIR / f"{name}.json").write_text(json.dumps(make(), indent=1) + "\n")
        print(f"wrote {name}.json")


if __name__ == "__main__":
    main()
