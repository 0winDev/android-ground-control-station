#!/usr/bin/env python3
"""Fixtures for signing and unsigning frames in :core:mavlink (#207, #208), with the public test key 00 01 02 .. 1f.

Offline tool: pymavlink signs, recomputes the checksums and checks the results; our own codec is never used.

Input: the <prefix>.up.tlog that tools/sitl/sitl_relay.py records with --tlog: every frame the app sent, unsigned.

Writes:

  <out>/signing/outgoing.tsv            one real frame of each message the app sends: message ID, link ID, signing
                                        timestamp, the frame as sent and the same signed by pymavlink
  <out>/signing/session-unsigned.tlog   the frames of signing/session.tlog as the log keeps them: flag and signature
                                        removed, checksum recomputed with the CRC_EXTRA of pymavlink's dialect

Usage:
  py -m pip install --user pymavlink==2.4.50
  py tools/fixtures/signing_outgoing_fixtures.py <app.up.tlog> [--out core/mavlink/src/test/resources]
"""

import argparse
import io
import struct
from pathlib import Path

from pymavlink.dialects.v20 import ardupilotmega
from pymavlink.generator.mavcrc import x25crc

from signing_fixtures import SIGNATURE_BLOCK, TEST_KEY, accepts, new_judge, records, write

# HEARTBEAT, PARAM_REQUEST_READ, MISSION_REQUEST_LIST, _COUNT, _CLEAR_ALL, _ACK, _REQUEST_INT, _ITEM_INT, COMMAND_LONG.
SENT_BY_THE_APP = (0, 20, 43, 44, 45, 47, 51, 73, 76)
APP = (255, 190)
# ADR 0012's link ID, and values that show a cut, signed or swapped write: every byte distinct, 0, all 48 bits.
SIGNINGS = ((100, 0x89ABCDEF0123), (0, 0), (255, 0xFFFFFFFFFFFF))


def message_id(frame: bytes) -> int:
    return int.from_bytes(frame[7:10], "little")


def signed(frame: bytes, link: int, timestamp: int) -> bytes:
    """[frame]'s message packed again by pymavlink with the same header, signed."""
    message = ardupilotmega.MAVLink(io.BytesIO()).decode(bytearray(frame))
    mav = ardupilotmega.MAVLink(io.BytesIO(), srcSystem=frame[5], srcComponent=frame[6])
    mav.seq = frame[4]
    assert bytes(message.pack(mav)) == frame, "pymavlink does not give the app's frame back"
    mav.signing.secret_key = TEST_KEY
    mav.signing.sign_outgoing = True
    mav.signing.link_id = link
    mav.signing.timestamp = timestamp
    result = bytes(message.pack(mav))
    assert accepts(new_judge(timestamp), result)
    return result


def outgoing_table(frames) -> str:
    lines = []
    for wanted in SENT_BY_THE_APP:
        frame = next(f for f in frames if message_id(f) == wanted and (f[5], f[6]) == APP)
        for link, timestamp in SIGNINGS:
            result = signed(frame, link, timestamp)
            lines.append(f"{wanted}\t{link}\t{timestamp}\t{frame.hex()}\t{result.hex()}")
    return "\n".join(lines) + "\n"


def unsigned(frame: bytes) -> bytes:
    if not frame[2] & 1:
        return frame
    result = bytearray(frame[:-SIGNATURE_BLOCK])
    result[2] &= ~1
    crc = x25crc(result[1:-2])
    crc.accumulate(bytes([ardupilotmega.mavlink_map[message_id(frame)].crc_extra]))
    result[-2:] = struct.pack("<H", crc.crc)
    assert ardupilotmega.MAVLink(io.BytesIO()).decode(bytearray(result)).get_msgId() == message_id(frame)
    return bytes(result)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("app_log", type=Path)
    parser.add_argument("--out", type=Path, default=Path("core/mavlink/src/test/resources"))
    args = parser.parse_args()
    write(args.out / "signing/outgoing.tsv", outgoing_table([f for _, f in records(args.app_log)]).encode())
    session = records(args.out / "signing/session.tlog")
    write(
        args.out / "signing/session-unsigned.tlog",
        b"".join(struct.pack(">Q", micros) + unsigned(frame) for micros, frame in session),
    )


if __name__ == "__main__":
    main()
