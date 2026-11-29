#!/usr/bin/env bash
# Writes rhumb line test vectors computed by GeographicLib's RhumbSolve.
set -euo pipefail
OUT="$(cd "$(dirname "$0")/../.." && pwd)/core/src/test/resources/vectors/rhumb.json"
command -v RhumbSolve >/dev/null || { echo "install geographiclib-tools for RhumbSolve" >&2; exit 1; }
cases="$(python3 - <<'PY'
import random
r = random.Random(20261128)
rows = [(38.8895, -77.0353, 45, 1000), (0, 0, 90, 50000), (0, 179.99, 90, 5000), (60, 5, 0, 100000),
        (-33.86, 151.21, 200, 250000), (46.85, -121.76, 270, 12.5), (70, -20, 359.9, 30000),
        (-75, 100, 135, 80000), (10, 20, 89.999, 400000), (51.48, 0, 180, 1), (45, 45, 90.0001, 9000)]
for _ in range(200):
    rows.append((r.uniform(-80, 80), r.uniform(-180, 180), r.uniform(0, 360), 10 ** r.uniform(0, 6)))
for row in rows:
    print(*row)
PY
)"
printf '%s\n' "$cases" | RhumbSolve -p 12 | paste -d' ' <(printf '%s\n' "$cases") - | python3 -c '
import json, sys
out = []
for line in sys.stdin:
    lat1, lon1, azi, s, lat2, lon2, area = map(float, line.split())
    out.append({"lat1": lat1, "lon1": lon1, "azi": azi, "s": s, "lat2": lat2, "lon2": lon2})
json.dump({"source": "GeographicLib RhumbSolve -p 12", "cases": out}, sys.stdout, indent=1)
' > "$OUT"
echo "wrote $OUT"
