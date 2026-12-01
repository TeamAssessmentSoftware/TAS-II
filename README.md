# TAS II

A desktop TAK client for Windows, Linux and macOS. It works like TAKX, with two map workspaces side by side, and talks to ATAK, iTAK, WinTAK, TAKX, TAK Server, OpenTAKServer and FreeTAKServer.

<p align="center">
  <img src="screenshots/main.jpg" width="49%" alt="Main window with Overlays and an imported plan">
  <img src="screenshots/workspaces.jpg" width="49%" alt="Two workspaces, each with its own camera">
  <img src="screenshots/terrain.jpg" width="49%" alt="3D terrain at Mount Rainier">
  <img src="screenshots/maps.jpg" width="49%" alt="The Maps pane and its layer catalog">
</p>

## Build and run

You need JDK 25, CMake 3.24 or newer, Ninja, a C++20 compiler and Git.

```
native/build.sh     # once: builds Cesium Native and the shim, about an hour
./gradlew run       # starts TAS II
./gradlew test      # runs the tests
```

`--shot out.png` saves a screenshot and exits, which helps when testing under Xvfb.
`--gps udp:4349` reads the position from one source for that run, as do `serial:/dev/ttyACM0@9600`, `gpsd:127.0.0.1:2947`, `tcp:HOST:PORT`, `system` and `off`.

## Install

Linux and macOS:

```
curl -fsSL https://github.com/TeamAssessmentSoftware/TAS-II/releases/latest/download/install.sh | sh
```

Windows, in PowerShell:

```
irm https://github.com/TeamAssessmentSoftware/TAS-II/releases/latest/download/install.ps1 | iex
```

On Linux the command picks the package for your distribution (deb, rpm or pacman, or the tar.gz elsewhere), checks it against the release's SHA256SUMS and opens TAS II's ports in UFW or firewalld: UDP 6969 and 17012, TCP 4242 to 4251. Remove it with `curl -fsSL https://github.com/TeamAssessmentSoftware/TAS-II/releases/latest/download/install.sh | sudo sh -s remove`.

On macOS 13.3 or later it puts TAS II in Applications, or in your own Applications folder when the shared one is not writable. The build is for Intel Macs and runs on Apple silicon through Rosetta 2. Remove it with `curl -fsSL https://github.com/TeamAssessmentSoftware/TAS-II/releases/latest/download/install.sh | sh -s remove`.

On 64-bit Windows it installs for your user only, in `%LOCALAPPDATA%\Programs\TAS II`, with a Start menu shortcut and an entry in Settings, Apps, where Uninstall removes it. Computers without OpenGL 4.1, such as virtual machines, draw the map with the Mesa software renderer that comes with it. Windows on Arm should run the x64 build through emulation, but that is not tested yet.

To build and install the Linux packages yourself:

```
./gradlew :app:packageLinux
sudo sh app/build/package/install.sh
```

Settings are in `~/.config/tas2` on Linux, `%APPDATA%\Team Assessment Software\TAS II` on Windows and `~/Library/Application Support/TAS II` on macOS. Map tiles are cached in `~/.cache/tas2` on Linux, `%LOCALAPPDATA%\Team Assessment Software\TAS II\cache` on Windows and `~/Library/Caches/TAS II` on macOS.

## Plugins

A plugin is a jar with a class that implements `sa.api.Plugin`, named in `META-INF/services/sa.api.Plugin`. Build it against the `api` module (`./gradlew :api:jar` writes `api/build/libs/api-<version>.jar`). Through `sa.api.Host` it can add ribbon buttons and panes, read and place map points, send CoT and post System Messages. Install it from Plugins, Plugins, or copy it into the `plugins` folder next to the settings (see above) and restart. Plugins run with the same access as TAS II, so install only ones you trust.

TAS II ships with one plugin, UAS. It listens for MAVLink on UDP port 14550 and can also connect over TCP or a USB telemetry radio, then shows each drone on the map with its flight mode, battery, height, speed and GPS, and shares it with the TAK network as a friendly air track. Change its port or turn sharing off in Plugin Preferences, or turn the plugin off in the Plugins pane. To try it without a drone, run `tools/uas/mav_sim.py` (it needs `pip install pymavlink`).

## Layout

```
api/          the plugin interface
core/         coordinates, geodesy, CoT and TAK Protocol, GNSS, DTED, and CSV, GPX, KML and shapefiles
net/          mesh, direct and TAK Server connections
engine/       the globe: OpenGL renderer and Cesium Native bindings
native/       the C++ shim over Cesium Native, with its build scripts
app/          the Swing application: workspaces, ribbon, panes, map tools, comms and GPS
plugins/      platform plugins that ship with TAS II: uas/ for MAVLink drones
packaging/    Linux, macOS and Windows packages and the install scripts
tools/        reference test data generators, the map catalog importer, interop helpers and a MAVLink simulator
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

See [LEGAL.md](LEGAL.md) for ownership, licenses, map credits and disclaimers.
