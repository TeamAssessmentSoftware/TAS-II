#!/usr/bin/env bash
# Builds Cesium Native (once) and the sa_cesium shim into native/build/out.
# First run takes about an hour on four cores; later runs take a minute.
set -euo pipefail

CESIUM_VERSION="v0.66.0"
HERE="$(cd "$(dirname "$0")" && pwd)"
# build-portable.sh points this elsewhere so the container build never mixes with the host one
BUILD="${SA_NATIVE_BUILD:-$HERE/build}"
DEPS="${TAS2_DEPS:-$HOME/.cache/tas2-deps}"
SRC="$DEPS/src/cesium-native-$CESIUM_VERSION"
PREFIX="$DEPS/cesium-native-${CESIUM_VERSION#v}"
JOBS="${JOBS:-$(nproc 2>/dev/null || sysctl -n hw.ncpu)}"

if [ ! -f "$PREFIX/share/cesium-native/cmake/cesium-nativeConfig.cmake" ]; then
    if [ ! -d "$SRC" ]; then
        mkdir -p "$DEPS/src"
        git clone --depth 1 --branch "$CESIUM_VERSION" --recurse-submodules --shallow-submodules \
            https://github.com/CesiumGS/cesium-native.git "$SRC"
    fi
    cmake -S "$SRC" -B "$SRC/build" -G Ninja -DCMAKE_BUILD_TYPE=Release \
        -DCESIUM_TESTS_ENABLED=OFF -DCESIUM_ENABLE_CLANG_TIDY=OFF \
        -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DCMAKE_INSTALL_PREFIX="$PREFIX"
    cmake --build "$SRC/build" -j "$JOBS"
    cmake --install "$SRC/build"
fi

# the shim builds with the same vcpkg tree Cesium Native used
CACHE="$SRC/build/CMakeCache.txt"
TOOLCHAIN="$(sed -n 's/^CMAKE_TOOLCHAIN_FILE:FILEPATH=//p' "$CACHE")"
INSTALLED="$(sed -n 's/^VCPKG_INSTALLED_DIR:PATH=//p' "$CACHE")"
TRIPLET="$(sed -n 's/^VCPKG_TARGET_TRIPLET:STRING=//p' "$CACHE")"

cmake -S "$HERE" -B "$BUILD/shim" -G Ninja -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DVCPKG_INSTALLED_DIR="$INSTALLED" \
    -DVCPKG_TARGET_TRIPLET="$TRIPLET" -DVCPKG_MANIFEST_MODE=OFF \
    -DCMAKE_PREFIX_PATH="$PREFIX" -DCMAKE_INSTALL_PREFIX="$BUILD/out"
cmake --build "$BUILD/shim" -j "$JOBS"
cmake --install "$BUILD/shim"
echo "built $(ls "$BUILD"/out/*sa_cesium*)"
