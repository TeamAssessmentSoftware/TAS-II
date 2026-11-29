#!/usr/bin/env python3
"""Writes Web Mercator tile bounds and TMS rows from mercantile for checking Map Set Builder's tile addresses."""
import json
import pathlib
import sys

try:
    import mercantile
except ImportError:
    sys.exit("needs mercantile: python3 -m venv v && v/bin/pip install mercantile, then run with v/bin/python")

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / "app/src/test/resources/mapset/tiles.json"
TILES = [(0, 0, 0), (5, 9, 12), (12, 1171, 1566), (15, 32767, 0), (18, 74890, 100274), (20, 299560, 401097)]


def main():
    OUT.parent.mkdir(parents=True, exist_ok=True)
    rows = []
    for z, x, y in TILES:
        b = mercantile.xy_bounds(mercantile.Tile(x, y, z))
        # mercantile counts rows from the north; TMS rows count from the south.
        rows.append({"z": z, "x": x, "y": y, "tmsY": (2 ** z) - 1 - y,
                     "bbox": [b.left, b.bottom, b.right, b.top]})
    OUT.write_text(json.dumps({"source": f"mercantile {mercantile.__version__} xy_bounds", "tiles": rows}, indent=1)
                   + "\n")
    print(f"wrote {len(rows)} tiles to {OUT}")


if __name__ == "__main__":
    main()
