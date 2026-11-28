> **Proprietary and confidential.** Copyright (c) 2026 Grange Dev Group, publishing as Team Assessment Software. All rights reserved. See [LICENSE](LICENSE).

# TAS II

TAS II is a desktop TAK client for Windows, Linux and macOS, written in Java, laid out and working like TAKX-CIV, with two globes side by side. The globe streams through Cesium Native and is drawn by our own OpenGL 4.1 renderer. It talks CoT over the mesh and to TAK Server, in XML and TAK Protocol v1, so ATAK, iTAK, WinTAK and TAKX see it as one of their own.

## Run it

You need JDK 25, CMake 3.24+, Ninja, a C++20 compiler and Git.

```
native/build.sh          # once: builds Cesium Native (about an hour) and the sa_cesium shim
./gradlew run            # starts TAS II
./gradlew test           # unit and architecture tests
./gradlew :engine:test -Dsa.it=true   # renders real tiles headless and checks the picture
```

## Install on Linux

`./gradlew :app:packageLinux` builds a `.deb`, `.rpm`, pacman package, AppImage and `.tar.gz` into `app/build/package`, with `install.sh` beside them (run `native/build-portable.sh` once first). On any distribution, `sudo sh install.sh` installs the right one: apt, dnf, zypper and pacman systems get their native package and its dependencies, others (Void, Solus and the like) get the tar.gz in `/opt/tas-ii` with a menu entry. `sudo sh install.sh remove` uninstalls. Packages run on glibc 2.28 or newer, which covers distributions from 2018 on; `packaging/linux/test-distros.sh` installs and starts each one in a container.

Installing adds firewall rules for TAS II's own ports, UDP 6969 and 17012 (mesh) and TCP 4242 to 4251 (direct links from other TAK clients), in UFW or firewalld, and removing it takes them out. The AppImage, tar.gz and the Windows and macOS builds ask for the same once at first start through the system's administrator prompt; TAK Server ▸ Open Firewall Ports asks again. The globe draws on Intel, AMD and NVIDIA GPUs and falls back to software rendering in VMs.

Settings live in `~/.config/tas2` on Linux, `%APPDATA%\Team Assessment Software\TAS II` on Windows and `~/Library/Application Support/TAS II` on macOS. Map tiles are cached in `~/.cache/tas2` (or under the settings folder).

For screenshots without a window on your desktop, run under Xvfb and use the shot mode:

```
Xvfb :99 -screen 0 1920x1080x24 &
DISPLAY=:99 ./gradlew :app:run --args="--shot out.png --globes 2 --open overlays,maps --at '38.9 -77.03 30000'"
```

`--location "lat lon"` sets your position, `--mesh on|off` overrides the mesh setting, `--tab Maps` opens a ribbon tab. `-Dsa.mesh.interfaces=lo` keeps mesh traffic on chosen interfaces, which is how the interop test runs on a machine whose firewall drops multicast.

## What it does today

The window follows TAKX 5.8: its ribbon tabs and buttons in TAKX's order, panes docked left, right and along the bottom with flaps on the edges, the two globe workspaces in the middle and the status bar along the bottom. Home ▸ New Workspace opens Workspace 2 beside Workspace 1; each keeps its own camera and layer choices. TAS II carries the tools TAKX and WinTAK have and nothing beyond them; docs/TAKX-PARITY.md tracks each one.

The Maps pane offers TAKX's public default (USGS NAIP Plus), USGS Imagery and Topo, OpenStreetMap, and with your own keys Google, Bing and Cesium ion (world terrain and 3D buildings). Maps ▸ Connect to Imagery Server adds any XYZ, WMS, WMTS, TMS or 3D Tiles server with auth headers and a refresh interval, which is how live satellite feeds are added; `{date}` and `{datetime}` in a URL are filled with the current time.

On the network it joins the mesh SA group 239.2.3.1:6969, beacons your position, shows contacts and markers from XML and protobuf senders, and connects to TAK Servers over TCP or TLS with PKCS#12 client certificates, moving to TAK Protocol v1 when the server offers it. Shapes, markers, spot map points and range and bearing lines from ATAK, WinTAK and TAKX draw with their sender's colours, fills and icons. The Point Dropper and the Draw and Range & Bearing tools place points and shapes on your globe; as in TAKX, nothing leaves your machine until you pick Send as CoT on its radial menu, and then it goes out in ATAK's own format.

What is still to come is in [docs/PLAN.md](docs/PLAN.md); buttons for it are in place on the ribbon and greyed out.

## Layout

```
core/      coordinates, geodesy, CoT and TAK Protocol codecs (pure Java)
net/       mesh and TAK Server transports
engine/    the globe: Java API, LWJGL renderer, FFM bindings to sa_cesium
native/    sa_cesium, the C++ shim over Cesium Native
app/       the Swing application
tools/     fixture generators and interop helpers
docs/      plan, architecture, interface, decisions
```

[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) explains the render thread and the native boundary. [docs/UX.md](docs/UX.md) describes the interface.
