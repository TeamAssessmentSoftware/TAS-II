> Copyright (c) 2026 Grange Dev Group, publishing as Team Assessment Software. TAS II is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License, version 3. It comes with no warranty. See [LICENSE](LICENSE) and [LEGAL.md](LEGAL.md).

# TAS II

A desktop TAK client for Windows, Linux and macOS. It works like TAKX, with two map workspaces side by side, and talks to ATAK, iTAK, WinTAK, TAKX and TAK Server.

<p align="center">
  <img src="screenshots/main.jpg" width="49%" alt="Main window with Overlays and an imported plan">
  <img src="screenshots/workspaces.jpg" width="49%" alt="Two workspaces, each with its own camera">
  <img src="screenshots/terrain.jpg" width="49%" alt="3D terrain at Mount Rainier">
  <img src="screenshots/maps.jpg" width="49%" alt="The Maps pane and its layer catalogue">
</p>

## Build and run

You need JDK 25, CMake 3.24 or newer, Ninja, a C++20 compiler and Git.

```
native/build.sh     # once: builds Cesium Native and the shim, about an hour
./gradlew run       # starts TAS II
./gradlew test      # runs the tests
```

`--shot out.png` saves a screenshot and exits, which helps when testing under Xvfb.

## Install

Linux:

```
curl -fsSL https://github.com/TeamAssessmentSoftware/TAS-II/releases/latest/download/install.sh | sh
```

Windows, in PowerShell:

```
irm https://github.com/TeamAssessmentSoftware/TAS-II/releases/latest/download/install.ps1 | iex
```

On macOS, use the Linux command. The Windows and macOS builds are not published yet, and until they are, both commands say so.

The Linux command picks the package for your distribution (deb, rpm or pacman, or the tar.gz elsewhere), checks it against the release's SHA256SUMS and opens TAS II's ports in UFW or firewalld: UDP 6969 and 17012, TCP 4242 to 4251. Remove it with `curl -fsSL https://github.com/TeamAssessmentSoftware/TAS-II/releases/latest/download/install.sh | sudo sh -s remove`. The Windows command installs for your user only, in `%LOCALAPPDATA%\Programs\TAS II`, with a Start menu shortcut.

To build and install the Linux packages yourself:

```
./gradlew :app:packageLinux
sudo sh app/build/package/install.sh
```

Settings are in `~/.config/tas2` on Linux, `%APPDATA%\Team Assessment Software\TAS II` on Windows and `~/Library/Application Support/TAS II` on macOS. Map tiles are cached in `~/.cache/tas2`.

## Layout

```
core/       coordinates, geodesy, CoT and TAK Protocol
net/        mesh and TAK Server connections
engine/     the globe: renderer and Cesium Native bindings
native/     the C++ shim over Cesium Native
app/        the Swing application
packaging/  Linux packages and the install script
tools/      test data and interop helpers
```

**Additional notice** 
```
Please note this platform is not affiliated or endorsed by gov / tak.gov, we built it as an independent, easier, cross platform TAK client that works alongside TAKX,
Not everything is 100% done or working with all tak products, another issue is many third party assets, icons etc are not public or have their own licenses,
Meaning we either cannot implement certain things or they need to be made from scratch, if you do use this platform please use it responsibly.
```

See [LEGAL.md](LEGAL.md) for ownership, licences, map credits and disclaimers.
