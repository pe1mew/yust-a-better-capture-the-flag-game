#!/usr/bin/env python3
"""Test 3: back up the 128-byte file, write a signed token, verify it, then empty the file.

Overwrites file 3. Changes no keys or access settings.
"""
import struct
import sys
import time
from pathlib import Path

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

from ntag424 import CardError, Ntag424

FACTORY_KEY = bytes(16)
FILE_NO = 3
FILE_SIZE = 128
EMPTY = bytes(FILE_SIZE)
# version, team, counter, issuedAt, cardUID, latitude, longitude
FIELDS = struct.Struct(">BBII7sii")
SIGNATURE_SIZE = 64

timings = []


def timed(group, label, func, *args):
    start = time.perf_counter()
    result = func(*args)
    ms = (time.perf_counter() - start) * 1000
    timings.append((group, ms))
    print(f"  {label}: {ms:.0f} ms")
    return result


def make_token(signing_key, uid, counter):
    fields = FIELDS.pack(1, 0, counter, int(time.time()), uid, 0, 0)
    return fields + signing_key.sign(fields)


def token_valid(public_key, token, uid):
    """Signature must verify and the token must be bound to the card in hand."""
    fields, signature = token[:-SIGNATURE_SIZE], token[-SIGNATURE_SIZE:]
    try:
        public_key.verify(signature, fields)
    except InvalidSignature:
        return False
    return FIELDS.unpack(fields)[4] == uid


def check(label, ok):
    print(f"  {'PASS' if ok else 'FAIL'}: {label}")
    if not ok:
        raise CardError(f"check failed: {label}")


def run(card):
    print("Card:", card.uid.hex(" ").upper())
    card.select()
    settings = card.file_settings(FILE_NO)
    print("File 3 settings:", settings)
    if settings["size"] != FILE_SIZE or settings["comm_mode"] != 3 or settings["rw_key"] > 4:
        raise CardError("file 3 is not set up as expected; nothing was written")
    key_no = settings["rw_key"]

    print("Backup")
    card.login(key_no, FACTORY_KEY)
    original = card.read(FILE_NO, FILE_SIZE)
    folder = Path(__file__).parent / "backups"
    folder.mkdir(exist_ok=True)
    backup = folder / f"{card.uid.hex()}-file3-{time.strftime('%Y%m%d-%H%M%S')}.bin"
    backup.write_bytes(original)
    if backup.read_bytes() != original:
        raise CardError("backup could not be verified; nothing was written")
    print(f"  saved {backup.name}; file was {'empty' if original == EMPTY else 'NOT empty'}")

    signing_key = Ed25519PrivateKey.generate()  # throwaway key, never stored
    public_key = signing_key.public_key()
    token = make_token(signing_key, card.uid, counter=1)
    print(f"Issue ({len(token)}-byte token)")
    timed("issue", "select", card.select)
    timed("issue", "login", card.login, key_no, FACTORY_KEY)
    timed("issue", "read", card.read, FILE_NO, FILE_SIZE)
    record = bytes([len(token)]) + token
    timed("issue", "write token", card.write, FILE_NO, record.ljust(FILE_SIZE, b"\x00"))

    print("Capture")
    timed("capture", "select", card.select)
    timed("capture", "login", card.login, key_no, FACTORY_KEY)
    stored = timed("capture", "read token", card.read, FILE_NO, FILE_SIZE)
    read_back = stored[1:1 + stored[0]]
    check("token read back unchanged", read_back == token)
    check("signature and card UID valid", token_valid(public_key, read_back, card.uid))
    timed("capture", "empty", card.write, FILE_NO, EMPTY)
    check("card is empty", timed("capture", "read back", card.read, FILE_NO, FILE_SIZE) == EMPTY)

    print("Bad tokens (checked in software, not on the card)")
    tampered = bytearray(token)
    tampered[5] ^= 1
    check("changed counter rejected", not token_valid(public_key, bytes(tampered), card.uid))
    check("other card's UID rejected", not token_valid(public_key, token, bytes(7)))
    other = make_token(Ed25519PrivateKey.generate(), card.uid, counter=2)
    check("token signed with another key rejected", not token_valid(public_key, other, card.uid))

    for group in ("issue", "capture"):
        print(f"Total {group}: {sum(ms for g, ms in timings if g == group):.0f} ms")


if __name__ == "__main__":
    try:
        run(Ntag424())
    except Exception as exc:
        sys.exit(f"STOPPED: {type(exc).__name__}: {exc}")
    print("ALL PASSED")
