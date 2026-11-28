#!/usr/bin/env bash
# Builds the sa_cesium shim for Linux packages inside AlmaLinux 8 (glibc 2.28), so the .deb, .rpm,
# pacman and AppImage builds load on any distro from 2018 on. gcc-toolset links the newer C++ runtime
# parts into the shim, which leaves only the system libstdc++ of GCC 8 as a requirement.
# Output: native/build/portable/out/libsa_cesium.so. First run takes about an hour on four cores.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
DEPS="${TAS2_PORTABLE_DEPS:-$HOME/.cache/tas2-deps-el8}"
IMAGE="docker.io/library/almalinux:8"
mkdir -p "$DEPS" "$HERE/build/portable"

# rootless podman: root in the container is the calling user on the host, so outputs stay ours
podman run --rm \
    -v "$HERE:/src/native:Z" -v "$DEPS:/deps:Z" \
    -e TAS2_DEPS=/deps -e SA_NATIVE_BUILD=/src/native/build/portable -e HOME=/deps/home \
    "$IMAGE" bash -euo pipefail -c '
        dnf -y -q install dnf-plugins-core >/dev/null
        dnf config-manager --set-enabled powertools
        dnf -y -q install gcc-toolset-14-gcc-c++ git curl zip unzip tar make perl perl-IPC-Cmd perl-core \
            pkgconf-pkg-config python3.12 python3.12-pip kernel-headers patch >/dev/null
        python3.12 -m pip -q install cmake==4.1.2 ninja==1.13.0
        mkdir -p /deps/home
        source /opt/rh/gcc-toolset-14/enable
        export PATH=/usr/local/bin:$PATH
        bash /src/native/build.sh
    '
lib="$HERE/build/portable/out/libsa_cesium.so"
newest=$(objdump -T "$lib" | grep -oE "GLIBC_[0-9.]+" | sort -uV | tail -1)
echo "built $lib (needs $newest)"
