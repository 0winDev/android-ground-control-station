#!/usr/bin/env python3
"""The COMMAND_LONG that starts a route (#155), as pymavlink packs it: the reference the app's frame is compared with.

Offline tool: pymavlink is the reference encoder; our own codec is never used here. MAV_CMD_MISSION_START is 300 in
common.xml, whose param1 (first item) and param2 (last item) stay 0: ArduCopter answers any other value DENIED
(ArduCopter/GCS_MAVLink_Copter.cpp). COMMAND_LONG is the same in pymavlink 2.4.50's common.xml and on master.

Writes <out>/derived/mission-start.bin: sequence 0, from this GCS (255/190) to the autopilot of system 1 (1/1),
confirmation 0, every param 0.

Usage:
  py -m pip install --user pymavlink==2.4.50
  py tools/fixtures/mission_start_fixture.py [--out data/vehicle/src/test/resources]
"""

import argparse
from pathlib import Path

from pymavlink.dialects.v20 import common

MAV_CMD_MISSION_START = 300
GCS_SYSTEM, GCS_COMPONENT = 255, 190
TARGET_SYSTEM, TARGET_COMPONENT = 1, 1


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--out", type=Path, default=Path("data/vehicle/src/test/resources"))
    args = parser.parse_args()

    assert common.MAV_CMD_MISSION_START == MAV_CMD_MISSION_START
    mav = common.MAVLink(None, srcSystem=GCS_SYSTEM, srcComponent=GCS_COMPONENT)
    message = common.MAVLink_command_long_message(
        TARGET_SYSTEM, TARGET_COMPONENT, MAV_CMD_MISSION_START, 0, 0, 0, 0, 0, 0, 0, 0
    )
    frame = bytes(message.pack(mav))

    decoded = common.MAVLink(None).parse_char(frame)
    print(frame.hex(" "))
    print(decoded)

    path = args.out / "derived" / "mission-start.bin"
    path.write_bytes(frame)
    print(f"wrote {path}")


if __name__ == "__main__":
    main()
