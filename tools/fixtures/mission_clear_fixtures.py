#!/usr/bin/env python3
"""MISSION_CLEAR_ALL fixtures for :core:mavlink (#165), from QGroundControl's Plan > File > Vehicle > Clear through the
SITL relay.

Offline tool, like mission_fixtures.py, whose helpers it reuses: pymavlink is the reference decoder that provides the
expected values; our own codec is never used here. MISSION_CLEAR_ALL is the same in pymavlink 2.4.50's common.xml and
on mavlink/mavlink master (`mission_type` an extension, CRC_EXTRA 232), so no master dialect is needed.

Input: the relay's two logs of one session (tools/sitl/sitl_relay.py --tlog <prefix>), <prefix>.up.tlog with what
QGroundControl sent and <prefix>.down.tlog with what the vehicle sent.

Writes:

  <out>/mission/clear-session.tlog          every record of both logs holding a MISSION_CLEAR_ALL or MISSION_ACK
                                            between --from and --to, copied byte for byte, in timestamp order
  <out>/mission/clear-session.tsv           those frames as pymavlink decodes them, in order
  <out>/mission/<name>.bin                  real frames of that session (not derived), see REAL below
  <out>/derived/mission-clear-all-fields.bin  a real frame re-packed by pymavlink with every field distinct

Usage:
  py -m pip install --user pymavlink==2.4.50
  py tools/fixtures/mission_clear_fixtures.py <prefix> --from <unix s> --to <unix s>
      [--out core/mavlink/src/test/resources]
"""

import argparse
import struct
from pathlib import Path

from pymavlink.dialects.v20 import common

from mission_fixtures import GCS, OTHER_TARGET, START_MARKER, VEHICLE, decode, fields_text, records, with_message_fields

CLEAR_TYPES = {"MISSION_CLEAR_ALL", "MISSION_ACK"}

# name -> (sender, message type, predicate): the first frame of the session that matches.
REAL = {
    "clear-all": (GCS, "MISSION_CLEAR_ALL", lambda m: m.mission_type == common.MAV_MISSION_TYPE_MISSION),
    "clear-all-fence": (GCS, "MISSION_CLEAR_ALL", lambda m: m.mission_type == common.MAV_MISSION_TYPE_FENCE),
    "clear-all-rally": (GCS, "MISSION_CLEAR_ALL", lambda m: m.mission_type == common.MAV_MISSION_TYPE_RALLY),
    "ack-clear-accepted": (VEHICLE, "MISSION_ACK", lambda m: m.mission_type == common.MAV_MISSION_TYPE_MISSION),
}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("prefix")
    parser.add_argument("--from", dest="start", type=float, required=True, help="unix seconds")
    parser.add_argument("--to", dest="end", type=float, required=True, help="unix seconds")
    parser.add_argument("--out", type=Path, default=Path("core/mavlink/src/test/resources"))
    args = parser.parse_args()

    session = []
    for suffix in ("up", "down"):
        for stamp, frame, msg in records(Path(f"{args.prefix}.{suffix}.tlog")):
            if frame[0] == START_MARKER and msg.get_type() in CLEAR_TYPES and args.start <= stamp / 1e6 <= args.end:
                session.append((stamp, frame, msg))
    session.sort(key=lambda record: record[0])

    mission_dir = args.out / "mission"
    derived_dir = args.out / "derived"
    mission_dir.mkdir(parents=True, exist_ok=True)
    derived_dir.mkdir(parents=True, exist_ok=True)
    (mission_dir / "clear-session.tlog").write_bytes(b"".join(struct.pack(">Q", s) + f for s, f, _ in session))
    with open(mission_dir / "clear-session.tsv", "w", encoding="utf-8", newline="\n") as table:
        table.write("sender\tseq\tLEN\tmessage\tfields\n")
        for _, frame, msg in session:
            values = ", ".join(f"{name}={getattr(msg, name)}" for name in msg.get_fieldnames())
            sender = f"{msg.get_srcSystem()}/{msg.get_srcComponent()}"
            table.write(f"{sender}\t{frame[4]}\t{frame[1]}\t{msg.get_type()}\t{values}\n")

    real = {}
    for name, (sender, message_type, matches) in REAL.items():
        real[name] = next(
            f for _, f, m in session
            if (m.get_srcSystem(), m.get_srcComponent()) == sender and m.get_type() == message_type and matches(m)
        )

    outputs = {mission_dir / f"{name}.bin": frame for name, frame in real.items()}
    # QGroundControl's frames all target 1/1: target 2/3 and mission_type 1, every field distinct, so a swap shows.
    outputs[derived_dir / "mission-clear-all-fields.bin"] = with_message_fields(
        real["clear-all"], **OTHER_TARGET, mission_type=common.MAV_MISSION_TYPE_FENCE,
    )

    for path, frame in outputs.items():
        decode(frame)
        path.write_bytes(frame)
        print(f"{path.relative_to(args.out).as_posix()}: seq {frame[4]}, {fields_text(frame)}")
        print(f"  {frame.hex(' ')}")
    print()
    counts = {}
    for _, frame, msg in session:
        key = f"{msg.get_srcSystem()}/{msg.get_srcComponent()} {msg.get_type()} LEN {frame[1]}"
        counts[key] = counts.get(key, 0) + 1
    print(f"session: {len(session)} records, {counts}")


if __name__ == "__main__":
    main()
