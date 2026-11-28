#!/usr/bin/env bash
# Builds the Linux packages: .deb, .rpm, pacman .pkg.tar.zst, AppImage and .tar.gz, plus SHA256SUMS,
# into app/build/package. Run through ./gradlew :app:packageLinux, which builds the jars first.
# Every package holds the same app image: a Temurin runtime trimmed by jlink (built for old glibc),
# the jars, and the shim from native/build-portable.sh, so one build runs on any distro with glibc 2.28+.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
HERE="$ROOT/packaging/linux"
VERSION="$(tr -d '[:space:]' < "$ROOT/VERSION")"
JARS="$ROOT/app/build/install/app/lib"
SHIM="${SA_PORTABLE_SHIM:-$ROOT/native/build/portable/out/libsa_cesium.so}"
TOOLS="${TAS2_TOOLS:-$HOME/.cache/tas2-tools}"
WORK="$ROOT/app/build/linux"
OUT="$ROOT/app/build/package"

# Pinned tools, checked by SHA-256. To move to a newer one, change the URL and its hash together.
TEMURIN_URL="https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.5.1%2B2/OpenJDK25U-jdk_x64_linux_hotspot_25.0.5.1_2.tar.gz"
TEMURIN_SHA="760f91b22c3efc9bd1b64ff950598231be82928cc807e30691a0e7a2995a62c0"
NFPM_URL="https://github.com/goreleaser/nfpm/releases/download/v2.49.0/nfpm_2.49.0_Linux_x86_64.tar.gz"
NFPM_SHA="2afaa5ffb5e3493402e31e7c67a5a1fb42133e3f66fc315ca0051934125561c7"
# appimagetool and its runtime only publish rolling "continuous" builds; these hashes are the 2026-11 ones
APPIMAGETOOL_URL="https://github.com/AppImage/appimagetool/releases/download/continuous/appimagetool-x86_64.AppImage"
APPIMAGETOOL_SHA="e8c1169c4af66c3184d7ee110713d4be04befe671fa358e2c1591ee840553b03"
RUNTIME_URL="https://github.com/AppImage/type2-runtime/releases/download/continuous/runtime-x86_64"
RUNTIME_SHA="617aa77314d57c8b8e4fae9c3f0b35af7b30d5529cb69e98f64f92510ed98a46"

# Downloads a pinned tool once into the tools cache and refuses it if the hash differs
fetch() {
    local url="$1" sha="$2" file="$TOOLS/$(basename "${1//%2B/+}")"
    mkdir -p "$TOOLS"
    if [ ! -f "$file" ] || ! echo "$sha  $file" | sha256sum -c --quiet - 2>/dev/null; then
        curl -fsSL "$url" -o "$file.part"
        echo "$sha  $file.part" | sha256sum -c --quiet - || { echo "checksum mismatch: $url" >&2; exit 1; }
        mv "$file.part" "$file"
    fi
    echo "$file"
}

[ -f "$SHIM" ] || { echo "no portable shim at $SHIM: run native/build-portable.sh" >&2; exit 1; }
[ -d "$JARS" ] || { echo "no jars at $JARS: run ./gradlew :app:installDist" >&2; exit 1; }
glibc=$(objdump -T "$SHIM" | grep -oE 'GLIBC_[0-9.]+' | sort -uV | tail -1)
case "$glibc" in GLIBC_2.[0-9] | GLIBC_2.[12][0-9]) ;; *)
    echo "$SHIM needs $glibc; packages must load on glibc 2.28, so use native/build-portable.sh" >&2; exit 1;;
esac

jdk_tar=$(fetch "$TEMURIN_URL" "$TEMURIN_SHA")
nfpm_tar=$(fetch "$NFPM_URL" "$NFPM_SHA")
appimagetool=$(fetch "$APPIMAGETOOL_URL" "$APPIMAGETOOL_SHA")
runtime=$(fetch "$RUNTIME_URL" "$RUNTIME_SHA")
chmod +x "$appimagetool"

rm -rf "$WORK" "$OUT"
mkdir -p "$WORK/jdk" "$WORK/input" "$OUT"
tar xzf "$jdk_tar" -C "$WORK/jdk" --strip-components 1
tar xzf "$nfpm_tar" -C "$WORK" nfpm
JDK="$WORK/jdk"

# The runtime holds only the modules the jars use, plus extra charsets for CoT from other systems
cp "$JARS"/*.jar "$WORK/input/"
cp "$SHIM" "$WORK/input/"
modules=$("$JDK/bin/jdeps" --ignore-missing-deps --print-module-deps --multi-release 25 "$WORK"/input/*.jar)
"$JDK/bin/jlink" --add-modules "$modules,jdk.charsets" --strip-debug --no-man-pages --no-header-files \
    --compress zip-6 --output "$WORK/runtime"

"$JDK/bin/jpackage" --type app-image --dest "$WORK/image" --name tas-ii --app-version "$VERSION" \
    --vendor "Team Assessment Software" --runtime-image "$WORK/runtime" --input "$WORK/input" \
    --main-jar "app-$VERSION.jar" --main-class sa.app.Main --icon "$HERE/tas-ii.png" \
    --java-options --enable-native-access=ALL-UNNAMED \
    --java-options --sun-misc-unsafe-memory-access=allow \
    --java-options '-Dsa.native.dir=$APPDIR'
IMAGE="$WORK/image/tas-ii"
# the firewall helper and the UFW and firewalld definitions it installs travel inside the image, so the
# packages' scripts and the AppImage and tar.gz builds all find them in lib/
cp "$HERE/tas-ii-firewall" "$HERE/ufw-tas-ii" "$HERE/firewalld-tas-ii.xml" "$IMAGE/lib/"
chmod 755 "$IMAGE/lib/tas-ii-firewall"
# packages install files as root-owned and not group-writable, whatever the build user's umask was
cp "$HERE/tas-ii.desktop" "$HERE/tas-ii.png" "$WORK/"
chmod -R u=rwX,go=rX "$IMAGE" "$WORK/tas-ii.desktop" "$WORK/tas-ii.png"

# deb, rpm and pacman share one file layout, described in nfpm.yaml; nfpm does not expand variables in
# file paths, so the paths are filled in here
sed -e "s#\${VERSION}#$VERSION#g" -e "s#\${IMAGE}#$IMAGE#g" -e "s#\${HERE}#$HERE#g" \
    -e "s#src: tas-ii\.#src: $WORK/tas-ii.#g" \
    "$HERE/nfpm.yaml" > "$WORK/nfpm.yaml"
for packager in deb rpm archlinux; do
    "$WORK/nfpm" package --config "$WORK/nfpm.yaml" --packager "$packager" --target "$OUT/"
done

tar czf "$OUT/tas-ii-$VERSION-linux-x86_64.tar.gz" -C "$WORK/image" tas-ii

# AppImage: the same image under an AppDir; APPIMAGE_EXTRACT_AND_RUN lets appimagetool run without FUSE
appdir="$WORK/TAS_II.AppDir"
mkdir -p "$appdir"
cp -a "$IMAGE" "$appdir/tas-ii"
cp "$HERE/tas-ii.png" "$appdir/tas-ii.png"
sed 's#^Exec=.*#Exec=tas-ii#' "$HERE/tas-ii.desktop" > "$appdir/tas-ii.desktop"
printf '#!/bin/sh\nexec "$(dirname "$(readlink -f "$0")")/tas-ii/bin/tas-ii" "$@"\n' > "$appdir/AppRun"
chmod +x "$appdir/AppRun"
APPIMAGE_EXTRACT_AND_RUN=1 ARCH=x86_64 "$appimagetool" --no-appstream --runtime-file "$runtime" \
    "$appdir" "$OUT/TAS_II-$VERSION-x86_64.AppImage" >/dev/null

# one install command for every distribution, shipped beside the packages it picks from
cp "$HERE/install.sh" "$HERE/tas-ii.desktop" "$OUT/"
(cd "$OUT" && sha256sum -- * > SHA256SUMS)
ls -la "$OUT"
