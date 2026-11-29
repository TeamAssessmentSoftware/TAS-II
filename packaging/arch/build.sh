#!/usr/bin/env bash
# Builds the Arch package with makepkg from the Linux tarball and desktop file in app/build/package.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
HERE="$ROOT/packaging/arch"
VERSION="$(tr -d '[:space:]' < "$ROOT/VERSION")"
OUT="${1:-$ROOT/app/build/package}"
WORK="$ROOT/app/build/arch"

command -v makepkg >/dev/null || { echo "makepkg is needed; run this on Arch or in an Arch container" >&2; exit 1; }
rm -rf "$WORK"
mkdir -p "$WORK"
cp "$OUT/tas-ii-$VERSION-linux-x86_64.tar.gz" "$OUT/tas-ii.desktop" "$HERE/tas-ii.install" "$WORK/"
sed "s/@VERSION@/$VERSION/" "$HERE/PKGBUILD" > "$WORK/PKGBUILD"
cd "$WORK"
# Real checksums for the sources in place of SKIP.
sums=$(makepkg -g 2>/dev/null)
python3 - "$sums" <<'PY'
import re, sys
p = "PKGBUILD"
s = open(p).read()
s = re.sub(r"sha256sums=\([^)]*\)", sys.argv[1].strip(), s)
open(p, "w").write(s)
PY
PKGEXT=.pkg.tar.zst makepkg -f --nodeps --noconfirm
rm -f "$OUT"/tas-ii-*-x86_64.pkg.tar.zst
cp tas-ii-"$VERSION"-1-x86_64.pkg.tar.zst "$OUT/"
echo "built $OUT/tas-ii-$VERSION-1-x86_64.pkg.tar.zst"
