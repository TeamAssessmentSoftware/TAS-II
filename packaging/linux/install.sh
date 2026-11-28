#!/bin/sh
# Installs TAS II on any Linux distribution from the packages next to this script:
#   sudo sh install.sh          install or upgrade
#   sudo sh install.sh remove   uninstall
# apt, dnf, zypper and pacman systems get the native package, so the package manager pulls in every
# library TAS II needs. Other systems (Void, Solus, Gentoo, Slackware...) get the tar.gz in /opt/tas-ii
# with a menu entry, a tas-ii command and firewall rules, plus the libraries where the package manager is
# known. Needs glibc 2.28 or newer and x86-64.
set -eu

HERE="$(cd "$(dirname "$0")" && pwd)"
ACTION="${1:-install}"

if [ "$(id -u)" -ne 0 ]; then
    if command -v sudo >/dev/null 2>&1; then exec sudo sh "$0" "$@"; fi
    echo "Run as root: sudo sh $0 $ACTION" >&2
    exit 1
fi

pick() { ls "$HERE"/$1 2>/dev/null | head -n 1; }

remove_tar() {
    [ -x /opt/tas-ii/lib/tas-ii-firewall ] && /opt/tas-ii/lib/tas-ii-firewall remove || true
    rm -rf /opt/tas-ii /usr/bin/tas-ii /usr/share/applications/tas-ii.desktop \
        /usr/share/icons/hicolor/256x256/apps/tas-ii.png
    echo "TAS II removed."
}

if [ "$ACTION" = remove ]; then
    if command -v dpkg >/dev/null 2>&1 && dpkg -s tas-ii >/dev/null 2>&1; then apt-get remove -y tas-ii
    elif command -v rpm >/dev/null 2>&1 && rpm -q tas-ii >/dev/null 2>&1; then
        if command -v zypper >/dev/null 2>&1; then zypper -n remove tas-ii; else dnf -y remove tas-ii; fi
    elif command -v pacman >/dev/null 2>&1 && pacman -Q tas-ii >/dev/null 2>&1; then pacman -R --noconfirm tas-ii
    else remove_tar
    fi
    exit 0
fi

if command -v apt-get >/dev/null 2>&1 && [ -n "$(pick 'tas-ii_*_amd64.deb')" ]; then
    apt-get update -qq || true
    apt-get install -y "$(pick 'tas-ii_*_amd64.deb')"
elif command -v dnf >/dev/null 2>&1 && [ -n "$(pick 'tas-ii-*.x86_64.rpm')" ]; then
    dnf -y install "$(pick 'tas-ii-*.x86_64.rpm')"
elif command -v zypper >/dev/null 2>&1 && [ -n "$(pick 'tas-ii-*.x86_64.rpm')" ]; then
    # the rpm is not signed yet, so zypper is told to accept it
    zypper -n --no-gpg-checks install --allow-unsigned-rpm "$(pick 'tas-ii-*.x86_64.rpm')"
elif command -v yum >/dev/null 2>&1 && [ -n "$(pick 'tas-ii-*.x86_64.rpm')" ]; then
    yum -y install "$(pick 'tas-ii-*.x86_64.rpm')"
elif command -v pacman >/dev/null 2>&1 && [ -n "$(pick 'tas-ii-*.pkg.tar.zst')" ]; then
    pacman -U --noconfirm "$(pick 'tas-ii-*.pkg.tar.zst')"
else
    TAR="$(pick 'tas-ii-*-linux-x86_64.tar.gz')"
    [ -n "$TAR" ] || { echo "No tas-ii-*-linux-x86_64.tar.gz next to $0" >&2; exit 1; }
    # the same libraries the packages list, under each smaller distribution's own names, plus tar and gzip
    # to unpack the app, which minimal installs lack
    if command -v xbps-install >/dev/null 2>&1; then
        xbps-install -Sy libX11 libXext libXrender libXtst libXi freetype fontconfig libglvnd mesa-dri \
            dejavu-fonts-ttf ca-certificates tar gzip
    elif command -v eopkg >/dev/null 2>&1; then
        eopkg install -y libx11 libxext libxrender libxtst libxi freetype2 fontconfig mesalib font-dejavu \
            ca-certs tar gzip || true
    elif command -v apk >/dev/null 2>&1; then
        echo "Alpine uses musl; TAS II needs glibc. Use the AppImage on a glibc system instead." >&2
        exit 1
    else
        echo "Unknown package manager: make sure libX11, libXext, libXrender, libXtst, libXi, freetype,"
        echo "fontconfig, a TrueType font, Mesa (EGL and its drivers), CA certificates, tar and gzip are installed."
    fi
    rm -rf /opt/tas-ii
    tar xzf "$TAR" -C /opt
    ln -sf /opt/tas-ii/bin/tas-ii /usr/bin/tas-ii
    mkdir -p /usr/share/applications /usr/share/icons/hicolor/256x256/apps
    sed 's#^Icon=.*#Icon=tas-ii#' "$HERE/tas-ii.desktop" > /usr/share/applications/tas-ii.desktop
    cp /opt/tas-ii/lib/tas-ii.png /usr/share/icons/hicolor/256x256/apps/tas-ii.png
    /opt/tas-ii/lib/tas-ii-firewall add || true
    command -v update-desktop-database >/dev/null 2>&1 && update-desktop-database -q || true
    command -v gtk-update-icon-cache >/dev/null 2>&1 && gtk-update-icon-cache -q /usr/share/icons/hicolor || true
fi
echo "TAS II installed. Start it from the menu or with: tas-ii"
