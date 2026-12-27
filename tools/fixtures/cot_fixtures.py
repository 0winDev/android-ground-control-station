#!/usr/bin/env python3
"""Expected Cursor on Target events for :data:cot (#235), from the MAVLink integers and ADR 0013's table.

Offline tool: our own encoder is never used. The shape is the event ATAK-CIV 5.6.0.12 showed in #234. Each one is
validated against MITRE's schemas (https://github.com/TAK-Product-Center/atak-civ/tree/5.5.1.10/takcot/mitre), saved
in <schemas> as event.xsd, track.xsd and contact.xsd. The base schema has required `access` since May 2023: ADR 0013
leaves it out and ATAK does not need it, so that one error is expected.

Usage:
  py -m pip install --user lxml
  py tools/fixtures/cot_fixtures.py <schemas> [--out data/cot/src/test/resources/cot]
"""

import argparse
import math
from decimal import Decimal
from pathlib import Path
from xml.sax.saxutils import quoteattr

from lxml import etree

UID = "gcs-3f1c9a52-7d0e-4b7e-9a44-5b1f0c2d6e88"
# Received 0.4 s before 2026-12-24T10:00:00.250Z.
TIMES = 'time="2026-12-24T10:00:00.250Z" start="2026-12-24T09:59:59.850Z" stale="2026-12-24T10:00:02.850Z"'

# name: sysid, lat and lon (degE7), alt (mm), GPS alt and alt_ellipsoid (mm), vx, vy, vz (cm/s), callsign as written.
CASES = {
    "flying": (1, 404168000, -37038000, 700120, 699900, 751400, 300, 400, -1200, '"GCS-1"'),
    "hovering-height-unknown": (255, -353632620, 1491652370, 603000, 603000, 0, 0, 0, 0, '"GCS-255"'),
    "callsign-to-escape": (
        7, -1, 1, -1500, 2000, -30000, 20000, -9, 0, '"&lt;A&amp;B&gt; &quot;ñ&quot; &apos;x&apos; 😀"',
    ),
}


def event(sysid, lat, lon, alt, gps_alt, ellipsoid, vx, vy, vz, callsign) -> str:
    hae = f"{Decimal(alt + ellipsoid - gps_alt) / 1000:.2f}" if ellipsoid else "9999999.0"
    course = round(math.degrees(math.atan2(vy, vx)) % 360, 1) % 360
    speed = math.sqrt(vx**2 + vy**2 + vz**2) / 100
    return (
        '<?xml version="1.0" encoding="UTF-8"?>'
        f'<event version="2.0" uid="{UID}-{sysid}" type="a-f-A-M-H-Q" how="m-f" {TIMES}>'
        f'<point lat="{Decimal(lat) / 10**7:.7f}" lon="{Decimal(lon) / 10**7:.7f}" hae="{hae}" '
        'ce="9999999.0" le="9999999.0"/>'
        f'<detail><contact callsign={callsign}/><track course="{course:.1f}" speed="{speed:.2f}"/></detail></event>'
    )


def validate(text: str, schemas: Path) -> None:
    root = etree.fromstring(text.encode())
    for element, name in ((root, "event"), (root.find("detail/track"), "track"), (root.find("detail/contact"), "contact")):
        schema = etree.XMLSchema(etree.parse(schemas / f"{name}.xsd"))
        schema.validate(etree.fromstring(etree.tostring(element)))
        errors = [e.message for e in schema.error_log if "attribute 'access' is required" not in e.message]
        assert not errors, errors


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("schemas", type=Path)
    parser.add_argument("--out", type=Path, default=Path("data/cot/src/test/resources/cot"))
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    for name, case in CASES.items():
        text = event(*case)
        validate(text, args.schemas)
        (args.out / f"{name}.xml").write_bytes(f"{text}\n".encode())
        print(name, len(text.encode()), "bytes")


if __name__ == "__main__":
    main()
