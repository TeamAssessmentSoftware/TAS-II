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

Settings live in `~/.config/tas2` on Linux, `%APPDATA%\Team Assessment Software\TAS II` on Windows and `~/Library/Application Support/TAS II` on macOS. Map tiles are cached in `~/.cache/tas2` (or under the settings folder).

For screenshots without a window on your desktop, run under Xvfb and use the shot mode:

```
Xvfb :99 -screen 0 1920x1080x24 &
DISPLAY=:99 ./gradlew :app:run --args="--shot out.png --globes 2 --open overlays,maps --at '38.9 -77.03 30000'"
```

`--location "lat lon"` sets your position, `--mesh on|off` overrides the mesh setting, `--tab Maps` opens a ribbon tab and `--theme "TAS Blue"` picks the blue theme. `-Dsa.mesh.interfaces=lo` keeps mesh traffic on chosen interfaces, which is how the interop test runs on a machine whose firewall drops multicast.

## What it does today

The window follows TAKX: the ribbon tabs in TAKX order, panes docked left and right with flaps on the edges, the globe workspace in the middle and the status bar along the bottom. Home ▸ New Globe opens a second globe; each globe keeps its own camera and layer choices, and View ▸ Link Globes moves them together.

Maps come from Esri, OpenStreetMap and OpenTopoMap without keys, from Google Maps Platform (2D tiles and Photorealistic 3D Tiles), Bing and Cesium ion with your own keys, and from NASA GIBS as live satellite layers that refresh every 10 minutes or every day. Any XYZ, WMS, WMTS, TMS or 3D Tiles server can be added with auth headers and a refresh interval.

On the network it joins the mesh SA group 239.2.3.1:6969, beacons your position, shows contacts and markers from XML and protobuf senders, and connects to TAK Servers over TCP or TLS with PKCS#12 client certificates, moving to TAK Protocol v1 when the server offers it. The Point Dropper places hostile, friendly, neutral and unknown points by click or typed position and shares them.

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
