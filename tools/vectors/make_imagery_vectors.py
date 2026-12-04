#!/usr/bin/env python3
"""Writes GeoTIFF, MBTiles and GeoPackage test imagery with GDAL, and GDAL's colors at sample points."""
import json
import math
import pathlib
import subprocess
import tempfile

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / "app/src/test/resources/imagery"
SIZE = 256
BLOCK = 8


def color(x, y):
    bx, by = x // BLOCK, y // BLOCK
    return (bx * 37) % 256, (by * 53) % 256, ((bx + by) * 29) % 256


def write_ppm(path):
    data = bytearray()
    for y in range(SIZE):
        for x in range(SIZE):
            data.extend(color(x, y))
    path.write_bytes(f"P6 {SIZE} {SIZE} 255\n".encode() + bytes(data))


def mercator(lat, lon):
    r = 6378137.0
    return math.radians(lon) * r, math.log(math.tan(math.pi / 4 + math.radians(lat) / 2)) * r


def gdal_rgb(path, lat, lon):
    out = subprocess.run(["gdallocationinfo", "-valonly", "-wgs84", str(path), str(lon), str(lat)],
                         capture_output=True, text=True, check=True).stdout.split()
    return [int(float(v)) for v in out[:3]]


def samples(path, to_latlon):
    """Colors GDAL reads in the middle of some blocks, away from their edges."""
    out = []
    for bx, by in [(0, 0), (1, 1), (5, 20), (17, 9), (30, 30), (12, 26)]:
        px, py = bx * BLOCK + BLOCK / 2, by * BLOCK + BLOCK / 2
        lat, lon = to_latlon(px, py)
        out.append({"lat": lat, "lon": lon, "rgb": gdal_rgb(path, lat, lon), "drawn": list(color(int(px), int(py)))})
    return out


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    files = []
    with tempfile.TemporaryDirectory() as t:
        ppm = pathlib.Path(t) / "blocks.ppm"
        write_ppm(ppm)

        west, north, east, south = -77.10, 38.95, -77.00, 38.85
        geo = OUT / "geographic.tif"
        subprocess.run(["gdal_translate", "-q", "-a_srs", "EPSG:4326", "-a_ullr", str(west), str(north), str(east),
                        str(south), "-co", "COMPRESS=DEFLATE", str(ppm), str(geo)], check=True)
        files.append({"file": geo.name, "samples": samples(geo, lambda px, py: (
            north - (north - south) * py / SIZE, west + (east - west) * px / SIZE))})

        ovr = OUT / "overviews.tif"
        subprocess.run(["gdal_translate", "-q", "-a_srs", "EPSG:4326", "-a_ullr", str(west), str(north), str(east),
                        str(south), "-a_nodata", "0", "-co", "TILED=YES", "-co", "COMPRESS=DEFLATE", str(ppm),
                        str(ovr)], check=True)
        subprocess.run(["gdaladdo", "-q", "-r", "nearest", str(ovr), "2", "4"], check=True)
        info = json.loads(subprocess.run(["gdalinfo", "-json", str(ovr)], capture_output=True, text=True,
                                         check=True).stdout)
        band = info["bands"][0]
        files.append({"file": ovr.name, "nodata": band["noDataValue"],
                      "overviews": [o["size"] for o in band.get("overviews", [])],
                      "samples": samples(ovr, lambda px, py: (
                          north - (north - south) * py / SIZE, west + (east - west) * px / SIZE))})

        e0, n0, step = 320000.0, 4310000.0, 10.0
        utm = OUT / "utm18n.tif"
        subprocess.run(["gdal_translate", "-q", "-a_srs", "EPSG:32618", "-a_ullr", str(e0), str(n0),
                        str(e0 + SIZE * step), str(n0 - SIZE * step), "-co", "COMPRESS=DEFLATE", "-co", "TILED=YES",
                        "-co", "BLOCKXSIZE=64", "-co", "BLOCKYSIZE=64", str(ppm), str(utm)], check=True)

        def utm_latlon(px, py):
            out = subprocess.run(["gdaltransform", "-s_srs", "EPSG:32618", "-t_srs", "EPSG:4326", "-output_xy"],
                                 input=f"{e0 + px * step} {n0 - py * step}\n", capture_output=True, text=True,
                                 check=True).stdout.split()
            return float(out[1]), float(out[0])
        files.append({"file": utm.name, "samples": samples(utm, utm_latlon)})

        x0, y0 = mercator(north, west)
        x1, y1 = mercator(south, east)
        merc = OUT / "mercator.tif"
        subprocess.run(["gdal_translate", "-q", "-a_srs", "EPSG:3857", "-a_ullr", str(x0), str(y0), str(x1), str(y1),
                        "-co", "COMPRESS=DEFLATE", str(ppm), str(merc)], check=True)

        def merc_latlon(px, py):
            x = x0 + (x1 - x0) * px / SIZE
            y = y0 + (y1 - y0) * py / SIZE
            return math.degrees(2 * math.atan(math.exp(y / 6378137.0)) - math.pi / 2), math.degrees(x / 6378137.0)
        files.append({"file": merc.name, "samples": samples(merc, merc_latlon)})

        mbt = OUT / "tiles.mbtiles"
        mbt.unlink(missing_ok=True)
        subprocess.run(["gdal_translate", "-q", "-of", "MBTILES", str(merc), str(mbt)], check=True)
        files.append({"file": mbt.name, "samples": samples(mbt, merc_latlon)})

        gpkg = OUT / "tiles.gpkg"
        gpkg.unlink(missing_ok=True)
        subprocess.run(["gdal_translate", "-q", "-of", "GPKG", "-co", "TILING_SCHEME=GoogleMapsCompatible", str(merc),
                        str(gpkg)], check=True)
        files.append({"file": gpkg.name, "samples": samples(gpkg, merc_latlon)})

    (OUT / "imagery.json").write_text(json.dumps({"source": "GDAL gdal_translate and gdallocationinfo",
                                                  "files": files}, indent=1) + "\n")
    print(f"wrote {len(files)} files to {OUT}")


if __name__ == "__main__":
    main()
