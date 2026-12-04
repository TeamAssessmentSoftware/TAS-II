#!/usr/bin/env bash
# Writes GARS test vectors computed by GeographicLib's GARS class.
set -euo pipefail
OUT="$(cd "$(dirname "$0")/../.." && pwd)/core/src/test/resources/vectors/gars.json"
INC="${GEOGRAPHICLIB_INCLUDE:-/usr/include}"
LIB="${GEOGRAPHICLIB_LIB:-/usr/lib/x86_64-linux-gnu}"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
printf '%s\n' '#include <GeographicLib/GARS.hpp>' '#include <iostream>' '#include <string>' \
  'int main() { double lat, lon; std::cout.precision(17);' \
  '  while (std::cin >> lat >> lon) { std::string g; GeographicLib::GARS::Forward(lat, lon, 2, g);' \
  "    std::cout << lat << ' ' << lon << ' ' << g << '\\n'; } }" > "$WORK/gars.cpp"
g++ -std=c++17 -I"$INC" "$WORK/gars.cpp" -L"$LIB" -l:libGeographicLib.so.26 -o "$WORK/gars"
python3 - <<'PY' > "$WORK/cases"
import random
r = random.Random(20261201)
rows = [(0, 0), (-90, -180), (89.999, 179.999), (46.85, -121.76), (-33.86, 151.21), (38.8895, -77.0353),
        (0.25, -0.25), (-0.0001, 0.0001), (60, 5), (-75.5, 100.5), (89.75, -179.75), (12.5, 12.5)]
for _ in range(300):
    rows.append((r.uniform(-90, 89.999), r.uniform(-180, 179.999)))
for lat, lon in rows:
    print(repr(lat), repr(lon))
PY
LD_LIBRARY_PATH="$LIB" "$WORK/gars" < "$WORK/cases" | python3 -c '
import json, sys
out = []
for line in sys.stdin:
    lat, lon, g = line.split()
    out.append({"lat": float(lat), "lon": float(lon), "gars": g})
json.dump({"source": "GeographicLib GARS::Forward precision 2", "cases": out}, sys.stdout, indent=1)
' > "$OUT"
echo "wrote $OUT"
