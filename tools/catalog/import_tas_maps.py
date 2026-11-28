#!/usr/bin/env python3
"""Brings TAS's map list into TAS II's catalogue (app/src/main/resources/sa/app/maps/catalog.json).

TAS II carries every map TAS has. This reads TAS's two lists and merges them in, keeping
TAS II's own entries and replacing earlier imports, so it can run again whenever TAS's lists change:

- the basemaps (src/core/basemaps/src/Basemap.cpp): global maps and the keyed providers they need;
- the regional imagery index (src/app/data/imagery.json, iD's copy of the OpenStreetMap Editor Layer Index),
  listed as regional so the Maps pane shows them only while searching, as TAS did.

    python3 tools/catalog/import_tas_maps.py <TAS checkout>

TAS's Google entries are skipped (TAS II has its own), and so are services that no longer answer (DEAD).
"""
import codecs
import json
import re
import sys
from pathlib import Path

CATALOG = Path(__file__).resolve().parents[2] / "app/src/main/resources/sa/app/maps/catalog.json"
# USGS retired USGSImageryTopo; its server lists only Hydro, ImageryOnly, ShadedReliefOnly and Topo (2026-11-28)
DEAD = {"usgsImageryTopo"}
# zooms a service has tiles for, where it answers 404 below them (checked 2026-11-28)
MIN_LEVEL = {"faaSectional": 8}
GROUPS = {"Topo": "Topographic", "Imagery": "Imagery", "Street": "Street", "Water": "Water",
          "Aeronautical": "Aeronautical"}
REGIONAL_GROUPS = {"photo": "Imagery", "historicphoto": "Historic Imagery", "map": "Maps",
                   "osmbasedmap": "Street", "historicmap": "Historic Maps", "elevation": "Elevation"}
LIT = r'"(?:[^"\\]|\\.)*"'
# placeholders the regional index uses, as the Cesium tags TAS II's templates take, in Web Mercator
REGIONAL_TAGS = {"{zoom}": "{z}", "{proj}": "EPSG:3857", "{wkid}": "3857", "{width}": "256", "{height}": "256",
                 "{bbox}": "{minimumX},{minimumY},{maximumX},{maximumY}"}


def literal(chunk):
    raw = "".join(p[1:-1] for p in re.findall(LIT, chunk))
    return codecs.escape_decode(raw.encode("latin-1"))[0].decode("utf-8")


def basemaps(tas):
    src = (tas / "src/core/basemaps/src/Basemap.cpp").read_text(encoding="utf-8")
    entry = re.compile(r'\{"(\w+)", (' + LIT + r'), Category::(\w+),\s*((?:' + LIT + r'\s*)+),\s*TileOrder::(\w+),\s*'
                       r'(\d+),\s*((?:' + LIT + r'\s*)+)(?:,\s*(true|false))?(?:,\s*"(\w*)")?\}')
    maps = []
    for m in entry.finditer(src):
        bid, label, cat, url, _order, maxz, attr, offline, provider = m.groups()
        url = literal(url)
        if url.startswith("google-tiles://") or bid in DEAD:
            continue
        e = {"id": bid, "name": literal(label), "group": GROUPS.get(cat, cat), "maxLevel": int(maxz),
             "credit": literal(attr), "provider": provider or None, "download": offline != "false"}
        if bid in MIN_LEVEL:
            e["minLevel"] = MIN_LEVEL[bid]
        if url.startswith("bing:"):
            e.update(type="bing", layer=url[5:])
        elif url.startswith("azure:"):
            e.update(type="azure", layer=url[6:])
        elif url.startswith("ion:"):
            asset, _, options = url[4:].partition("?")
            e.update(type="ion", asset=int(asset), options=options or None)
        else:
            e.update(type="xyz", url=url)
        maps.append(e)
    provider = re.compile(r'\{"(\w+)", (' + LIT + r'), (' + LIT + r'),\s*(' + LIT + r'),\s*((?:' + LIT + r'\s*)+)\}')
    providers = [{"id": p, "name": literal(n), "keyName": literal(k), "signupUrl": literal(s), "note": literal(t)}
                 for p, n, k, s, t in provider.findall(src)]
    return maps, providers


def regional(tas, known_urls):
    maps = []
    for r in json.loads((tas / "src/app/data/imagery.json").read_text(encoding="utf-8")):
        url = r.get("template", "")
        for tag, cesium in REGIONAL_TAGS.items():
            url = url.replace(tag, cesium)
        # {switch:a,b,c} picks one of several mirrors; the first serves the same tiles
        url = re.sub(r"\{switch:([^,}]+)[^}]*\}", r"\1", url)
        if r.get("type") not in ("tms", "wms") or not url.startswith("http") or url in known_urls:
            continue
        if re.search(r"\{(?!z\}|x\}|y\}|-y\}|key\}|minimumX|minimumY|maximumX|maximumY)[^}]*\}", url):
            continue
        zooms = r.get("zoomExtent") or [0, 19]
        # the index carries LINZ's key for map editors; TAS II asks for the user's own instead
        provider = None
        if "basemaps.linz.govt.nz" in url:
            url = re.sub(r"([?&]api=)[^&]+", r"\1{key}", url)
            provider = "linz"
        maps.append({"id": "region:" + r["id"], "name": r["name"],
                     "group": REGIONAL_GROUPS.get(r.get("category"), "Other"), "maxLevel": int(zooms[1] or 19),
                     "minLevel": int(zooms[0] or 0), "credit": r.get("description") or "", "provider": provider,
                     # each source sets its own terms; downloading stays off until they are known
                     "download": False, "region": True, "type": "xyz", "url": url,
                     "overlay": bool(r.get("overlay"))})
    return maps


def main():
    tas = Path(sys.argv[1])
    catalog = json.loads(CATALOG.read_text(encoding="utf-8"))
    base, providers = basemaps(tas)
    imported = {e["id"] for e in base}
    own = [m for m in catalog["maps"] if m["id"] not in imported and not m["id"].startswith("region:")
           and m["id"] not in DEAD]
    for m in own:
        m.setdefault("download", False)
    known = {m.get("url") for m in own + base}
    region = regional(tas, known)
    catalog["maps"] = own + [e for e in base if e["id"] not in {m["id"] for m in own}] + region
    providers.append({"id": "linz", "name": "LINZ Basemaps", "keyName": "API key",
                      "signupUrl": "https://basemaps.linz.govt.nz",
                      "note": "A free key from Toitu Te Whenua LINZ for New Zealand imagery and maps."})
    have = {p["id"] for p in catalog["providers"]}
    catalog["providers"] += [p for p in providers if p["id"] not in have]
    CATALOG.write_text(json.dumps(catalog, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"{len(own)} own, {len(base)} basemaps from TAS, {len(region)} regional; "
          f"{len(catalog['maps'])} maps, {len(catalog['providers'])} key providers")


if __name__ == "__main__":
    main()
