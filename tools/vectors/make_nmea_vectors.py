#!/usr/bin/env python3
"""Generates NMEA test vectors decoded by pynmea2."""
import json
import math
import pathlib
import random

import pynmea2

OUT = pathlib.Path(__file__).resolve().parents[2] / "core/src/test/resources/vectors/nmea.json"
TALKERS = ["GP", "GN", "GL", "GA", "GB"]


def checksum(body):
    c = 0
    for ch in body:
        c ^= ord(ch)
    return f"{c:02X}"


def sentence(body, good=True):
    sum_ = checksum(body)
    if not good:
        sum_ = f"{(int(sum_, 16) + 1) % 256:02X}"
    return f"${body}*{sum_}"


def lat_field(lat):
    d = int(abs(lat))
    return f"{d:02d}{(abs(lat) - d) * 60:07.4f}", "N" if lat >= 0 else "S"


def lon_field(lon):
    d = int(abs(lon))
    return f"{d:03d}{(abs(lon) - d) * 60:07.4f}", "E" if lon >= 0 else "W"


def opt(v, fmt):
    return "" if v is None else format(v, fmt)


def num(v):
    return None if v in (None, "") else float(v)


def decode(s):
    try:
        m = pynmea2.parse(s, check=True)
    except (pynmea2.ParseError, pynmea2.ChecksumError, ValueError):
        return {"sentence": s, "valid": False}
    out = {"sentence": s, "valid": True, "type": m.sentence_type}
    if m.sentence_type == "GGA":
        out.update(time=m.timestamp.isoformat() if m.timestamp else None, quality=int(m.gps_qual or 0),
                   satellites=int(m.num_sats) if m.num_sats else None, hdop=num(m.horizontal_dil),
                   altitude=num(m.altitude), separation=num(m.geo_sep))
        if m.lat:
            out.update(lat=m.latitude, lon=m.longitude)
    elif m.sentence_type == "RMC":
        out.update(time=m.timestamp.isoformat() if m.timestamp else None, status=m.status,
                   speedKnots=num(m.spd_over_grnd), course=num(m.true_course),
                   date=m.datestamp.isoformat() if m.datestamp else None)
        if m.lat:
            out.update(lat=m.latitude, lon=m.longitude)
    elif m.sentence_type == "GST":
        out.update(latError=num(m.std_dev_latitude), lonError=num(m.std_dev_longitude),
                   altError=num(m.std_dev_altitude))
    elif m.sentence_type == "GSA":
        out.update(fixType=int(m.mode_fix_type), pdop=num(m.pdop), hdop=num(m.hdop), vdop=num(m.vdop))
    elif m.sentence_type == "VTG":
        out.update(course=num(m.true_track), speedKnots=num(m.spd_over_grnd_kts), speedKmh=num(m.spd_over_grnd_kmph))
    return out


def main():
    rnd = random.Random(20261128)
    cases = []
    for i in range(120):
        t = rnd.choice(TALKERS)
        lat, lon = rnd.uniform(-89, 89), rnd.uniform(-179.9, 179.9)
        hms = f"{rnd.randrange(24):02d}{rnd.randrange(60):02d}{rnd.randrange(60):02d}.{rnd.randrange(100):02d}"
        la, ns = lat_field(lat)
        lo, ew = lon_field(lon)
        q = rnd.choice([1, 1, 2, 4, 5])
        alt, sep = rnd.uniform(-50, 4500), rnd.uniform(-60, 60)
        cases.append(sentence(f"{t}GGA,{hms},{la},{ns},{lo},{ew},{q},{rnd.randrange(4, 30):02d},"
                              f"{rnd.uniform(0.5, 9):.1f},{alt:.1f},M,{sep:.1f},M,,"))
        spd, crs = rnd.uniform(0, 80), rnd.uniform(0, 359.9)
        date = f"{rnd.randrange(1, 29):02d}{rnd.randrange(1, 13):02d}{rnd.randrange(0, 99):02d}"
        cases.append(sentence(f"{t}RMC,{hms},A,{la},{ns},{lo},{ew},{spd:.2f},{crs:.2f},{date},,,A"))
        if i % 3 == 0:
            cases.append(sentence(f"{t}GST,{hms},1.2,{rnd.uniform(0.5, 9):.1f},{rnd.uniform(0.5, 9):.1f},"
                                  f"{rnd.uniform(0, 180):.1f},{rnd.uniform(0.3, 20):.2f},{rnd.uniform(0.3, 20):.2f},"
                                  f"{rnd.uniform(0.5, 30):.2f}"))
            cases.append(sentence(f"{t}GSA,A,{rnd.choice([2, 3])},04,05,,09,12,,,24,,,,,{rnd.uniform(1, 9):.1f},"
                                  f"{rnd.uniform(0.6, 5):.1f},{rnd.uniform(0.8, 7):.1f}"))
            cases.append(sentence(f"{t}VTG,{crs:.1f},T,,M,{spd:.2f},N,{spd * 1.852:.2f},K,A"))
    # Receivers without a fix, empty fields, damaged sentences and the equator and prime meridian.
    cases += [
        sentence("GPGGA,120000.00,,,,,0,00,99.99,,,,,,"),
        sentence("GNRMC,120000.00,V,,,,,,,281126,,,N"),
        sentence("GPGGA,000001.00,0000.0000,N,00000.0000,E,1,05,1.0,0.0,M,0.0,M,,"),
        sentence("GPRMC,235959.99,A,0000.0001,S,17959.9999,W,0.00,,281126,,,A"),
        sentence("GPGGA,101010.00,4807.0380,N,01131.0000,E,1,08,0.9,545.4,M,46.9,M,,", good=False),
        "$GPGGA,101010.00,4807.0380,N,01131.0000,E,1,08,0.9,545.4,M,46.9,M,,*4",
        "GPGGA,101010.00,4807.0380,N,01131.0000,E,1,08,0.9,545.4,M,46.9,M,,",
    ]
    vectors = [decode(s) for s in cases]
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps({"generator": f"pynmea2 {pynmea2.__version__}", "vectors": vectors}, indent=1) + "\n")
    print(f"{len(vectors)} vectors, {sum(v['valid'] for v in vectors)} valid, written to {OUT}")


if __name__ == "__main__":
    main()
