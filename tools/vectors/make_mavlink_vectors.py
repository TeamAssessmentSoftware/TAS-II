#!/usr/bin/env python3
"""Writes MAVLink frames and their decoded fields from pymavlink for the UAS plugin's tests."""
import json
import pathlib

from pymavlink.dialects.v10 import common as v1
from pymavlink.dialects.v20 import common as v2

OUT = pathlib.Path(__file__).resolve().parents[2] / "plugins/uas/src/test/resources/vectors/mavlink.json"


def messages(m):
    """One of each message the plugin reads, with values that exercise signs, scales and limits."""
    return [
        ("HEARTBEAT", m.MAVLink_heartbeat_message(type=2, autopilot=3, base_mode=0x81 | 0x10, custom_mode=5,
                                                  system_status=4, mavlink_version=3)),
        ("SYS_STATUS", m.MAVLink_sys_status_message(1, 2, 3, 250, 15872, 1234, 0, 0, 0, 0, 0, 0, 87)),
        ("GPS_RAW_INT", m.MAVLink_gps_raw_int_message(1234567890, 3, 388895000, -770353000, 25400, 120, 180, 1550,
                                                      27000, 14)),
        ("ATTITUDE", m.MAVLink_attitude_message(5000, 0.1, -0.2, 3.0, 0.0, 0.0, 0.01)),
        ("GLOBAL_POSITION_INT", m.MAVLink_global_position_int_message(60000, 388895123, -770352987, 120450,
                                                                      95200, -310, 450, -25, 27315)),
        ("GLOBAL_POSITION_INT", m.MAVLink_global_position_int_message(61000, -338568000, 1512153000, -5000, 0, 0,
                                                                      0, 0, 65535)),
        ("VFR_HUD", m.MAVLink_vfr_hud_message(12.5, 11.75, 120.45, -0.5, 273, 55)),
    ]


def fields(name, msg):
    keep = {k: getattr(msg, k) for k in msg.get_fieldnames()}
    return {k: (round(v, 6) if isinstance(v, float) else v) for k, v in keep.items()}


def frames():
    out = []
    for version, module in (("v1", v1), ("v2", v2)):
        mav = module.MAVLink(None, srcSystem=7, srcComponent=1)
        for i, (name, msg) in enumerate(messages(module)):
            mav.seq = i
            data = msg.pack(mav)
            out.append({"version": version, "name": name, "id": msg.get_msgId(), "system": 7, "component": 1,
                        "hex": data.hex(), "fields": fields(name, msg)})
    # GPS_RAW_INT with the v2 extension that carries the height above the ellipsoid.
    mav = v2.MAVLink(None, srcSystem=7, srcComponent=1)
    ext = v2.MAVLink_gps_raw_int_message(1234567890, 3, 388895000, -770353000, 25400, 120, 180, 1550, 27000, 14,
                                         alt_ellipsoid=-7400, h_acc=900, v_acc=1500, vel_acc=200, hdg_acc=50000,
                                         yaw=0)
    data = ext.pack(mav)
    out.append({"version": "v2", "name": "GPS_RAW_INT", "id": ext.get_msgId(), "system": 7, "component": 1,
                "hex": data.hex(), "fields": fields("GPS_RAW_INT", ext)})
    return out


def main():
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps({"source": "pymavlink common dialect", "frames": frames()}, indent=1) + "\n")
    print(f"wrote {OUT}")


if __name__ == "__main__":
    main()
