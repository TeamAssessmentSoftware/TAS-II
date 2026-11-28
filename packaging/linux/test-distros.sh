#!/usr/bin/env bash
# Installs each package from app/build/package in a clean container of the distros it targets, with that
# distro's own package manager, then starts TAS II on Xvfb there and saves a screenshot per distro to
# app/build/distro-test/<distro>.png. A run passes only if the picture shows the map; open the pictures anyway.
#   packaging/linux/test-distros.sh [distro ...]     (default: all below)
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
PKG="$ROOT/app/build/package"
OUT="$ROOT/app/build/distro-test"
mkdir -p "$OUT"

# distro name, image, package glob, install command (runs as root in the container)
declare -A IMAGE GLOB INSTALL
add() { IMAGE[$1]=$2; GLOB[$1]=$3; INSTALL[$1]=$4; }
APT='export DEBIAN_FRONTEND=noninteractive; apt-get update -qq && apt-get install -y -qq ./p/PKG xvfb x11-utils >/dev/null'
add ubuntu-22.04 docker.io/library/ubuntu:22.04 '*.deb' "$APT"
add ubuntu-24.04 docker.io/library/ubuntu:24.04 '*.deb' "$APT"
add debian-12 docker.io/library/debian:12 '*.deb' "$APT"
add debian-13 docker.io/library/debian:13 '*.deb' "$APT"
add fedora-43 registry.fedoraproject.org/fedora:43 '*.rpm' \
    'dnf -y -q install ./p/PKG xorg-x11-server-Xvfb >/dev/null'
add rocky-9 docker.io/library/rockylinux:9 '*.rpm' \
    'dnf -y -q install ./p/PKG xorg-x11-server-Xvfb >/dev/null'
add alma-8 docker.io/library/almalinux:8 '*.rpm' \
    'dnf -y -q install ./p/PKG xorg-x11-server-Xvfb >/dev/null'
add opensuse-leap-15.6 registry.opensuse.org/opensuse/leap:15.6 '*.rpm' \
    'zypper -q -n --no-gpg-checks install --allow-unsigned-rpm ./p/PKG xvfb-run >/dev/null'
add opensuse-tumbleweed registry.opensuse.org/opensuse/tumbleweed '*.rpm' \
    'zypper -q -n --no-gpg-checks install --allow-unsigned-rpm ./p/PKG xvfb-run >/dev/null'
add arch docker.io/library/archlinux:latest '*.pkg.tar.zst' \
    'pacman -Syu --noconfirm >/dev/null && pacman -U --noconfirm ./p/PKG >/dev/null && pacman -S --noconfirm xorg-server-xvfb >/dev/null'
add mint-22 docker.io/linuxmintd/mint22-amd64 '*.deb' "$APT"
add manjaro docker.io/manjarolinux/base:latest '*.pkg.tar.zst' \
    'pacman -Syu --noconfirm >/dev/null && pacman -U --noconfirm ./p/PKG >/dev/null && pacman -S --noconfirm xorg-server-xvfb >/dev/null'
add mageia-9 docker.io/library/mageia:9 '*.rpm' 'dnf -y -q install ./p/PKG x11-server-xvfb >/dev/null'
# distros with no deb, rpm or pacman go through install.sh and the tar.gz, as their users would
add void ghcr.io/void-linux/void-glibc:latest 'install.sh' \
    'xbps-install -Syu xbps >/dev/null; xbps-install -Syu >/dev/null; xbps-install -y xorg-server-xvfb >/dev/null && sh ./p/install.sh >/dev/null'
# the AppImage on a stock Ubuntu, unpacked instead of mounted because containers have no FUSE
add appimage docker.io/library/ubuntu:24.04 '*.AppImage' \
    'export DEBIAN_FRONTEND=noninteractive; apt-get update -qq && apt-get install -y -qq xvfb x11-utils libfontconfig1 libx11-6 libxext6 libxrender1 libxtst6 libxi6 libegl1 libegl-mesa0 libgl1-mesa-dri ca-certificates >/dev/null && cp ./p/PKG /tmp/tas.AppImage && chmod +x /tmp/tas.AppImage && ln -s /tmp/tas.AppImage /usr/bin/tas-ii && mkdir -p /usr/share/applications && touch /usr/share/applications/tas-ii.desktop && export APPIMAGE_EXTRACT_AND_RUN=1'

distros=("$@")
[ ${#distros[@]} -gt 0 ] || distros=(ubuntu-22.04 ubuntu-24.04 debian-12 debian-13 mint-22 fedora-43 rocky-9 alma-8 \
    mageia-9 opensuse-leap-15.6 opensuse-tumbleweed arch manjaro void appimage)

status=0
for d in "${distros[@]}"; do
    pkg=$(cd "$PKG" && ls ${GLOB[$d]} 2>/dev/null | head -1)
    [ -n "$pkg" ] || { echo "$d: no ${GLOB[$d]} in $PKG"; status=1; continue; }
    install=${INSTALL[$d]//PKG/$pkg}
    rm -f "$OUT/$d.png" "$OUT/$d.log"
    podman run --rm -v "$PKG:/p:ro,Z" -v "$OUT:/out:Z" "${IMAGE[$d]}" sh -c "
        set -e
        $install
        test -x /usr/bin/tas-ii && test -f /usr/share/applications/tas-ii.desktop
        (Xvfb :9 -screen 0 1600x900x24 -nolisten tcp >/dev/null 2>&1 &)
        sleep 2
        DISPLAY=:9 JAVA_TOOL_OPTIONS=-Dsa.data=/tmp/tasdata timeout 240 tas-ii --shot /out/$d.png \
            --size 1600x900 --globes 2 --open maps --at '38.9 -77.03 30000' --wait 15
    " > "$OUT/$d.log" 2>&1
    rc=$?
    # a drawn map has tens of thousands of colours; a white globe or "Globe unavailable" has about 1,500
    colours=$(magick "$OUT/$d.png" -format %k info: 2>/dev/null || echo 0)
    if [ $rc -eq 0 ] && [ "$colours" -ge 20000 ]; then
        echo "$d: installed and drew the map ($colours colours) $OUT/$d.png"
    elif [ $rc -eq 0 ]; then
        echo "$d: FAILED, started but the map did not draw ($colours colours), see $OUT/$d.png and $OUT/$d.log"
        status=1
    else
        echo "$d: FAILED (exit $rc), see $OUT/$d.log"
        status=1
    fi
done
exit $status
