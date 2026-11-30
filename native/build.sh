#!/usr/bin/env bash
# Builds Cesium Native once, then the shim.
set -euo pipefail

CESIUM_VERSION="v0.66.0"
# The vcpkg ports snapshot used for Cesium Native's dependencies, newer than the one it ships with.
VCPKG_COMMIT="93ad765c7b66ab9ce97469ec23a90b15c3a14ee5"
HERE="$(cd "$(dirname "$0")" && pwd)"
# The portable build overrides this folder.
BUILD="${SA_NATIVE_BUILD:-$HERE/build}"
DEPS="${TAS2_DEPS:-$HOME/.cache/tas2-deps}"
DEPS_ID="$CESIUM_VERSION-vcpkg-${VCPKG_COMMIT:0:10}"
SRC="$DEPS/src/cesium-native-$DEPS_ID"
JOBS="${JOBS:-$(nproc 2>/dev/null || sysctl -n hw.ncpu)}"

# On macOS the shim and every dependency are built for the oldest macOS the app supports.
OSX_MIN=""
TRIPLETS=""
TRIPLET=""
SUFFIX=""
if [ "$(uname -s)" = Darwin ]; then
    OSX_MIN="${TAS2_MACOS_MIN:-13.3}"
    SUFFIX="-macos$OSX_MIN"
    TRIPLETS="$DEPS/triplets$SUFFIX"
    mkdir -p "$TRIPLETS"
    # A triplet named for the target, since vcpkg keeps installed packages when only a triplet file changes.
    for arch in x64 arm64; do
        osx_arch="$arch"
        [ "$arch" = x64 ] && osx_arch=x86_64
        printf '%s\n' "set(VCPKG_TARGET_ARCHITECTURE $arch)" "set(VCPKG_CRT_LINKAGE dynamic)" \
            "set(VCPKG_LIBRARY_LINKAGE static)" "set(VCPKG_CMAKE_SYSTEM_NAME Darwin)" \
            "set(VCPKG_OSX_ARCHITECTURES $osx_arch)" "set(VCPKG_OSX_DEPLOYMENT_TARGET $OSX_MIN)" \
            > "$TRIPLETS/$arch-osx-${OSX_MIN//./-}.cmake"
    done
    arch="x64"
    [ "$(uname -m)" = arm64 ] && arch="arm64"
    TRIPLET="$arch-osx-${OSX_MIN//./-}"
fi
PREFIX="$DEPS/cesium-native-${DEPS_ID#v}$SUFFIX"
CNBUILD="$SRC/build$SUFFIX"

if [ ! -f "$PREFIX/share/cesium-native/cmake/cesium-nativeConfig.cmake" ]; then
    if [ ! -d "$SRC" ]; then
        mkdir -p "$DEPS/src"
        git clone --depth 1 --branch "$CESIUM_VERSION" --recurse-submodules --shallow-submodules \
            https://github.com/CesiumGS/cesium-native.git "$SRC"
        # Points Cesium Native's ezvcpkg at the newer ports snapshot.
        sed -i.orig -E "/ezvcpkg_fetch\(/,/\)/s/COMMIT [0-9a-f]{40}/COMMIT $VCPKG_COMMIT/" "$SRC/CMakeLists.txt"
        grep -q "COMMIT $VCPKG_COMMIT" "$SRC/CMakeLists.txt" || { echo "could not set the vcpkg commit" >&2; exit 1; }
    fi
    # Asks for the TurboJPEG library, which newer libjpeg-turbo ports only build as a feature.
    sed -i.bak 's/PACKAGES_PRIVATE libjpeg-turbo)/PACKAGES_PRIVATE "libjpeg-turbo[turbojpeg]")/' "$SRC/CMakeLists.txt"
    rm -f "$SRC/CMakeLists.txt.bak"
    grep -q 'libjpeg-turbo\[turbojpeg\]' "$SRC/CMakeLists.txt" || { echo "could not request turbojpeg" >&2; exit 1; }
    cmake -S "$SRC" -B "$CNBUILD" -G Ninja -DCMAKE_BUILD_TYPE=Release \
        -DCESIUM_TESTS_ENABLED=OFF -DCESIUM_ENABLE_CLANG_TIDY=OFF \
        -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DCMAKE_INSTALL_PREFIX="$PREFIX" \
        -DCMAKE_OSX_DEPLOYMENT_TARGET="$OSX_MIN" -DVCPKG_OVERLAY_TRIPLETS="$TRIPLETS" -DVCPKG_TRIPLET="$TRIPLET"
    cmake --build "$CNBUILD" -j "$JOBS"
    cmake --install "$CNBUILD"
fi

# Use the same vcpkg tree as Cesium Native.
CACHE="$CNBUILD/CMakeCache.txt"
TOOLCHAIN="$(sed -n 's/^CMAKE_TOOLCHAIN_FILE:FILEPATH=//p' "$CACHE" | tr -d '\r')"
INSTALLED="$(sed -n 's/^VCPKG_INSTALLED_DIR:PATH=//p' "$CACHE" | tr -d '\r')"
# The triplet Cesium Native installed its dependencies under, which on macOS is not the toolchain's default.
TRIPLET="$(sed -n 's/^VCPKG_TRIPLET:[A-Z]*=//p' "$CACHE" | tr -d '\r')"
[ -n "$TRIPLET" ] || TRIPLET="$(sed -n 's/^VCPKG_TARGET_TRIPLET:STRING=//p' "$CACHE" | tr -d '\r')"
if [ ! -d "$INSTALLED/$TRIPLET/lib" ]; then
    echo "Cesium Native's dependencies are not in $INSTALLED/$TRIPLET" >&2
    exit 1
fi

# A fresh configure drops package paths cached from an older dependency tree.
cmake --fresh -S "$HERE" -B "$BUILD/shim" -G Ninja -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DVCPKG_INSTALLED_DIR="$INSTALLED" \
    -DVCPKG_TARGET_TRIPLET="$TRIPLET" -DVCPKG_OVERLAY_TRIPLETS="$TRIPLETS" -DVCPKG_MANIFEST_MODE=OFF \
    -DCMAKE_PREFIX_PATH="$PREFIX" -DCMAKE_INSTALL_PREFIX="$BUILD/out" \
    -DCMAKE_OSX_DEPLOYMENT_TARGET="$OSX_MIN"
cmake --build "$BUILD/shim" -j "$JOBS"
cmake --install "$BUILD/shim"
echo "built $(ls "$BUILD"/out/*sa_cesium*)"
