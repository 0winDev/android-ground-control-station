#!/usr/bin/env python3
"""What ArduCopter gives back of the mission items it is sent (#153), the reference of `MissionComparator`'s tests.

pymavlink uploads one mission to SITL, downloads it and writes a CSV with each item's altitude and hold as sent and as
downloaded. Our own code is never used here. The file starts with the vehicle's AUTOPILOT_VERSION.

SITL only: it replaces the vehicle's mission. Run it about 20 s after SITL starts: while booting it refuses any count
with MAV_MISSION_NO_SPACE.

Usage:
  py -m pip install --user pymavlink==2.4.50
  py tools/sitl/mission_storage.py --sitl tcp:127.0.0.1:5762 --out core/domain/src/test/resources/route/storage.csv
"""

import argparse
import datetime
import math
import os

os.environ["MAVLINK20"] = "1"

from pymavlink import mavutil  # noqa: E402

# common.xml: MAV_CMD_NAV_WAYPOINT (16), MAV_FRAME_GLOBAL (0), MAV_FRAME_GLOBAL_RELATIVE_ALT (3),
# MAV_CMD_REQUEST_MESSAGE (512) and AUTOPILOT_VERSION (148, standard.xml), MAV_MISSION_ACCEPTED (0).
WAYPOINT = 16
GLOBAL = 0
RELATIVE = 3
REQUEST_MESSAGE = 512
AUTOPILOT_VERSION = 148
ACCEPTED = 0
TIMEOUT_S = 5
LATITUDE_E7, LONGITUDE_E7 = -353623715, 1491639215

ALTITUDES = ("2", "2.09", "2.1", "2.34", "2.999", "4.18", "4.2", "10", "10.019", "33.33", "64.07", "119.99", "120")
HOLDS = ("0", "0.9", "1", "1.5", "5.999", "65535")


def receive(link, *types):
    message = link.recv_match(type=list(types), blocking=True, timeout=TIMEOUT_S)
    if message is None:
        raise SystemExit(f"No {types} in {TIMEOUT_S} s")
    return message


def send_item(link, seq, altitude, hold):
    link.mav.mission_item_int_send(
        link.target_system, 1, seq, RELATIVE if seq else GLOBAL, WAYPOINT, 0, 1, hold, 0, 0, math.nan,
        LATITUDE_E7, LONGITUDE_E7, altitude, 0)


def upload(link, items):
    link.mav.mission_count_send(link.target_system, 1, len(items), 0)
    while True:
        message = receive(link, "MISSION_REQUEST", "MISSION_REQUEST_INT", "MISSION_ACK")
        if message.get_type() == "MISSION_ACK":
            if message.type != ACCEPTED:
                raise SystemExit(f"Upload refused: {message}")
            return
        send_item(link, message.seq, *items[message.seq])


def download(link, seq):
    link.mav.mission_request_int_send(link.target_system, 1, seq, 0)
    while True:
        item = receive(link, "MISSION_ITEM_INT")
        if item.seq == seq:
            return item


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--sitl", default="tcp:127.0.0.1:5762")
    parser.add_argument("--out", required=True)
    args = parser.parse_args()
    link = mavutil.mavlink_connection(args.sitl, source_system=255, source_component=190)
    link.wait_heartbeat(timeout=30)
    link.mav.command_long_send(link.target_system, 1, REQUEST_MESSAGE, 0, AUTOPILOT_VERSION, 0, 0, 0, 0, 0, 0)
    version = receive(link, "AUTOPILOT_VERSION")
    number = ".".join(str(version.flight_sw_version >> shift & 0xFF) for shift in (24, 16, 8))
    git = bytes(version.flight_custom_version).decode("ascii", "replace")
    rows = [(altitude, "0") for altitude in ALTITUDES] + [("10", hold) for hold in HOLDS]
    upload(link, [(0.0, 0.0)] + [(float(altitude), float(hold)) for altitude, hold in rows])
    with open(args.out, "w", encoding="utf-8", newline="\n") as out:
        out.write(f"# ArduCopter {number} git {git}, SITL, {datetime.date.today()}, tools/sitl/mission_storage.py\n")
        out.write("sent_altitude,sent_hold,read_altitude,read_hold\n")
        for seq, (altitude, hold) in enumerate(rows, start=1):
            item = download(link, seq)
            same = (item.frame, item.command, item.x, item.y) == (RELATIVE, WAYPOINT, LATITUDE_E7, LONGITUDE_E7)
            if not same:
                raise SystemExit(f"Not the item sent: {item}")
            out.write(f"{altitude},{hold},{item.z!r},{item.param1!r}\n")


if __name__ == "__main__":
    main()
