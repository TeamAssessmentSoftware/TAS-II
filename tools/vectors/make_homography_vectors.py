#!/usr/bin/env python3
"""Writes projective transform test vectors with OpenCV's getPerspectiveTransform and perspectiveTransform."""
import json
import math
import pathlib
import sys

try:
    import cv2
    import numpy as np
except ImportError:
    sys.exit("needs OpenCV: python3 -m venv v && v/bin/pip install opencv-python-headless, then run with v/bin/python")

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / "core/src/test/resources/vectors/homography.json"


def f32(points):
    """Rounds points to float32, which OpenCV takes, so Java reads the exact same numbers."""
    return [[float(np.float32(x)), float(np.float32(y))] for x, y in points]


def rotated(cx, cy, w, h, degrees):
    a = math.radians(degrees)
    out = []
    for x, y in [(-w / 2, -h / 2), (w / 2, -h / 2), (w / 2, h / 2), (-w / 2, h / 2)]:
        out.append((cx + x * math.cos(a) - y * math.sin(a), cy + x * math.sin(a) + y * math.cos(a)))
    return out


def main():
    picture = [(0, 0), (640, 0), (640, 480), (0, 480)]
    cases = [
        ("rectangle moved and scaled", picture, [(100, 200), (420, 200), (420, 440), (100, 440)]),
        ("rectangle turned 30 degrees", picture, rotated(500, 400, 320, 240, 30)),
        ("skewed quad", picture, [(12.5, 30.25), (700.75, 80.5), (650, 520.5), (-20, 470)]),
        ("strong perspective", picture, [(200, 100), (440, 100), (640, 480), (0, 480)]),
        ("north up map corners in meters", [(0, 0), (4000, 0), (4000, 3000), (0, 3000)],
         [(0, 0), (8650.5, -310.25), (8900, -11300.75), (-120.5, -11010)]),
    ]
    out = []
    for name, src, dst in cases:
        s = f32(src)
        d = f32(dst)
        forward = cv2.getPerspectiveTransform(np.array(s, np.float32), np.array(d, np.float32))
        backward = cv2.getPerspectiveTransform(np.array(d, np.float32), np.array(s, np.float32))
        xs = [s[0][0] + (s[1][0] - s[0][0]) * t for t in (0.0, 0.1, 0.37, 0.5, 0.8, 1.0)]
        ys = [s[0][1] + (s[3][1] - s[0][1]) * t for t in (0.0, 0.25, 0.5, 0.66, 1.0)]
        pts = np.array([[[x, y]] for x in xs for y in ys], np.float64)
        mapped = cv2.perspectiveTransform(pts, forward)
        back = cv2.perspectiveTransform(mapped, backward)
        out.append({
            "name": name,
            "src": [v for p in s for v in p],
            "dst": [v for p in d for v in p],
            "matrix": [float(v) for v in (forward / forward[2, 2]).ravel()],
            "inverse": [float(v) for v in (backward / backward[2, 2]).ravel()],
            "points": [[float(p[0][0]), float(p[0][1]), float(q[0][0]), float(q[0][1]), float(r[0][0]), float(r[0][1])]
                       for p, q, r in zip(pts, mapped, back)],
        })
    OUT.write_text(json.dumps({"source": "OpenCV " + cv2.__version__ + " getPerspectiveTransform and"
                               " perspectiveTransform", "cases": out}, indent=1) + "\n")
    print(f"wrote {len(out)} cases to {OUT}")


if __name__ == "__main__":
    main()
