#!/usr/bin/env python3
"""Writes DTED level 0 test cells with GDAL from known grids, and GDAL's own reading of sample points."""
import json
import pathlib
import subprocess
import tempfile

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / "core/src/test/resources/dted"


def grid_value(col, row):
    """A height that changes in both directions, so a flipped or shifted reading shows."""
    return (col * 7 + row * 13) % 2000 - 300


def write_cell(lat, lon, lon_step_s, name, tmp):
    lat_step_s = 30
    cols = int(3600 / lon_step_s) + 1
    rows = int(3600 / lat_step_s) + 1
    asc = tmp / f"{name}.asc"
    # Grid posts sit on whole intervals, so the raster's edges sit half an interval outside the cell.
    lines = [f"ncols {cols}", f"nrows {rows}", f"xllcorner {lon - lon_step_s / 7200}",
             f"yllcorner {lat - lat_step_s / 7200}", f"dx {lon_step_s / 3600}", f"dy {lat_step_s / 3600}",
             "NODATA_value -32767"]
    for row in range(rows - 1, -1, -1):
        lines.append(" ".join(str(grid_value(c, row)) for c in range(cols)))
    asc.write_text("\n".join(lines) + "\n")
    out = OUT / f"{name}.dt0"
    subprocess.run(["gdal_translate", "-q", "-of", "DTED", str(asc), str(out)], check=True)
    samples = []
    for col, row in [(0, 0), (1, 0), (0, 1), (cols - 1, rows - 1), (cols // 2, rows // 3), (17, 93)]:
        plat = lat + row * lat_step_s / 3600
        plon = lon + col * lon_step_s / 3600
        got = subprocess.run(["gdallocationinfo", "-valonly", "-wgs84", str(out), str(plon), str(plat)],
                             capture_output=True, text=True, check=True).stdout.strip()
        samples.append({"lat": plat, "lon": plon, "col": col, "row": row, "gdal": float(got),
                        "grid": grid_value(col, row)})
    return {"file": out.name, "lat": lat, "lon": lon, "columns": cols, "rows": rows,
            "lonStepSeconds": lon_step_s, "latStepSeconds": lat_step_s, "samples": samples}


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as t:
        tmp = pathlib.Path(t)
        cells = [write_cell(38, -78, 30, "n38w078", tmp), write_cell(60, 10, 60, "n60e010", tmp)]
    (OUT / "dted.json").write_text(json.dumps({"source": "GDAL gdal_translate -of DTED and gdallocationinfo",
                                               "cells": cells}, indent=1) + "\n")
    print(f"wrote {len(cells)} cells to {OUT}")


if __name__ == "__main__":
    main()
