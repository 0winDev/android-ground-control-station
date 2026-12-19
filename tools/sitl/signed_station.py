#!/usr/bin/env python3
"""A ground station 255/190 that signs with the vehicle's key, connected to SITL for a whole run (#214).

It stands where QGroundControl 5.0.8 would, which signs no TCP or UDP link on a PC (#205): it sends a HEARTBEAT every
second, signed with the key of the run that last verified one of the vehicle's frames, and unsigned while none does.
Every few seconds it logs how the vehicle's frames were judged (signing_judge.py), so it also shows the vehicle's side
of each key change.

Usage, with the keys file the relay reads too (the run adds each key's text when the app shows it):
  python tools/sitl/signed_station.py --sitl tcp:127.0.0.1:5762 --keys <scratchpad>/run-keys.txt --log station.log
"""

import argparse
import time

from signing_judge import Judge, signing_now
from pymavlink import mavutil
from pymavlink.dialects.v20 import common

GCS_SYSTEM = 255
GCS_COMPONENT = 190
HEARTBEAT_PERIOD_S = 1.0
LINK_ID = 7  # any link ID other than the app's: each sender has its own stream


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--sitl", default="tcp:127.0.0.1:5762")
    parser.add_argument("--keys", required=True)
    parser.add_argument("--log", default="station.log")
    parser.add_argument("--report-every", type=float, default=5.0)
    args = parser.parse_args()
    log_file = open(args.log, "a", encoding="utf-8")

    def log(line: str) -> None:
        text = f"[{time.strftime('%H:%M:%S')}] {line}"
        print(text, flush=True)
        log_file.write(text + "\n")
        log_file.flush()

    judge = Judge(args.keys)
    vehicle = mavutil.mavlink_connection(
        args.sitl, source_system=GCS_SYSTEM, source_component=GCS_COMPONENT, autoreconnect=True,
    )
    vehicle.wait_heartbeat(timeout=30)
    log(f"station {GCS_SYSTEM}/{GCS_COMPONENT} up on {args.sitl}")
    # Its own sender: pymavlink would judge what comes in with the key it signs with, and drop the next key's frames.
    sender = common.MAVLink(vehicle, srcSystem=GCS_SYSTEM, srcComponent=GCS_COMPONENT)
    sender.signing.link_id = LINK_ID
    signing_with = None
    counts = {}
    next_heartbeat = next_report = time.monotonic()
    while True:
        msg = vehicle.recv_match(blocking=True, timeout=0.1)
        if msg is not None and msg.get_type() != "BAD_DATA" and msg.get_srcSystem() == 1:
            verdict = judge.verdict(bytes(msg.get_msgbuf()), msg.get_srcSystem(), msg.get_srcComponent())
            counts[verdict] = counts.get(verdict, 0) + 1
            name = verdict.split()[0]
            if name in judge.keys and name != signing_with:
                sender.signing.secret_key = judge.keys[name]
                sender.signing.timestamp = max(sender.signing.timestamp, signing_now())
                sender.signing.sign_outgoing = True
                signing_with = name
                log(f"the vehicle signs with {name}: signing with it")
            elif verdict == "unsigned" and signing_with is not None:
                sender.signing.sign_outgoing = False
                signing_with = None
                log("the vehicle sends unsigned frames: not signing")
        now = time.monotonic()
        if now >= next_heartbeat:
            sender.heartbeat_send(mavutil.mavlink.MAV_TYPE_GCS, mavutil.mavlink.MAV_AUTOPILOT_INVALID, 0, 0, 0)
            next_heartbeat = now + HEARTBEAT_PERIOD_S
        if now >= next_report:
            if counts:
                log("VEHICLE FRAMES " + " ".join(f"{v.replace(' ', '-')}={n}" for v, n in counts.items()))
            counts.clear()
            next_report = now + args.report_every


if __name__ == "__main__":
    main()
