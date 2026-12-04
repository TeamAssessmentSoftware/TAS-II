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
        ("SYS_STATUS", m.MAVLink_sys_status_message(onboard_control_sensors_present=1, onboard_control_sensors_enabled=2,
                                                    onboard_control_sensors_health=3, load=250, voltage_battery=15872,
                                                    current_battery=1234, battery_remaining=87, drop_rate_comm=0,
                                                    errors_comm=0, errors_count1=0, errors_count2=0, errors_count3=0,
                                                    errors_count4=0)),
        ("GPS_RAW_INT", m.MAVLink_gps_raw_int_message(time_usec=1234567890, fix_type=3, lat=388895000, lon=-770353000,
                                                      alt=25400, eph=120, epv=180, vel=1550, cog=27000,
                                                      satellites_visible=14)),
        ("ATTITUDE", m.MAVLink_attitude_message(time_boot_ms=5000, roll=0.1, pitch=-0.2, yaw=3.0, rollspeed=0.0,
                                                pitchspeed=0.0, yawspeed=0.01)),
        ("GLOBAL_POSITION_INT", m.MAVLink_global_position_int_message(time_boot_ms=60000, lat=388895123,
                                                                      lon=-770352987, alt=120450, relative_alt=95200,
                                                                      vx=-310, vy=450, vz=-25, hdg=27315)),
        ("GLOBAL_POSITION_INT", m.MAVLink_global_position_int_message(time_boot_ms=61000, lat=-338568000,
                                                                      lon=1512153000, alt=-5000, relative_alt=0, vx=0,
                                                                      vy=0, vz=0, hdg=65535)),
        ("VFR_HUD", m.MAVLink_vfr_hud_message(airspeed=12.5, groundspeed=11.75, heading=273, throttle=55, alt=120.45,
                                              climb=-0.5)),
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
    ext = v2.MAVLink_gps_raw_int_message(time_usec=1234567890, fix_type=3, lat=388895000, lon=-770353000, alt=25400,
                                         eph=120, epv=180, vel=1550, cog=27000, satellites_visible=14,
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
