#!/usr/bin/env python3
"""Records every CoT message other TAK clients put on the local network, for interop fixtures.

Joins the mesh SA group (239.2.3.1:6969) and the chat group (224.10.10.1:17012) and, with --tcp, takes
direct sends on a TCP port the way ATAK's own 4242 listener does. Each message is saved as it arrived
(<n>-<type>.bin) and in readable form (<n>-<type>.xml for XML senders, <n>-<type>.txt with the protobuf
fields decoded by Google's library from the official takproto files). A line per message goes to stdout.

    python3 -m venv .venv && .venv/bin/pip install grpcio-tools
    .venv/bin/python -m grpc_tools.protoc -I <atak-civ>/takproto --python_out=<out> <atak-civ>/takproto/*.proto
    PYTHONPATH=<out> .venv/bin/python tools/interop/cot_capture.py --out <dir> [--iface 10.0.0.14] [--tcp 4242 --listen 10.0.0.14]
"""
import argparse
import os
import re
import selectors
import socket
import struct
import time

from google.protobuf import text_format

import takmessage_pb2

GROUPS = [("239.2.3.1", 6969), ("224.10.10.1", 17012)]


def describe(data):
    """Returns (cot type, uid, readable text, extension) for one mesh packet or stream message."""
    if data[:1] == b"<" or data.lstrip()[:1] == b"<":
        text = data.decode("utf-8", "replace")
        kind = re.search(r'\btype="([^"]*)"', text)
        uid = re.search(r'\buid="([^"]*)"', text)
        return (kind.group(1) if kind else "?"), (uid.group(1) if uid else "?"), text, "xml"
    if len(data) > 3 and data[0] == 0xBF and data[2] == 0xBF:
        msg = takmessage_pb2.TakMessage()
        msg.ParseFromString(data[3:])
        ev = msg.cotEvent
        return ev.type, ev.uid, text_format.MessageToString(msg, as_utf8=True), "txt"
    return "?", "?", data.hex(), "hex"


def save(out, n, source, data):
    kind, uid, readable, ext = describe(data)
    base = os.path.join(out, f"{n:04d}-{re.sub(r'[^A-Za-z0-9._-]', '_', kind)}")
    with open(base + ".bin", "wb") as f:
        f.write(data)
    with open(base + "." + ext, "w", encoding="utf-8") as f:
        f.write(readable)
    print(f"{time.strftime('%H:%M:%S')} #{n} {source} {kind} {uid} {len(data)}B", flush=True)


def split_stream(buf):
    """Pulls whole messages off a TCP stream: XML events end with </event>; protobuf ones are 0xBF
    followed by a varint length, as ATAK's TCP sender writes them."""
    out = []
    while buf:
        if buf[:1] == b"\xbf":
            size, shift, i = 0, 0, 1
            while i < len(buf):
                b = buf[i]
                size |= (b & 0x7F) << shift
                i += 1
                if not b & 0x80:
                    break
                shift += 7
            else:
                break
            if len(buf) < i + size:
                break
            out.append(b"\xbf\x01\xbf" + buf[i:i + size])
            buf = buf[i + size:]
            continue
        end = buf.find(b"</event>")
        if end < 0:
            break
        out.append(buf[:end + 8].strip())
        buf = buf[end + 8:]
    return out, buf


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", required=True)
    ap.add_argument("--iface", default="0.0.0.0", help="local address of the interface to join on")
    ap.add_argument("--tcp", type=int, default=0, help="also accept direct TCP sends on this port")
    ap.add_argument("--listen", default="127.0.0.1",
                    help="address the TCP port listens on; your LAN address lets phones reach it")
    ap.add_argument("--seconds", type=float, default=0, help="stop after this long (0 runs until killed)")
    args = ap.parse_args()
    os.makedirs(args.out, exist_ok=True)

    sel = selectors.DefaultSelector()
    for group, port in GROUPS:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        # bound to the group itself, so only that group's traffic arrives
        s.bind((group, port))
        s.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP,
                     struct.pack("4s4s", socket.inet_aton(group), socket.inet_aton(args.iface)))
        sel.register(s, selectors.EVENT_READ, ("udp", f"{group}:{port}"))
    if args.tcp:
        srv = socket.socket()
        srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        srv.bind((args.listen, args.tcp))
        srv.listen()
        sel.register(srv, selectors.EVENT_READ, ("accept", None))

    n = 0
    buffers = {}
    end = time.time() + args.seconds if args.seconds else None
    while end is None or time.time() < end:
        for key, _ in sel.select(timeout=1):
            kind, label = key.data
            sock = key.fileobj
            if kind == "udp":
                data, sender = sock.recvfrom(65535)
                n += 1
                save(args.out, n, f"{label}<-{sender[0]}", data)
            elif kind == "accept":
                conn, peer = sock.accept()
                buffers[conn] = b""
                sel.register(conn, selectors.EVENT_READ, ("tcp", f"tcp<-{peer[0]}"))
            else:
                chunk = sock.recv(65535)
                if not chunk:
                    sel.unregister(sock)
                    sock.close()
                    buffers.pop(sock, None)
                    continue
                messages, buffers[sock] = split_stream(buffers[sock] + chunk)
                for m in messages:
                    n += 1
                    save(args.out, n, label, m)


if __name__ == "__main__":
    main()
