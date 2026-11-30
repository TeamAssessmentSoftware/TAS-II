#!/bin/sh
# Installs TAS II from the packages beside it or from the latest release, or removes it with the remove argument.
set -eu

REPO=TeamAssessmentSoftware/TAS-II
BASE="${TAS_II_BASE_URL:-https://github.com/$REPO/releases/latest/download}"

# Downloads a file with curl or wget.
get() {
    if command -v curl >/dev/null 2>&1; then curl -fsSL "$1" -o "$2"
    elif command -v wget >/dev/null 2>&1; then wget -qO "$2" "$1"
    else echo "Install curl or wget first." >&2; exit 1
    fi
}

# Downloads the one package this computer needs, checks it against SHA256SUMS and installs it.
fetch() {
    [ "$(uname -s)" = Linux ] || { echo "This installer is for Linux and macOS; on Windows use install.ps1." >&2; exit 1; }
    case "$(uname -m)" in
        x86_64) ;;
        aarch64|arm64) echo "The ARM64 Linux build of TAS II is not published yet." >&2; exit 1 ;;
        *) echo "TAS II needs a 64-bit computer; Java 25 has no 32-bit builds." >&2; exit 1 ;;
    esac
    if command -v apt-get >/dev/null 2>&1; then want='tas-ii_*_amd64.deb'
    elif command -v dnf >/dev/null 2>&1 || command -v zypper >/dev/null 2>&1 || command -v yum >/dev/null 2>&1; then
        want='tas-ii-*.x86_64.rpm'
    elif command -v pacman >/dev/null 2>&1; then want='tas-ii-*.pkg.tar.zst'
    else want='tas-ii-*-linux-x86_64.tar.gz'
    fi
    dir="$(mktemp -d)"
    get "$BASE/SHA256SUMS" "$dir/SHA256SUMS"
    name=""
    for f in $(awk '{print $2}' "$dir/SHA256SUMS"); do
        # shellcheck disable=SC2254 # want is a file name pattern.
        case "$f" in $want) name="$f"; break ;; esac
    done
    [ -n "$name" ] || { echo "The latest release has no package matching $want." >&2; exit 1; }
    echo "Downloading $name"
    get "$BASE/$name" "$dir/$name"
    get "$BASE/install.sh" "$dir/install.sh"
    extra=""
    case "$name" in *.tar.gz) extra=tas-ii.desktop; get "$BASE/tas-ii.desktop" "$dir/tas-ii.desktop" ;; esac
    (cd "$dir" && awk -v a="$name" -v b=install.sh -v c="$extra" '$2 == a || $2 == b || $2 == c' SHA256SUMS \
        | sha256sum -c --quiet -) || { echo "The download does not match SHA256SUMS; nothing was installed." >&2; exit 1; }
    sh "$dir/install.sh" install
    rm -rf "$dir"
}

# Installs the macOS app into Applications, through Rosetta 2 on Apple Silicon.
fetch_mac() {
    if [ "$(uname -m)" = arm64 ] && ! /usr/bin/pgrep -q oahd; then
        echo "TAS II runs through Rosetta 2 on this Mac. Install it with: softwareupdate --install-rosetta --agree-to-license" >&2
        exit 1
    fi
    dir="$(mktemp -d)"
    get "$BASE/SHA256SUMS" "$dir/SHA256SUMS"
    name="$(awk '$2 ~ /^tas-ii-.*-macos-x86_64[.]tar[.]gz$/ {print $2; exit}' "$dir/SHA256SUMS")"
    [ -n "$name" ] || { echo "The macOS build of TAS II is not published yet." >&2; exit 1; }
    echo "Downloading $name"
    get "$BASE/$name" "$dir/$name"
    (cd "$dir" && awk -v a="$name" '$2 == a' SHA256SUMS | shasum -a 256 -c >/dev/null) \
        || { echo "The download does not match SHA256SUMS; nothing was installed." >&2; exit 1; }
    apps=/Applications
    [ -w "$apps" ] || { apps="$HOME/Applications"; mkdir -p "$apps"; }
    rm -rf "$apps/TAS II.app"
    tar -xzf "$dir/$name" -C "$apps"
    xattr -dr com.apple.quarantine "$apps/TAS II.app" 2>/dev/null || true
    rm -rf "$dir"
    echo "TAS II installed in $apps. Start it from Launchpad or Finder."
}

main() {
ACTION="${1:-install}"
if [ "$(uname -s)" = Darwin ]; then
    if [ "$ACTION" = remove ]; then
        rm -rf "/Applications/TAS II.app" "$HOME/Applications/TAS II.app"
        echo "TAS II removed."
    else
        fetch_mac
    fi
    return
fi
HERE="$(cd "$(dirname "$0")" 2>/dev/null && pwd || pwd)"
if [ "$ACTION" = install ] && ! ls "$HERE"/tas-ii[-_]*.* >/dev/null 2>&1; then
    fetch
    return
fi

if [ "$(id -u)" -ne 0 ]; then
    if [ -f "$0" ] && command -v sudo >/dev/null 2>&1; then exec sudo sh "$0" "$@"; fi
    echo "Run as root: sudo sh install.sh $ACTION" >&2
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
    # The rpm is unsigned, so zypper must accept it.
    zypper -n --no-gpg-checks install --allow-unsigned-rpm "$(pick 'tas-ii-*.x86_64.rpm')"
elif command -v yum >/dev/null 2>&1 && [ -n "$(pick 'tas-ii-*.x86_64.rpm')" ]; then
    yum -y install "$(pick 'tas-ii-*.x86_64.rpm')"
elif command -v pacman >/dev/null 2>&1 && [ -n "$(pick 'tas-ii-*.pkg.tar.zst')" ]; then
    pacman -U --noconfirm "$(pick 'tas-ii-*.pkg.tar.zst')"
else
    TAR="$(pick 'tas-ii-*-linux-x86_64.tar.gz')"
    [ -n "$TAR" ] || { echo "No tas-ii-*-linux-x86_64.tar.gz next to $0" >&2; exit 1; }
    # Library names for distributions without a native package.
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
}

main "$@"
