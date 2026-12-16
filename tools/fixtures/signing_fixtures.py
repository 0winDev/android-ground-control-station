#!/usr/bin/env python3
"""Signature fixtures for :core:mavlink (#206), from a SITL session signed with the public test key 00 01 02 .. 1f.

Offline tool: pymavlink signs and is the reference that provides the expected results; our own codec is never used.

Input: a .tlog of what the vehicle sent on one SITL TCP channel (8-byte big-endian µs timestamp + frame per record),
with a reboot in it and the signed HEARTBEATs of a simulated ground station on another channel, forwarded by the
vehicle.

Writes:

  <out>/signing/session.tlog    the session's MAVLink 2 frames, byte for byte
  <out>/signing/session.tsv     one line per frame: system, component, message ID, link ID, signing timestamp and
                                whether pymavlink accepts it, its clock set to the frame's arrival
  <out>/signing/frames.tsv      name and bytes of frames signed by pymavlink, one per rule, see frames()

Usage:
  py -m pip install --user pymavlink==2.4.50
  py tools/fixtures/signing_fixtures.py <capture.tlog> [--out core/mavlink/src/test/resources]
"""

import argparse
import io
import struct
from pathlib import Path

from pymavlink.dialects.v20 import ardupilotmega

TEST_KEY = bytes(range(32))
OTHER_KEY = bytes(range(1, 33))
# 2015-01-01 GMT in Unix seconds, the signing epoch (message_signing.html, Timestamp Handling).
SIGNING_EPOCH = 1_420_070_400
SIGNATURE_BLOCK = 13
# 2^47 and more, each byte distinct: a signed, swapped or cut read shows.
NOW = 0x89ABCDEF0123
MINUTE = 6_000_000


def records(path: Path):
    data = path.read_bytes()
    at = 0
    while at < len(data):
        (micros,) = struct.unpack_from(">Q", data, at)
        frame = data[at + 8:]
        assert frame[0] == 0xFD, f"not a MAVLink 2 frame at byte {at}"
        length = 12 + frame[1] + (SIGNATURE_BLOCK if frame[2] & 1 else 0)
        assert len(frame) >= length, f"a record cut short at byte {at}"
        yield micros, frame[:length]
        at += 8 + length


def accepts(judge, frame: bytes) -> bool:
    if int.from_bytes(frame[7:10], "little") not in ardupilotmega.mavlink_map:
        # pymavlink 2.4.50 hands out an unknown message ID before it checks any signature.
        return bool(frame[2] & 1) and judge.check_signature(bytearray(frame), frame[5], frame[6])
    messages = judge.parse_buffer(frame) or []
    return len(messages) == 1 and messages[0].get_type() != "BAD_DATA"


def new_judge(clock: int):
    judge = ardupilotmega.MAVLink(io.BytesIO())
    judge.robust_parsing = True
    judge.signing.secret_key = TEST_KEY
    judge.signing.timestamp = clock
    return judge


def session_table(session) -> str:
    judge = new_judge(0)
    lines = []
    for micros, frame in session:
        arrival = micros // 10 - SIGNING_EPOCH * 100_000
        judge.signing.timestamp = max(judge.signing.timestamp, arrival)
        signed = frame[2] & 1
        link = frame[-13] if signed else "-"
        timestamp = int.from_bytes(frame[-12:-6], "little") if signed else "-"
        message_id = int.from_bytes(frame[7:10], "little")
        verdict = "accepted" if accepts(judge, frame) else "rejected"
        lines.append(f"{frame[5]}\t{frame[6]}\t{message_id}\t{link}\t{timestamp}\t{verdict}")
    return "\n".join(lines) + "\n"


def signed(timestamp: int, system=1, component=1, link=0, key=TEST_KEY, sign=True) -> bytes:
    """The HEARTBEAT of heartbeat/disarmed-stabilize.bin, signed by pymavlink."""
    mav = ardupilotmega.MAVLink(io.BytesIO(), srcSystem=system, srcComponent=component)
    mav.seq = 59
    mav.signing.secret_key = key if sign else None
    mav.signing.sign_outgoing = sign
    mav.signing.link_id = link
    mav.signing.timestamp = timestamp
    frame = bytes(ardupilotmega.MAVLink_heartbeat_message(2, 3, 81, 0, 3, 3).pack(mav))
    assert len(frame) == 21 + (SIGNATURE_BLOCK if sign else 0)
    if sign:
        assert int.from_bytes(frame[-12:-6], "little") == timestamp
        assert accepts(new_judge(timestamp), frame) == (key == TEST_KEY)
    return frame


def frames() -> dict:
    table = {
        "now": signed(NOW),
        "now-plus-1": signed(NOW + 1),
        "now-minus-1": signed(NOW - 1),
        "minute-behind": signed(NOW - MINUTE),
        "over-minute-behind": signed(NOW - MINUTE - 1),
        "over-minute-behind-other-link": signed(NOW - MINUTE - 1, link=1),
        "other-system": signed(NOW - 1, system=2),
        "other-component": signed(NOW - 1, component=2),
        "other-link": signed(NOW - 1, link=1),
        "other-key": signed(NOW, key=OTHER_KEY),
        "other-key-ahead": signed(NOW + 1, key=OTHER_KEY),
        "unsigned": signed(NOW, sign=False),
    }
    for link in range(1, 18):
        table[f"link-{link}"] = signed(NOW, link=link)
    return table


def write(path: Path, data: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    print(f"{path} {len(data)} bytes")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("capture", type=Path)
    parser.add_argument("--out", type=Path, default=Path("core/mavlink/src/test/resources"))
    args = parser.parse_args()
    session = list(records(args.capture))
    write(args.out / "signing/session.tlog", b"".join(struct.pack(">Q", t) + f for t, f in session))
    write(args.out / "signing/session.tsv", session_table(session).encode())
    table = "".join(f"{name}\t{frame.hex()}\n" for name, frame in frames().items())
    write(args.out / "signing/frames.tsv", table.encode())


if __name__ == "__main__":
    main()
