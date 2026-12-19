"""Judges MAVLink 2 signatures with the keys of a SITL run, for the SITL tools (#214).

The keys file holds one key per line, a name and the text the app showed (`key2 ABCD-EFGH-...`); a key is the
SHA-256 of its text, as the app and Mission Planner derive it (ADR 0012). The file is read again when it changes, so a
key made during the run can be added to it.

pymavlink 2.4.50 moves a stream's timestamp before it checks the signature (#206), so the hash is checked here first
and pymavlink's `check_signature` only judges whether a frame that verifies is new.
"""

import hashlib
import os
import time
from pathlib import Path

os.environ.setdefault("MAVLINK20", "1")
from pymavlink.dialects.v20 import common  # noqa: E402 (MAVLINK20 must be set before the import)

SIGNED_FLAG = 0x01
SIGNATURE_LEN = 13
EPOCH_2015 = 1_420_070_400  # message_signing.html: the timestamp counts 10 us units since 1 January 2015 GMT


def signing_now() -> int:
    """The signing timestamp of this moment."""
    return int((time.time() - EPOCH_2015) * 100_000)


def key_of(text: str) -> bytes:
    return hashlib.sha256(text.encode("ascii")).digest()


def is_signed(frame: bytes) -> bool:
    return frame[0] == 0xFD and bool(frame[2] & SIGNED_FLAG)


class Judge:
    """Names the key a frame verifies with, and whether it is new on its stream."""

    def __init__(self, keys_path: str):
        self.path = Path(keys_path)
        self.mtime = None
        self.keys = {}
        self.streams = {}

    def reload(self) -> None:
        mtime = self.path.stat().st_mtime if self.path.exists() else None
        if mtime == self.mtime:
            return
        self.mtime = mtime
        lines = self.path.read_text(encoding="utf-8").split("\n") if mtime else []
        for name, text in (line.split() for line in lines if line.strip()):
            if name not in self.keys:
                self.keys[name] = key_of(text)
                self.streams[name] = common.MAVLink(None)
                self.streams[name].signing.secret_key = self.keys[name]
                self.streams[name].signing.timestamp = signing_now()

    def verdict(self, frame: bytes, system: int, component: int) -> str:
        """`unsigned`, the key's name, `<name> replayed` for a timestamp not new on its stream, or `unknown key`."""
        if not is_signed(frame):
            return "unsigned"
        self.reload()
        for name, key in self.keys.items():
            if hashlib.sha256(key + frame[:-6]).digest()[:6] == frame[-6:]:
                fresh = self.streams[name].check_signature(bytearray(frame), system, component)
                return name if fresh else f"{name} replayed"
        return "unknown key"
