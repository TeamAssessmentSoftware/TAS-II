"""Writes UTM grid convergence test vectors computed with PROJ."""
import json
import pathlib
import random

import pyproj

OUT = pathlib.Path(__file__).resolve().parents[2] / "core/src/test/resources/vectors/convergence.json"


def main():
    rnd = random.Random(7)
    rows = []
    while len(rows) < 200:
        lat = rnd.uniform(-79.9, 83.9)
        lon = rnd.uniform(-180, 180)
        if 56 <= lat < 64 and 3 <= lon < 12 or lat >= 72 and 0 <= lon < 42:
            continue
        zone = int((lon + 180) // 6) + 1
        proj = pyproj.Proj(proj="utm", zone=zone, south=lat < 0, ellps="WGS84")
        gamma = proj.get_factors(lon, lat).meridian_convergence
        rows.append({"lat": lat, "lon": lon, "convergence": gamma})
    OUT.write_text(json.dumps({"points": rows}, indent=1) + "\n")


if __name__ == "__main__":
    main()
