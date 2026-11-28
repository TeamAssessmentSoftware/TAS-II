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

`./gradlew :app:packageDeb` builds `app/build/package/tas-ii_<version>_amd64.deb` with its own Java runtime and the native shim (run `native/build.sh` first). Install it with `sudo apt install ./tas-ii_0.1.0_amd64.deb`. TAS II then lives in `/opt/tas-ii`, starts from the TAS II menu entry or `/opt/tas-ii/bin/tas-ii`, and comes off again with `sudo apt remove tas-ii`. Windows and macOS installers are not built yet.

Settings live in `~/.config/tas2` on Linux, `%APPDATA%\Team Assessment Software\TAS II` on Windows and `~/Library/Application Support/TAS II` on macOS. Map tiles are cached in `~/.cache/tas2` (or under the settings folder).

For screenshots without a window on your desktop, run under Xvfb and use the shot mode:

```
Xvfb :99 -screen 0 1920x1080x24 &
DISPLAY=:99 ./gradlew :app:run --args="--shot out.png --globes 2 --open overlays,maps --at '38.9 -77.03 30000'"
```

`--location "lat lon"` sets your position, `--mesh on|off` overrides the mesh setting, `--tab Maps` opens a ribbon tab and `--theme "TAS Blue"` picks the blue theme. `-Dsa.mesh.interfaces=lo` keeps mesh traffic on chosen interfaces, which is how the interop test runs on a machine whose firewall drops multicast.

## What it does today

The window follows TAKX 5.8: its ribbon tabs and buttons in TAKX's order, panes docked left, right and along the bottom with flaps on the edges, the globe workspace in the middle and the status bar along the bottom. Home ▸ New Globe opens Globe: 2 beside the Primary Globe; each keeps its own camera and layer choices. TAS II carries the tools TAKX and WinTAK have and nothing beyond them; docs/TAKX-PARITY.md tracks each one.

The Maps pane offers TAKX's public default (USGS NAIP Plus) and every map TAS offers: Esri, USGS, OpenStreetMap and its variants, OpenTopoMap, NatGeo, Sentinel-2, VersaTiles, FAA sectionals, NOAA nautical charts, EMODnet bathymetry, and, with your own keys, Google, Bing, Azure, Cesium ion, Mapbox, MapTiler, HERE, TomTom, Stadia, Thunderforest and Ordnance Survey. About 1,100 regional layers from the OpenStreetMap Editor Layer Index turn up when you search. `tools/maps/import_tas_catalog.py` rebuilds the list. Maps ▸ Connect to Imagery Server adds any XYZ, WMS, WMTS, TMS or 3D Tiles server with auth headers and a refresh interval, which is how live satellite feeds are added; `{date}` and `{datetime}` in a URL are filled with the current time.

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
