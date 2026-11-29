#!/usr/bin/env python3
"""Writes a test picture and where its blocks land on the map for given corners, using OpenCV and GDAL's gdaltransform."""
import json
import pathlib
import subprocess
import sys

try:
    import cv2
    import numpy as np
except ImportError:
    sys.exit("needs OpenCV: python3 -m venv v && v/bin/pip install opencv-python-headless, then run with v/bin/python")

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / "app/src/test/resources/overlay"
W, H, BLOCK = 64, 48, 8


def transform(points, src, dst):
    text = "".join(f"{x!r} {y!r}\n" for x, y in points)
    out = subprocess.run(["gdaltransform", "-s_srs", src, "-t_srs", dst, "-output_xy"], input=text,
                         capture_output=True, text=True, check=True).stdout.split()
    return [(float(out[i]), float(out[i + 1])) for i in range(0, len(out), 2)]


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    picture = np.zeros((H, W, 3), np.uint8)
    for y in range(H):
        for x in range(W):
            bx, by = x // BLOCK, y // BLOCK
            picture[y, x] = (((bx + by) * 61) % 256, (by * 83 + 40) % 256, (bx * 47 + 20) % 256)
    cv2.imwrite(str(OUT / "blocks.png"), picture)

    # Corners from the top left going clockwise, as longitude and latitude, turned and skewed a little.
    corners = [(-77.0520, 38.9010), (-77.0350, 38.8990), (-77.0372, 38.8862), (-77.0545, 38.8885)]
    merc = transform(corners, "EPSG:4326", "EPSG:3857")
    ox, oy = merc[0]
    local = np.array([[x - ox, y - oy] for x, y in merc], np.float32)
    pic = np.array([[0, 0], [W, 0], [W, H], [0, H]], np.float32)
    to_map = cv2.getPerspectiveTransform(pic, local)
    centers = [(bx * BLOCK + BLOCK / 2, by * BLOCK + BLOCK / 2) for bx in range(W // BLOCK) for by in range(H // BLOCK)]
    mapped = cv2.perspectiveTransform(np.array([[c] for c in centers], np.float64), to_map)
    lonlat = transform([(float(p[0][0]) + ox, float(p[0][1]) + oy) for p in mapped], "EPSG:3857", "EPSG:4326")
    read = cv2.imread(str(OUT / "blocks.png"))
    samples = []
    for (u, v), (lon, lat) in zip(centers, lonlat):
        b, g, r = (int(c) for c in read[int(v), int(u)])
        samples.append({"u": u, "v": v, "lat": lat, "lon": lon, "rgb": [r, g, b]})
    (OUT / "overlay.json").write_text(json.dumps({
        "source": "OpenCV " + cv2.__version__ + " getPerspectiveTransform and perspectiveTransform, GDAL gdaltransform",
        "picture": "blocks.png", "corners": [[lat, lon] for lon, lat in corners], "samples": samples}, indent=1) + "\n")
    print(f"wrote {len(samples)} samples to {OUT}")


if __name__ == "__main__":
    main()
