#!/usr/bin/env python3
"""Sends captured CoT packets back onto the mesh SA group exactly as they were recorded.

Use it to show a TAK client the same items a real ATAK sent (the .bin files cot_capture.py writes, or
core/src/test/resources/atak56/), for example after restarting TAS II, without driving the phone again.

    python3 tools/interop/replay.py --iface 10.0.0.14 core/src/test/resources/atak56/*.bin
"""
import argparse
import socket
import time

GROUP, PORT = "239.2.3.1", 6969


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("files", nargs="+")
    ap.add_argument("--iface", default="0.0.0.0", help="local address of the interface to send from")
    ap.add_argument("--gap", type=float, default=0.15, help="seconds between packets")
    args = ap.parse_args()
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    s.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 1)
    s.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_IF, socket.inet_aton(args.iface))
    for name in args.files:
        with open(name, "rb") as f:
            data = f.read()
        s.sendto(data, (GROUP, PORT))
        print(f"sent {name} ({len(data)} B)")
        time.sleep(args.gap)


if __name__ == "__main__":
    main()
