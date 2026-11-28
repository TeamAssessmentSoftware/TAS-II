#!/usr/bin/env python3
"""A stand-in ATAK peer on the mesh, for interop checks without a phone.

Sends an SA as plain CoT XML and a hostile marker as TAK Protocol v1, encoded with Google's protobuf
library from the official takproto .proto files, then prints every SA it hears on 239.2.3.1:6969,
which is how we check that other clients can read TAS II's beacon.

    python3 -m venv .venv && .venv/bin/pip install grpcio-tools
    .venv/bin/python -m grpc_tools.protoc -I <atak-civ>/takproto --python_out=<out> <atak-civ>/takproto/*.proto
    PYTHONPATH=<out> .venv/bin/python tools/interop/mesh_peer.py --seconds 30
"""
import argparse
import datetime as dt
import socket
import struct
import time
import xml.etree.ElementTree as ET

import takmessage_pb2

GROUP, PORT = "239.2.3.1", 6969


def iso(t):
    return t.strftime("%Y-%m-%dT%H:%M:%S.") + f"{t.microsecond // 1000:03d}Z"


def sa_xml(lat, lon):
    now = dt.datetime.now(dt.timezone.utc)
    stale = now + dt.timedelta(minutes=2)
    return (f'<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n'
            f'<event version="2.0" uid="ANDROID-viper-peer" type="a-f-G-U-C" how="m-g" time="{iso(now)}" '
            f'start="{iso(now)}" stale="{iso(stale)}"><point lat="{lat}" lon="{lon}" hae="20.0" ce="5.0" '
            f'le="9999999.0"/><detail><takv device="Pixel 9" platform="ATAK-CIV" os="35" version="5.5.1.10"/>'
            f'<contact endpoint="*:-1:stcp" callsign="VIPER"/><uid Droid="VIPER"/>'
            f'<__group name="Cyan" role="Team Lead"/><status battery="81"/>'
            f'<track course="45.0" speed="1.2"/></detail></event>').encode()


def marker_proto(lat, lon):
    now_ms = int(time.time() * 1000)
    m = takmessage_pb2.TakMessage()
    e = m.cotEvent
    e.type = "a-h-G"
    e.uid = "peer-hostile-1"
    e.how = "h-g-i-g-o"
    e.sendTime = now_ms
    e.startTime = now_ms
    e.staleTime = now_ms + 3600_000
    e.lat, e.lon, e.hae, e.ce, e.le = lat, lon, 9999999.0, 9999999.0, 9999999.0
    e.detail.contact.callsign = "R.27.073000"
    e.detail.xmlDetail = '<remarks>seen from the bridge</remarks><archive/>'
    return bytes([0xBF, 0x01, 0xBF]) + m.SerializeToString()


def decode(data):
    if data[:1] == b"\xbf":
        m = takmessage_pb2.TakMessage()
        m.ParseFromString(data[3:])
        e = m.cotEvent
        return "proto", e.uid, e.type, e.detail.contact.callsign, e.lat, e.lon
    root = ET.fromstring(data)
    point = root.find("point")
    contact = root.find("detail/contact")
    return ("xml", root.get("uid"), root.get("type"), contact.get("callsign") if contact is not None else "",
            float(point.get("lat")), float(point.get("lon")))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--seconds", type=int, default=30)
    ap.add_argument("--lat", type=float, default=38.8935)
    ap.add_argument("--lon", type=float, default=-77.0353)
    ap.add_argument("--iface", default="0.0.0.0", help="address of the interface to use, 127.0.0.1 for loopback")
    a = ap.parse_args()

    tx = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    tx.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 1)
    tx.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_LOOP, 1)
    tx.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_IF, socket.inet_aton(a.iface))
    rx = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    rx.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    rx.bind((GROUP, PORT))
    rx.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP, socket.inet_aton(GROUP) + socket.inet_aton(a.iface))
    rx.settimeout(0.5)

    heard = set()
    end = time.time() + a.seconds
    next_send = 0
    while time.time() < end:
        if time.time() >= next_send:
            tx.sendto(sa_xml(a.lat, a.lon), (GROUP, PORT))
            tx.sendto(marker_proto(a.lat - 0.004, a.lon + 0.006), (GROUP, PORT))
            next_send = time.time() + 3
        try:
            data, src = rx.recvfrom(65535)
        except socket.timeout:
            continue
        info = decode(data)
        if info[1] in ("ANDROID-viper-peer", "peer-hostile-1"):
            continue
        if info[1] not in heard:
            heard.add(info[1])
            print("heard", src[0], *info, flush=True)
    print("done; heard", len(heard), "other sender(s)")


if __name__ == "__main__":
    main()
