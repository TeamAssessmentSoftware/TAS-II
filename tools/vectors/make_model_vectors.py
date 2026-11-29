#!/usr/bin/env python3
"""Writes small georeferenced OBJ models and where PROJ puts each vertex on the earth, for checking Load Model Files."""
import json
import pathlib
import struct
import sys
import zlib

try:
    import pyproj
except ImportError:
    sys.exit("needs pyproj: python3 -m venv v && v/bin/pip install pyproj, then run with v/bin/python")

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / "app/src/test/resources/model"
BOX = [(0, 0, 0), (40, 0, 0), (40, 30, 0), (0, 30, 0), (0, 0, 20), (40, 0, 20), (40, 30, 20), (0, 30, 20)]
# Quads by vertex, texture corner and normal, with the top written with negative indexes.
FACES = ["f 1/1/1 4/4/1 3/3/1 2/2/1", "f 5/1/2 6/2/2 7/3/2 8/4/2", "f 1/1/3 2/2/3 6/3/3 5/4/3",
         "f 2/1/4 3/2/4 7/3/4 6/4/4", "f 3/1/5 4/2/5 8/3/5 7/4/5", "f -4/1/6 -1/2/6 -5/3/6 -8/4/6"]


def png(width, height):
    rows = b"".join(b"\0" + bytes(((x // 4 + y // 4) % 2) * 200 + 30 for x in range(width) for _ in range(3))
                    for y in range(height))

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b""))


def obj(name):
    lines = [f"mtllib {name}.mtl", "o box"]
    lines += [f"v {x} {y} {z}" for x, y, z in BOX]
    lines += ["vt 0 0", "vt 1 0", "vt 1 1", "vt 0 1"]
    lines += ["vn 0 0 -1", "vn 0 0 1", "vn 0 -1 0", "vn 1 0 0", "vn 0 1 0", "vn -1 0 0"]
    lines += ["usemtl walls"] + FACES + [""]
    return "\n".join(lines)


def mtl():
    return "newmtl walls\nKd 0.9 0.7 0.5\nd 1\nmap_Kd walls.png\n"


def main():
    pix = OUT / "pix4d"
    pix.mkdir(parents=True, exist_ok=True)
    offset = (323500.0, 4306800.0, 10.0)
    (pix / "box.obj").write_text(obj("box"))
    (pix / "box.mtl").write_text(mtl())
    (pix / "walls.png").write_bytes(png(16, 16))
    (pix / "box_offset.xyz").write_text("%.3f %.3f %.3f\n" % offset)
    (pix / "box.prj").write_text(pyproj.CRS("EPSG:32618").to_wkt("WKT1_ESRI"))
    utm = pyproj.Transformer.from_crs("EPSG:32618", "EPSG:4978", always_xy=True)
    pix_ecef = [list(utm.transform(x + offset[0], y + offset[1], z + offset[2])) for x, y, z in BOX]

    cc = OUT / "cc"
    tile = cc / "Data" / "Tile_000"
    tile.mkdir(parents=True, exist_ok=True)
    origin = (5.0, -3.0, 2.0)
    (tile / "Tile_000.obj").write_text(obj("Tile_000"))
    (tile / "Tile_000.mtl").write_text(mtl())
    (tile / "walls.png").write_bytes(png(16, 16))
    (cc / "metadata.xml").write_text('<?xml version="1.0" encoding="utf-8"?>\n<ModelMetadata version="1">\n'
                                     '\t<SRS>ENU:38.8895,-77.0353</SRS>\n\t<SRSOrigin>5,-3,2</SRSOrigin>\n'
                                     '</ModelMetadata>\n')
    enu = pyproj.Transformer.from_pipeline("+proj=pipeline +step +inv +proj=topocentric +ellps=WGS84 +lat_0=38.8895"
                                           " +lon_0=-77.0353 +h_0=0")
    cc_ecef = [list(enu.transform(x + origin[0], y + origin[1], z + origin[2])) for x, y, z in BOX]

    (OUT / "model.json").write_text(json.dumps({
        "source": f"pyproj {pyproj.__version__} (PROJ {pyproj.proj_version_str}): EPSG:32618 to EPSG:4978,"
                  " and inverse topocentric to geocentric",
        "models": [{"obj": "pix4d/box.obj", "ecef": pix_ecef}, {"obj": "cc/Data/Tile_000/Tile_000.obj", "ecef": cc_ecef}],
        "triangles": 12}, indent=1) + "\n")
    print(f"wrote 2 models to {OUT}")


if __name__ == "__main__":
    main()
