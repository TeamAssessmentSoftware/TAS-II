#!/usr/bin/env bash
# Builds TAS II.app and its tar.gz into app/build/package on a Mac, from the jars and the native shim.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
VERSION="$(tr -d '[:space:]' < "$ROOT/VERSION")"
JARS="$ROOT/app/build/install/app/lib"
SHIM="$ROOT/native/build/out/libsa_cesium.dylib"
WORK="$ROOT/app/build/macos"
OUT="$ROOT/app/build/package"
JDK="${JAVA_HOME:?set JAVA_HOME to a JDK 25}"
ARCH="$(uname -m)"
[ -f "$SHIM" ] || { echo "no shim at $SHIM: run native/build.sh" >&2; exit 1; }
[ -d "$JARS" ] || { echo "no jars at $JARS: run ./gradlew :app:installDist" >&2; exit 1; }

rm -rf "$WORK"
mkdir -p "$WORK/input" "$WORK/tas-ii.iconset" "$OUT"
cp "$JARS"/*.jar "$SHIM" "$WORK/input/"
# Plugins that ship with TAS II, which the runtime must also serve.
mkdir -p "$WORK/input/plugins"
cp "$JARS"/plugins/*.jar "$WORK/input/plugins/" 2>/dev/null || true

# The app icon, made from the Linux PNG with macOS's own tools.
for s in 16 32 128 256 512; do
    sips -z "$s" "$s" "$ROOT/packaging/linux/tas-ii.png" --out "$WORK/tas-ii.iconset/icon_${s}x${s}.png" >/dev/null
    sips -z $((s * 2)) $((s * 2)) "$ROOT/packaging/linux/tas-ii.png" \
        --out "$WORK/tas-ii.iconset/icon_${s}x${s}@2x.png" >/dev/null
done
iconutil -c icns "$WORK/tas-ii.iconset" -o "$WORK/tas-ii.icns"

# The runtime holds only the modules the jars use, plus extra charsets for CoT from other systems.
shopt -s nullglob
plugins=("$WORK"/input/plugins/*.jar)
shopt -u nullglob
modules=$("$JDK/bin/jdeps" --ignore-missing-deps --print-module-deps --multi-release 25 "$WORK"/input/*.jar \
    ${plugins[@]+"${plugins[@]}"})
"$JDK/bin/jlink" --add-modules "$modules,jdk.charsets" --strip-debug --no-man-pages --no-header-files \
    --compress zip-6 --output "$WORK/runtime"

# jpackage refuses a bundle version starting with 0 on macOS, so 0.x.y is written as 1.x.y there.
APPVER="$VERSION"
case "$VERSION" in 0.*) APPVER="1.${VERSION#0.}" ;; esac
"$JDK/bin/jpackage" --type app-image --dest "$WORK/image" --name "TAS II" --app-version "$APPVER" \
    --vendor "Team Assessment Software" --mac-package-identifier com.teamassessmentsoftware.tasii \
    --runtime-image "$WORK/runtime" --input "$WORK/input" --main-jar "app-$VERSION.jar" \
    --main-class sa.app.Main --icon "$WORK/tas-ii.icns" \
    --java-options --enable-native-access=ALL-UNNAMED --java-options --sun-misc-unsafe-memory-access=allow \
    --java-options '-Dsa.native.dir=$APPDIR'

APP="$WORK/image/TAS II.app"
cp "$ROOT/LICENSE" "$ROOT/LEGAL.md" "$APP/Contents/Resources/"
# Finder shows the real version and refuses macOS releases older than the shim was built for.
PLIST="$APP/Contents/Info.plist"
plutil -replace CFBundleShortVersionString -string "$VERSION" "$PLIST"
plutil -replace CFBundleVersion -string "$VERSION" "$PLIST"
plutil -replace LSMinimumSystemVersion -string "${TAS2_MACOS_MIN:-13.3}" "$PLIST"
# Ad-hoc signature, so macOS treats the bundle as one sealed unit without a developer certificate.
codesign --force --deep --sign - "$APP"
tar -czf "$OUT/tas-ii-$VERSION-macos-$ARCH.tar.gz" -C "$WORK/image" "TAS II.app"
shasum -a 256 "$OUT/tas-ii-$VERSION-macos-$ARCH.tar.gz"
