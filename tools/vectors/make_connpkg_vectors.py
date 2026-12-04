#!/usr/bin/env python3
"""Writes connection packages made by FreeTAKServer's own generator into the folder given, with placeholder certificates."""
import io
import json
import pathlib
import sys
import zipfile

from FreeTAKServer.core.configuration.MainConfig import MainConfig
from FreeTAKServer.core.util import certificate_generation as cg

OUT = pathlib.Path(sys.argv[1])
config = MainConfig.instance()


def placeholders(data: bytes) -> bytes:
    """Rewrites a package with every certificate replaced by its own name, inside nested zips too."""
    out = io.BytesIO()
    with zipfile.ZipFile(io.BytesIO(data)) as src, zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as dst:
        for info in src.infolist():
            body = src.read(info.filename)
            if info.filename.lower().endswith(".p12"):
                body = ("placeholder " + info.filename.rsplit("/", 1)[-1]).encode()
            elif info.filename.lower().endswith(".zip"):
                body = placeholders(body)
            dst.writestr(info.filename, body)
    return out.getvalue()


OUT.mkdir(parents=True, exist_ok=True)
server_file = config.UserConnectionIP.replace(".", "-") + "_" + config.version.replace(".", "-") + "_" + config.nodeID + ".p12"
cases = []
for user, kind in (("vectoruser", "mobile"), ("vectorwintak", "wintak")):
    cg.AtakOfTheCerts().bake(common_name=user)
    if kind == "wintak":
        cg.generate_wintak_zip(user_filename=user + ".p12", server_address=config.UserConnectionIP)
    else:
        cg.generate_standard_zip(user_filename=user + ".p12", server_address=config.UserConnectionIP)
    made = pathlib.Path(config.ClientPackages, user + ".zip")
    if not made.exists():
        made = pathlib.Path(user + ".zip")
    name = f"fts-{kind}.zip"
    (OUT / name).write_bytes(placeholders(made.read_bytes()))
    cases.append({
        "file": name,
        "description": "FreeTAKServer_" + config.UserConnectionIP,
        "host": config.UserConnectionIP,
        "port": int(config.SSLCoTServicePort),
        "protocol": "ssl",
        "trustStoreName": server_file,
        "trustStore": "placeholder " + server_file,
        "trustStorePassword": config.password,
        "clientCertName": user + ".p12",
        "clientCert": "placeholder " + user + ".p12",
        "clientCertPassword": config.password,
    })
(OUT / "connpkg.json").write_text(json.dumps({"generator": "FreeTAKServer " + config.version, "cases": cases}, indent=2) + "\n")
print("wrote", len(cases), "packages to", OUT)
