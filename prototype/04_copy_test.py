#!/usr/bin/env python3
"""Test 4: a token copied byte for byte onto a second card must be rejected.

Run the stages in order, swapping cards in between:
  issue   card 1: write a valid token
  copy    card 2: back up file 3, write the same bytes, check rejection, empty the card
  finish  card 1: check the original is still valid, then empty the card

Overwrites file 3 on both cards. Changes no keys or access settings.
"""
import importlib
import json
import sys
import time
from pathlib import Path

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey, Ed25519PublicKey

from ntag424 import CardError, Ntag424

base = importlib.import_module("03_token_roundtrip")
FILE_NO, FILE_SIZE, EMPTY = base.FILE_NO, base.FILE_SIZE, base.EMPTY
FOLDER = Path(__file__).parent / "backups"
STATE = FOLDER / "copy-test-state.json"


def open_card():
    """Connect, check file 3 has the expected setup, log in and return (card, contents)."""
    card = Ntag424()
    print("Card:", card.uid.hex(" ").upper())
    card.select()
    settings = card.file_settings(FILE_NO)
    if settings["size"] != FILE_SIZE or settings["comm_mode"] != 3 or settings["rw_key"] > 4:
        raise CardError(f"file 3 is not set up as expected; nothing was written: {settings}")
    card.login(settings["rw_key"], base.FACTORY_KEY)
    return card, card.read(FILE_NO, FILE_SIZE)


def empty_card(card):
    card.write(FILE_NO, EMPTY)
    base.check("card is empty", card.read(FILE_NO, FILE_SIZE) == EMPTY)


def load_state():
    state = json.loads(STATE.read_text())
    public_key = Ed25519PublicKey.from_public_bytes(bytes.fromhex(state["public_key"]))
    return bytes.fromhex(state["uid"]), public_key, bytes.fromhex(state["record"])


def token_of(record):
    return record[1:1 + record[0]]


def issue():
    if STATE.exists():
        raise CardError("a copy test is already in progress; run 'finish' with card 1 first")
    card, contents = open_card()
    if contents != EMPTY:
        raise CardError("this card is not empty; nothing was written")
    signing_key = Ed25519PrivateKey.generate()  # throwaway key, never stored
    public_key = signing_key.public_key()
    token = base.make_token(signing_key, card.uid, counter=1)
    record = (bytes([len(token)]) + token).ljust(FILE_SIZE, b"\x00")
    FOLDER.mkdir(exist_ok=True)
    STATE.write_text(json.dumps({
        "uid": card.uid.hex(),
        "public_key": public_key.public_bytes_raw().hex(),
        "record": record.hex(),
    }))
    card.write(FILE_NO, record)
    stored = card.read(FILE_NO, FILE_SIZE)
    base.check("token stored on card 1", stored == record)
    base.check("card 1 is accepted", base.token_valid(public_key, token_of(stored), card.uid))


def copy():
    first_uid, public_key, record = load_state()
    card, original = open_card()
    if card.uid == first_uid:
        raise CardError("this is still card 1; put card 2 on the reader")
    backup = FOLDER / f"{card.uid.hex()}-file3-{time.strftime('%Y%m%d-%H%M%S')}.bin"
    backup.write_bytes(original)
    if backup.read_bytes() != original:
        raise CardError("backup could not be verified; nothing was written")
    print(f"  saved {backup.name}; file started with {original[:8].hex(' ').upper()}")
    try:
        card.write(FILE_NO, record)
        stored = card.read(FILE_NO, FILE_SIZE)
        base.check("card 2 holds an exact copy", stored == record)
        token = token_of(stored)
        # Control: the copy is only wrong because of the card it is on.
        base.check("copied token is valid for card 1's UID", base.token_valid(public_key, token, first_uid))
        base.check("copy on card 2 is REJECTED", not base.token_valid(public_key, token, card.uid))
    finally:
        empty_card(card)


def finish():
    first_uid, public_key, record = load_state()
    card, contents = open_card()
    if card.uid != first_uid:
        raise CardError("this is not card 1; nothing was written")
    if contents == record:
        base.check("original on card 1 is still accepted",
                   base.token_valid(public_key, token_of(contents), card.uid))
    else:
        print("  note: card 1 no longer holds the issued token")
    empty_card(card)
    STATE.unlink()


if __name__ == "__main__":
    stages = {"issue": issue, "copy": copy, "finish": finish}
    if len(sys.argv) != 2 or sys.argv[1] not in stages:
        sys.exit(f"usage: {sys.argv[0]} {'|'.join(stages)}")
    try:
        stages[sys.argv[1]]()
    except Exception as exc:
        sys.exit(f"STOPPED: {type(exc).__name__}: {exc}")
    print(f"STAGE '{sys.argv[1]}' PASSED")
