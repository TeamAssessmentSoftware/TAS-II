# Legal

This page says what TAS II is and is not, who owns what, and what you take on when you use it. TAS II is free software under the GNU General Public License, version 3 ([LICENSE](LICENSE)), apart from its map engine, whose source is not published. The notices here add to that license only as its section 7 allows, for warranty and liability, legal notices and trademarks, and take away none of the rights it gives.

## An independent project

- TAS II is made by Grange Dev Group, publishing as Team Assessment Software.
- It is not affiliated with, endorsed, sponsored or approved by the U.S. Department of Defense, any branch of the armed forces, any other government or agency, the TAK Product Center or tak.gov.
- It is not affiliated with the makers of any software it works with, including ATAK, iTAK, WinTAK, TAKX and TAK Server.
- It is a civilian project. It is not developed for, funded for or supported for military use.

## Names and trademarks

- ATAK, iTAK, WinTAK, TAKX, TAK Server and other product names belong to their owners. TAS II names them only to say which software it can exchange data with. The GPL grants no right to use any of these names or marks, nor the names Team Assessment Software, TAS and TAS II, beyond describing the software truthfully.
- TAS II does not use their logos or artwork.
- Cesium, Google, Microsoft, Bing, Esri, OpenStreetMap, NASA and every other name mentioned belong to their owners.
- OpenGL® and the oval logo are trademarks or registered trademarks of Hewlett Packard Enterprise in the U.S. and/or other countries worldwide. TAS II shows the logo only on OpenGL Info, the report of the OpenGL renderer it draws its maps with.

## An original work

- TAS II is an original creative work, written from scratch.
- It contains no source code, artwork, icons, map data or text taken from ATAK, iTAK, WinTAK, TAKX or TAK Server.
- Its screens follow layouts and workflows that are common across situational awareness software, so people who know those tools can learn it quickly. The design, code and graphics were made independently.
- It exchanges data through open formats: Cursor on Target (CoT) XML and the TAK protocol, built from public documentation. No code from those projects is included.
- Map symbols follow the published MIL-STD-2525 standard.

## Third-party software

These parts keep their own licenses:

| Part | License |
| --- | --- |
| Cesium Native, by Cesium GS, Inc., and the libraries it uses | Apache 2.0, and each library's own license |
| FlatLaf | Apache 2.0 |
| JSVG | MIT |
| Gson | Apache 2.0 |
| jSerialComm | Apache 2.0, or LGPL 3.0 |
| SQLite JDBC, by Xerial | Apache 2.0 |
| SQLite | Public domain |
| SLF4J | MIT |
| Material Symbols icons, by Google | Apache 2.0 |
| Eclipse Temurin Java runtime, in the installers other than the musl Linux packages | GPL 2.0 with the Classpath Exception |
| BellSoft Liberica Java runtime, in the musl Linux packages | GPL 2.0 with the Classpath Exception |
| Blue Marble world image, by NASA Earth Observatory | Public domain |

## Maps, elevation and search

- TAS II ships no map data apart from NASA's Blue Marble image.
- Maps, elevation and place search come from online services that you choose. Each service has its own terms, including limits on heavy or offline use. You are responsible for following them and for any keys you enter.
- Map Set Builder does not save maps whose providers forbid saving their tiles for offline use, such as the OpenStreetMap, OpenStreetMap France, OpenTopoMap, VersaTiles, EOX and Esri public tile servers, Bing, Google, Azure and Cesium ion. For servers you add yourself, it is up to you to check that their terms allow it.
- TAS II does not show map credits on the globe. When you share or publish a view of a map, credit its provider as its terms require.
- Country and state borders and place names are downloaded from our server. Data © OpenStreetMap contributors, under the Open Database License.
- Place search uses OpenStreetMap's Nominatim. Search data © OpenStreetMap contributors, under the Open Database License.

3D terrain and the Elev readout use the Terrain Tiles elevation dataset. Its sources ask for this credit:

- ArcticDEM terrain data DEM(s) were created from DigitalGlobe, Inc., imagery and funded under National Science Foundation awards 1043681, 1559691, and 1542736;
- Australia terrain data © Commonwealth of Australia (Geoscience Australia) 2017;
- Austria terrain data © offene Daten Österreichs – Digitales Geländemodell (DGM) Österreich;
- Canada terrain data contains information licensed under the Open Government Licence – Canada;
- Europe terrain data produced using Copernicus data and information funded by the European Union - EU-DEM layers;
- Global ETOPO1 terrain data U.S. National Oceanic and Atmospheric Administration
- Mexico terrain data source: INEGI, Continental relief, 2016;
- New Zealand terrain data Copyright 2011 Crown copyright (c) Land Information New Zealand and the New Zealand Government (All rights reserved);
- Norway terrain data © Kartverket;
- United Kingdom terrain data © Environment Agency copyright and/or database right 2015. All rights reserved;
- United States 3DEP (formerly NED) and global GMTED2010 and SRTM terrain data courtesy of the U.S. Geological Survey.

## No warranty

- TAS II is provided "as is", without warranty of any kind, and no copyright holder is liable for damage arising from it (GPL, sections 15 and 16).
- Positions, ranges, bearings, heights and maps can be wrong, late or missing. Do not rely on TAS II alone where a mistake could hurt someone or damage property. Check against an independent source.
- TAS II is not certified, accredited or approved for any government network, for operational use, for navigation or for emergency response.

## What you are responsible for

- Using TAS II lawfully, including what you share and the networks you join.
- Not tracking people without their consent or where the law forbids it.
- Following the export control and sanctions laws that apply to you.

## Privacy

- TAS II sends your position, callsign and the items you share to the networks you join: the local mesh, TAK Servers and direct links. Anyone on those networks can receive them.
- TAS II downloads plugins from our server, which sees your IP address.
- TAS II sends no analytics, telemetry or crash reports to us.
- Map, elevation and search services see your IP address and the areas you view, as with any web map.
- Map service keys are kept in your computer's keychain.

## Contact

Send legal questions and takedown requests to the repository owners. Report security problems as [SECURITY.md](SECURITY.md) describes.
