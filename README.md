# TAS II

A desktop TAK client for Windows, Linux and macOS. It works like TAKX, with two map workspaces side by side, and talks to ATAK, iTAK, WinTAK, TAKX, TAK Server, OpenTAKServer and FreeTAKServer.

<p align="center">
  <img src="screenshots/main.jpg" width="49%" alt="Main window with Overlays and an imported plan">
  <img src="screenshots/workspaces.jpg" width="49%" alt="Two workspaces, each with its own camera">
  <img src="screenshots/terrain.jpg" width="49%" alt="3D terrain at Mount Rainier">
  <img src="screenshots/maps.jpg" width="49%" alt="The Maps pane and its layer catalog">
</p>

## Install

Linux and macOS:

```
curl -fsSL https://github.com/TeamAssessmentSoftware/TAS-II/releases/latest/download/install.sh | sh
```

Windows, in PowerShell:

```
irm https://github.com/TeamAssessmentSoftware/TAS-II/releases/latest/download/install.ps1 | iex
```

On Linux the command picks the package for your distribution (deb, rpm, pacman, Alpine apk or Void xbps, or the tar.gz elsewhere) on x86_64 or ARM64, with glibc or musl. It checks the package against the release's SHA256SUMS and opens TAS II's ports in UFW, firewalld, iptables or nftables: UDP 6969 and 17012, TCP 4242 to 4251. Remove it with `curl -fsSL https://github.com/TeamAssessmentSoftware/TAS-II/releases/latest/download/install.sh | sudo sh -s remove`.

On read-only (atomic) Linux, such as Fedora Silverblue and Kinoite, Bazzite, Bluefin, SteamOS, openSUSE Aeon and NixOS, the command installs the AppImage for your user account in `~/.local/opt/tas-ii`, adds it to the app menu and opens the ports when a firewall is running. To ask for that install on any Linux, run `curl -fsSL https://github.com/TeamAssessmentSoftware/TAS-II/releases/latest/download/install.sh | sh -s atomic`. Remove it with `curl -fsSL https://github.com/TeamAssessmentSoftware/TAS-II/releases/latest/download/install.sh | sh -s remove`.

On macOS 13.3 or later it puts TAS II in Applications, or in your own Applications folder when the shared one is not writable. The build is for Intel Macs and runs on Apple silicon through Rosetta 2. Remove it with `curl -fsSL https://github.com/TeamAssessmentSoftware/TAS-II/releases/latest/download/install.sh | sh -s remove`.

On 64-bit Windows it installs for your user only, in `%LOCALAPPDATA%\Programs\TAS II`, with a Start menu shortcut and an entry in Settings, Apps, where Uninstall removes it. Computers without OpenGL 4.1, such as virtual machines, draw the map with the Mesa software renderer that comes with it. Windows on Arm gets the native ARM64 build, which has not been tested on Arm hardware yet. It has no software renderer, so it needs a graphics driver with OpenGL 4.1.

Settings are in `~/.config/tas2` on Linux, `%APPDATA%\Team Assessment Software\TAS II` on Windows and `~/Library/Application Support/TAS II` on macOS. Map tiles are cached in `~/.cache/tas2` on Linux, `%LOCALAPPDATA%\Team Assessment Software\TAS II\cache` on Windows and `~/Library/Caches/TAS II` on macOS.

Start TAS II with `--gps udp:4349` to read the position from one source for that run. `serial:/dev/ttyACM0@9600`, `gpsd:127.0.0.1:2947`, `tcp:HOST:PORT`, `system` and `off` work the same way.

## Plugins

A plugin is a jar with a class that implements `sa.api.Plugin`, named in `META-INF/services/sa.api.Plugin`. Build it against the `api` module (`./gradlew :api:jar` writes `api/build/libs/api-<version>.jar`). Through `sa.api.Host` it can add ribbon buttons and panes, read and place map points, send CoT and post System Messages. Install it from Plugins, Plugins, or copy it into the `plugins` folder next to the settings (see above) and restart. Plugins run with the same access as TAS II, so install only ones you trust.

TAS II downloads one plugin, UAS, from our server the first time it starts. Plugins, Plugins, Get Plugins lists what the server offers. It listens for MAVLink on UDP port 14550 and can also connect over TCP or a USB telemetry radio, then shows each drone on the map with its flight mode, battery, height, speed and GPS, and shares it with the TAK network as a friendly air track. Change its port or turn sharing off in Plugin Preferences, or turn the plugin off in the Plugins pane.

## Source

The map engine is not public, so the app cannot be built from this repository. With JDK 25 you can build and test the `api`, `core` and `net` modules:

```
./gradlew test
```

## Layout

```
api/          the plugin interface
core/         coordinates, geodesy, CoT and TAK Protocol, GNSS, DTED, and CSV, GPX, KML and shapefiles
net/          mesh, direct and TAK Server connections
app/          the Swing application, which needs the map engine: workspaces, ribbon, panes, map tools, comms and GPS
tools/        reference test data generators, the map catalog importer and interop helpers
buildSrc/     shared Gradle build settings
gradle/       the Gradle wrapper and dependency versions
.github/      CI and dependency workflows and the Dependabot settings
screenshots/  the pictures in this README
```

**Additional notice** 
```
Please note this platform is not affiliated or endorsed by gov / tak.gov, we built it as an independent, easier, cross platform TAK client that works alongside TAKX,
Not everything is 100% done or working with all tak products, another issue is many third party assets, icons etc are not public or have their own licenses,
Meaning we either cannot implement certain things or they need to be made from scratch, if you do use this platform please use it responsibly.
```

TAS II is under [GPL-3.0](LICENSE). See [LEGAL.md](LEGAL.md) for ownership, licenses, map credits and disclaimers.
