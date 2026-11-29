#!/usr/bin/env python3
"""Flies a pretend ArduPilot quadcopter in a circle and sends its MAVLink telemetry over UDP, for testing the UAS plugin."""
import argparse
import math
import os
import time

# MAVLink 2, which carries the GPS height above the ellipsoid; pymavlink reads this before loading its dialect.
os.environ.setdefault("MAVLINK20", "1")
from pymavlink import mavutil  # noqa: E402


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--to", default="udpout:127.0.0.1:14550", help="pymavlink connection string to send to")
    ap.add_argument("--lat", type=float, default=38.8895)
    ap.add_argument("--lon", type=float, default=-77.0353)
    ap.add_argument("--radius", type=float, default=400.0, help="circle radius in meters")
    ap.add_argument("--seconds", type=float, default=120.0)
    ap.add_argument("--system", type=int, default=1)
    args = ap.parse_args()

    link = mavutil.mavlink_connection(args.to, source_system=args.system, source_component=1)
    start = time.time()
    tick = 0
    while time.time() - start < args.seconds:
        t = time.time() - start
        angle = t * 2 * math.pi / 90.0
        north = args.radius * math.cos(angle)
        east = args.radius * math.sin(angle)
        lat = args.lat + north / 111_320.0
        lon = args.lon + east / (111_320.0 * math.cos(math.radians(args.lat)))
        speed = 2 * math.pi * args.radius / 90.0
        heading = (math.degrees(angle) + 90) % 360
        vn = -speed * math.sin(angle)
        ve = speed * math.cos(angle)
        if tick % 5 == 0:
            link.mav.heartbeat_send(2, 3, 0x81 | 0x10, 5, 4)
            link.mav.sys_status_send(1, 1, 1, 300, 15900, 1200, max(5, 95 - int(t / 10)), 0, 0, 0, 0, 0, 0)
            link.mav.gps_raw_int_send(int(t * 1e6), 3, int(lat * 1e7), int(lon * 1e7), 120_000, 90, 140,
                                      int(speed * 100), int(heading * 100), 16, alt_ellipsoid=87_200)
        link.mav.global_position_int_send(int(t * 1000), int(lat * 1e7), int(lon * 1e7), 120_000, 100_000,
                                          int(vn * 100), int(ve * 100), 0, int(heading * 100))
        link.mav.vfr_hud_send(airspeed=speed, groundspeed=speed, heading=int(heading), throttle=45, alt=120.0, climb=0.0)
        tick += 1
        time.sleep(0.2)


if __name__ == "__main__":
    main()
