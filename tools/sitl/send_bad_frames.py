#!/usr/bin/env python3
"""Sends the app each kind of frame it must reject with an active key, to check REQ-063 and REQ-066 in SITL (#214).

Each kind goes to the app's UDP port from this script's own address, a few times a second apart, and each should
show as one `LinkGate` line in logcat (`Frames rejected, <verdict>`), while the vehicle stays CONNECTED:

  unsigned          the vehicle's last HEARTBEAT, sent again without a signature             UNSIGNED
  wrong-key         the same, signed with a key that is not the run's                       BAD_SIGNATURE
  replayed          the vehicle's last signed HEARTBEAT, byte for byte                       REPLAYED
  too-old           the same HEARTBEAT signed with the key, on a new stream, 2 minutes old   TOO_OLD
  own               the app's last frame, sent back to it                                    OWN
  too-many-streams  TIMESYNCs signed with the key from 1/191, each on a new link ID          TOO_MANY_STREAMS

The captured frames come from the relay's .tlogs of the same run (sitl_relay.py --tlog). too-many-streams fills the
16 streams the app remembers (the ones before the 17th verify, and TIMESYNC is a message the app does not use), so a
new signed stream is refused after it until the app starts a new session: send it last.

Usage, with a host port redirected to the app for this script only:
  adb emu redir add udp:14562:14550
  python tools/sitl/send_bad_frames.py --port 14562 --keys <scratchpad>/run-keys.txt --key key2 --tlog relay-run
"""

import argparse
import hashlib
import socket
import time

from signing_judge import Judge, is_signed, signing_now
from pymavlink.dialects.v20 import common

VEHICLE = (1, 1)
FILLER_COMPONENT = 191
TWO_MINUTES = 2 * 60 * 100_000  # in the signing timestamp's 10 us units
MAX_STREAMS = 16  # MAVLINK_MAX_SIGNING_STREAMS, mavlink_types.h
HEARTBEAT_ID = 0
KINDS = ("unsigned", "wrong-key", "replayed", "too-old", "own", "too-many-streams")


def frames(path: str):
    """The frames of a relay .tlog: 8-byte big-endian time, then one MAVLink 2 frame."""
    data = open(path, "rb").read()
    i = 0
    while i + 10 < len(data) and data[i + 8] in (0xFD, 0xFE):
        frame = data[i + 8:]
        if frame[0] == 0xFE:
            i += 8 + 8 + frame[1]
            continue
        length = 12 + frame[1] + (13 if frame[2] & 1 else 0)
        yield frame[:length]
        i += 8 + length


def last_vehicle_heartbeat(path: str) -> bytes:
    found = [
        f for f in frames(path)
        if is_signed(f) and (f[5], f[6]) == VEHICLE and int.from_bytes(f[7:10], "little") == HEARTBEAT_ID
    ]
    return found[-1]


def sender(key: bytes = None, link_id: int = 0, timestamp: int = None, component: int = VEHICLE[1]):
    mav = common.MAVLink(None, srcSystem=VEHICLE[0], srcComponent=component)
    if key is not None:
        mav.signing.secret_key = key
        mav.signing.sign_outgoing = True
        mav.signing.link_id = link_id
        mav.signing.timestamp = timestamp if timestamp is not None else signing_now()
    return mav


def build(kind: str, args, judge: Judge) -> list:
    captured = last_vehicle_heartbeat(f"{args.tlog}.down.tlog")
    heartbeat = common.MAVLink(None).parse_buffer(captured)[0]
    # The vehicle's signing clock can run a minute or more ahead of this one (#206): time new streams by its own.
    vehicle_now = int.from_bytes(captured[-12:-6], "little")
    key = judge.keys[args.key]
    if kind == "unsigned":
        return [heartbeat.pack(sender())]
    if kind == "wrong-key":
        return [heartbeat.pack(sender(hashlib.sha256(b"not the run's key").digest(), link_id=3))]
    if kind == "replayed":
        return [captured]
    if kind == "too-old":
        return [heartbeat.pack(sender(key, link_id=200, timestamp=vehicle_now - TWO_MINUTES))]
    if kind == "own":
        return [list(frames(f"{args.tlog}.up.tlog"))[-1]]
    return [
        common.MAVLink_timesync_message(0, signing_now()).pack(
            sender(key, link_id=link_id, timestamp=vehicle_now + 1, component=FILLER_COMPONENT),
        )
        for link_id in range(MAX_STREAMS + 1)
    ]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=14562)
    parser.add_argument("--keys", required=True, help="the run's keys file (signing_judge.py)")
    parser.add_argument("--key", required=True, help="the name of the key the vehicle signs with now")
    parser.add_argument("--tlog", required=True, help="the relay's .tlog prefix of this run")
    parser.add_argument("--kinds", default=",".join(KINDS))
    parser.add_argument("--times", type=int, default=3)
    parser.add_argument("--gap", type=float, default=1.0, help="seconds between two sends")
    args = parser.parse_args()
    judge = Judge(args.keys)
    judge.reload()
    udp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    for kind in args.kinds.split(","):
        times = 1 if kind == "too-many-streams" else args.times
        for _ in range(times):
            for frame in build(kind, args, judge):
                udp.sendto(frame, (args.host, args.port))
            print(f"[{time.strftime('%H:%M:%S')}] sent {kind}", flush=True)
            time.sleep(args.gap)


if __name__ == "__main__":
    main()
