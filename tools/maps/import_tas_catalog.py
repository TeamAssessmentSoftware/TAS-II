#!/usr/bin/env python3
"""Builds app/src/main/resources/sa/app/maps/catalog.json, the map list TAS II offers.

It reads the map choices the owner's TAS client offers (its curated basemaps and keyed providers in
src/core/basemaps/src/Basemap.cpp, and its copy of the OpenStreetMap Editor Layer Index in
src/app/data/imagery.json) and writes them in TAS II's own format. Only facts are taken: names,
service URLs, zoom limits and credits. Keyless curated maps are checked online and dropped when
the service is gone.

    python3 tools/maps/import_tas_catalog.py ../TAS [--no-check]
"""
import json
import pathlib
import re
import sys
import urllib.request

OUT = pathlib.Path(__file__).resolve().parents[2] / "app/src/main/resources/sa/app/maps/catalog.json"
GROUPS = {"Imagery": "Imagery", "Topo": "Topographic", "Street": "Street", "Water": "Water",
          "Aeronautical": "Aeronautical"}


def c_string(s):
    # joins adjacent C string literals and decodes \xNN escapes (UTF-8 bytes)
    parts = re.findall(r'"((?:[^"\\]|\\.)*)"', s)
    raw = "".join(parts)
    b = re.sub(r"\\x([0-9A-Fa-f]{2})", lambda m: chr(int(m.group(1), 16)), raw).replace('\\"', '"')
    return b.encode("latin-1").decode("utf-8")


def curated(cpp):
    body = cpp[cpp.index("std::vector<Basemap>"):cpp.index("const std::vector<KeyProvider>& keyProviders")]
    out = []
    for m in re.finditer(r"\{(\"[a-zA-Z0-9]+\",\s*\".*?)\},\s*\n", body, re.S):
        e = m.group(1)
        head = re.match(r'"([^"]+)",\s*"((?:[^"\\]|\\.)*)",\s*Category::(\w+),', e)
        if not head:
            continue
        rest = e[head.end():]
        url_part, after = rest.split("TileOrder::", 1)
        order, after = after.split(",", 1)
        zoom = int(re.match(r"\s*(\d+)", after).group(1))
        after = after[re.match(r"\s*\d+,", after).end():]
        strings = re.findall(r'"((?:[^"\\]|\\.)*)"', after)
        provider = None
        if re.search(r',\s*false\s*,\s*"(\w+)"\s*$', after.strip()):
            provider = re.search(r',\s*false\s*,\s*"(\w+)"\s*$', after.strip()).group(1)
        credit = c_string(after.split(", false")[0]) if strings else ""
        out.append({"id": head.group(1), "name": c_string('"' + head.group(2) + '"'),
                    "group": GROUPS.get(head.group(3), head.group(3)), "template": c_string(url_part),
                    "maxLevel": zoom, "credit": credit, "provider": provider})
    return out


def providers(cpp):
    body = cpp[cpp.index("const std::vector<KeyProvider>& keyProviders"):]
    out = []
    for m in re.finditer(r'\{"(\w+)",\s*"([^"]+)",\s*"([^"]+)",\s*"([^"]+)",\s*((?:"(?:[^"\\]|\\.)*"\s*)+)\}', body):
        out.append({"id": m.group(1), "name": m.group(2), "keyName": m.group(3), "signupUrl": m.group(4),
                    "note": c_string(m.group(5))})
    return out


def to_entry(b):
    t = b["template"]
    e = {"id": b["id"], "name": b["name"], "group": b["group"], "maxLevel": b["maxLevel"],
         "credit": b["credit"], "provider": b["provider"]}
    if t.startswith("google-tiles://"):
        kind = t[len("google-tiles://"):].split("/")[0]
        e.update(type="google", layer={"hybrid": "satellite"}.get(kind, kind),
                 layerTypes=["layerRoadmap"] if kind in ("hybrid", "terrain") else [])
    elif t.startswith("bing:"):
        e.update(type="bing", layer=t[5:])
    elif t.startswith("azure:"):
        e.update(type="azure", layer=t[6:])
    elif t.startswith("ion:"):
        asset, _, opts = t[4:].partition("?")
        e.update(type="ion", asset=int(asset), options=opts or None)
    else:
        e.update(type="xyz", url=t.replace("{bbox-epsg-3857}", "{minimumX},{minimumY},{maximumX},{maximumY}"))
    return e


def eli(path):
    out = []
    for s in json.load(open(path, encoding="utf-8")):
        t = s.get("template", "")
        # some entries carry an encrypted template instead of a URL; those cannot be used
        if not t.startswith("http") or "{apikey}" in t or s.get("type") not in ("tms", "wms"):
            continue
        if s["type"] == "wms":
            if "EPSG:3857" not in (s.get("available_projections") or ["EPSG:3857"]):
                continue
            t = (t.replace("{proj}", "EPSG:3857")
                 .replace("{bbox}", "{minimumX},{minimumY},{maximumX},{maximumY}"))
        else:
            t = t.replace("{zoom}", "{z}").replace("{-y}", "{-y}")
            t = re.sub(r"\{switch:([^,}]+)[^}]*\}", r"\1", t)
        if re.search(r"\{(?!z\}|x\}|y\}|-y\}|minimumX|minimumY|maximumX|maximumY|width\}|height\})[^}]*\}", t):
            continue
        zoom = s.get("max_zoom") or s.get("zoom_extent", [0, 19])[-1] or 19
        out.append({"id": "eli-" + s["id"], "name": s["name"], "group": "Regional", "type": "xyz", "url": t,
                    "maxLevel": int(min(zoom, 22)), "credit": (s.get("attribution") or {}).get("text", ""),
                    "provider": None, "overlay": bool(s.get("overlay")), "region": True})
    return out


# a world tile at zoom 3, then a US tile at zoom 8 for services that only cover the US at depth
PROBES = [("3", "2", "3", "4"), ("8", "72", "96", "159")]


def alive(url):
    for z, x, y, ny in PROBES:
        probe = (url.replace("{z}", z).replace("{x}", x).replace("{y}", y).replace("{-y}", ny)
                 .replace("{minimumX}", "-10018754").replace("{minimumY}", "0")
                 .replace("{maximumX}", "-5009377").replace("{maximumY}", "5009377"))
        try:
            req = urllib.request.Request(probe, headers={"User-Agent": "TAS-II catalog check"})
            with urllib.request.urlopen(req, timeout=15) as r:
                if r.status == 200:
                    return True
        except Exception:
            continue
    return False


def main():
    tas = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "../TAS")
    check = "--no-check" not in sys.argv
    cpp = (tas / "src/core/basemaps/src/Basemap.cpp").read_text(encoding="utf-8")
    entries = [to_entry(b) for b in curated(cpp)]
    if check:
        kept = []
        for e in entries:
            if e["type"] == "xyz" and not e["provider"] and not alive(e["url"]):
                print("dropped, not answering:", e["name"])
                continue
            kept.append(e)
        entries = kept
    regional = eli(tas / "src/app/data/imagery.json")
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps({"_source": "tools/maps/import_tas_catalog.py",
                               "providers": providers(cpp), "maps": entries + regional},
                              indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"wrote {OUT}: {len(entries)} curated, {len(regional)} regional, {len(providers(cpp))} key providers")


if __name__ == "__main__":
    main()
