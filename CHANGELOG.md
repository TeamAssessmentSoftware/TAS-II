# Changes

## 0.1.1, 29 November 2026

- Packages for Windows (x64) and macOS 13.3 or later (Intel, and Apple silicon through Rosetta 2), installed by the one-line commands in the README.
- The Windows installer lists TAS II in Settings, Apps, where Uninstall removes it.
- Map tiles are cached in `%LOCALAPPDATA%` on Windows and `~/Library/Caches` on macOS, out of roaming profiles and backups.
- The globe starts on Windows and macOS. In earlier builds it failed there before drawing anything.
- On Windows computers without OpenGL 4.1, such as virtual machines, TAS II draws with the Mesa software renderer it ships with.
- GPS and GNSS: serial and USB receivers with their speed found automatically, gpsd, NMEA over TCP or UDP, and Windows location, set in Preferences, GPS Preferences. Our position report carries the course, speed and accuracy.
- Our position shows as a shaded cyan ball with a pointer while moving, an accuracy ring, and gray when the GPS goes quiet.
- GPS readings with values no receiver could send, such as an impossible height, are treated as unknown instead of being shared with the TAK network.
- The camera no longer goes into hills or under the ground, and markers, shapes, zoom, pan and the pointer position sit on the terrain instead of the ellipsoid below it.
- Map credits are no longer shown in the app; [LEGAL.md](LEGAL.md) lists the map sources.
- Plugins: jars in the plugins folder that add buttons and panes, read and place map points and send CoT, with a Plugins pane to install, turn off and remove them. On Windows, a plugin removed while it runs is deleted when TAS II next starts.
- Digital Pointer tab: DP1, DP2 and DP3 are pointers everyone on the network sees. Click one, then click the globe to move it; click it again to lock it, and right click it to remove it. Other TAK clients get them as your callsign with .DP1 to .DP3, every 5 seconds while they are placed. Mark now follows each click until you click Mark again.
- Draw tab: RangeFan places a range fan where you click, with rings every 100 m from 100 to 500 m all the way around. Set its direction, spread, distances, edge and orientation lines and range labels in Properties. Range fans stay on your own map, as in TAKX.
- Arrows, measure lines and other drawn lines can be clicked anywhere along the line to open their menu, and Delete or Backspace deletes the selected item. Dynamic Measure keeps measuring until you stop it, and its line goes away when it stops, as in TAKX.
- OpenGL Info shows the OpenGL logo.
- Item menu: Undo puts an item back the way it was before its last change, Device Log lists the messages kept for it, Configure renames it and edits its remarks, Fine Adjust zooms in close so one click places it exactly, Clear Alarms removes its System Messages, and Deactivate turns its alarms and messages off or back on.
- Application menu: Package saves your items as a TAK data package for ATAK, WinTAK and TAKX; Project Cleaner archives older projects as zip files or deletes them; Project Settings shows the project's details and sets a banner, such as a classification marking, across the top and bottom of every workspace; Plugin Preferences shows each plugin's settings page.
- UAS plugin, shipped with TAS II: shows MAVLink drones (ArduPilot, PX4 and others) from UDP, TCP or a USB telemetry radio as friendly air tracks with their mode, battery, height, speed and GPS, shares them with the TAK network, and goes to them on the map. Turn it off or set it up from Plugins and Plugin Preferences.
- Maps tab: Load Elevation Files loads DTED (levels 0 to 2, files or folders) for the 3D terrain and the Elev readout, which use it ahead of downloaded heights and without the network where it covers; it loads again at the next start. Terrain Discovery shows the loaded DTED's coverage, its resolution, or a false color image of its heights.
- Maps tab: Load Imagery Files adds GeoTIFF (WGS 84, Web Mercator or UTM, with its overviews and NoData), MBTiles and Web Mercator GeoPackage files as map layers, flies to the first, and loads them again at the next start.
- Maps pane: layers in the Layer Stack can be selected for Delete and Properties, and Go To flies to a loaded file's area.
- Maps tab: Map Set Builder saves the maps on the globe and the terrain heights over an area, for use without a network. Pick a drawn shape or draw a rectangle, polygon or path with a width, tick the maps, set the zooms, and Build. It shows how many tiles and about how much space it needs, saves each map as an MBTiles file in the map set's folder, picks up where a stopped or failed build left off, and can add the result to the map when it finishes. Maps whose providers forbid offline use are listed but cannot be saved.
- Load Elevation Files also loads the terrain heights a map set saved.
- Maps tab: Load Model Files shows 3D models on the globe: 3D Tiles tilesets (tileset.json, its folder or a zip), and OBJ models placed by Pix4D (a .prj and offset file) or ContextCapture (metadata.xml, tiled exports included), with their textures. Models load again at the next start and can be removed from the Maps pane.
- Imagery files and map sets no longer cover the maps beneath them with blurry low zoom tiles outside their own area.
- Maps tab: Image lays a picture (PNG, JPEG, GIF, BMP or TIFF) on the map, over the view or where a GeoTIFF's tags place it. In the Image Overlay pane, Adjust lets you drag its corners to fit it to the ground or drag inside it to move it, and you can turn it, fit it to the view, set its opacity, go to it or remove it. Pictures load again at the next start.
- Range & Bearing tab: Drifter moves a marker on a constant heading or along a route at a set speed, with an optional start delay, to estimate where something without GPS is now. Play, pause, reset, edit or delete each one, or move them all ahead by some minutes for planning. A new report from the network puts a drifting marker back where it was reported.
- Data tab: import GPX, CSV and recorded NMEA logs, and export GPX and CSV.
- Maps tab: import shapefiles in WGS 84, UTM or Web Mercator.
- Favorites: save the active workspace's view from the Maps tab and fly back to it from the Favorites pane. Help and Report Issue open the guide and the issue form.
- Sharper map imagery, with a Standard map detail in Display Preferences that uses about half the data.
- Map tiles just past the edges of each workspace load too, so panning shows ground that is already sharp instead of black gaps and blurry blocks. A first visit to an area loads about half again as much data.
- The cyan frame around the focused workspace is thinner.
- Maps never show "Map data not yet available" tiles. Where a map server has nothing at a zoom level, TAS II shows its next coarser imagery instead (Esri and other ArcGIS servers, and Bing).
- The side and bottom pane tabs are easier to read, with larger icons and labels that are no longer cut off.
- The globe renders at full resolution on scaled screens, such as 150% Windows displays and Retina Macs.

## 0.1.0, 28 November 2026

First release, for Linux.

- A TAKX-style window: the ribbon, docked panes and one or two map workspaces side by side, each with its own camera.
- Mesh SA over UDP multicast, TAK Server connections over TCP and TLS with client certificates, and direct links to other clients.
- Markers, drawings, routes, range and bearing tools, Bloodhound, chat and the emergency alert, in the formats ATAK, WinTAK and TAKX use. Tested against ATAK 5.6.
- KML, KMZ and GPX import and export, and projects that save themselves.
- About 1,400 maps, a layer stack, 3D terrain and the NASA Blue Marble when no map has loaded. Map credits show on the globe.
- Map service keys are kept in the system keychain.
- Packages for Debian and Ubuntu, Fedora and RHEL, openSUSE and Arch, plus an AppImage and a tar.gz.

Not done yet: the Windows and macOS builds, map downloads, and some TAKX tools, which show grayed with a tooltip.
