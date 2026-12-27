#!/usr/bin/env python3
"""Key replacement test: replace one factory key, prove the old key stops working, put it back.

  check      show the version of each key (read-only)
  run 3      test with key 3, which guards the token file; key 0 is left alone
  run 0      test with key 0, the main key; only allowed after 'run 3' passed on this card
  restore    put any replaced key back to the factory key, also after an interrupted run

New keys get their own version number, so after an interruption the version tells which key is
active, without guessing. The card's original versions are saved and put back. New keys are saved in keys/ (ignored by git) before the card
is changed. LOSING THAT FILE while a key is replaced can lock the card for good.
"""
import json
import os
import sys
import zlib
from pathlib import Path

from smartcard.Exceptions import SmartcardException

from ntag424 import CardError, Ntag424, _aes_cbc, _cmac, _pad

FACTORY_KEY = bytes(16)
NEW_VERSION = 0x42
FILE_NO, FILE_SIZE = 3, 128
EMPTY = bytes(FILE_SIZE)
MARKER = b"key test".ljust(FILE_SIZE, b"\x00")
KEY_FOLDER = Path(__file__).parent / "keys"


class KeyCard(Ntag424):
    """Adds the key commands to the basic card access."""

    def key_version(self, key_no):
        reply = self._native(0x64, bytes([key_no]) + self._mac(b"\x64", bytes([key_no])))
        self.counter += 1
        if len(reply) != 9 or reply[1:] != self._mac(b"\x00", reply[:1]):
            raise CardError("key version reply failed its integrity check")
        return reply[0]

    def change_key(self, key_no, old, new, version):
        """ChangeKey. Must be logged in with key 0."""
        if key_no == 0:
            data = new + bytes([version])
        else:
            # The card checks this CRC, so a mistake here is refused instead of stored.
            crc = (~zlib.crc32(new) & 0xFFFFFFFF).to_bytes(4, "little")
            data = bytes(a ^ b for a, b in zip(new, old)) + bytes([version]) + crc
        body = bytes([key_no]) + _aes_cbc(self.k_enc, self._iv(b"\xA5\x5A"), _pad(data), encrypt=True)
        reply = self._native(0xC4, body + self._mac(b"\xC4", body))
        self.counter += 1
        # Changing the key we logged in with ends the session, so that reply has no MAC.
        if key_no != 0 and reply != self._mac(b"\x00", b""):
            raise CardError("change key reply failed its integrity check")


def check(label, ok):
    print(f"  {'PASS' if ok else 'FAIL'}: {label}")
    if not ok:
        raise CardError(f"check failed: {label}")


def rejected(func, *args):
    """True if the card refuses the command. A lost connection is not a refusal."""
    try:
        func(*args)
    except CardError as exc:
        print(f"    card answered: {exc}")
        return "status 91" in str(exc)
    return False


def key_path(uid):
    return KEY_FOLDER / f"{uid.hex()}.json"


def load_keys(uid):
    path = key_path(uid)
    return json.loads(path.read_text()) if path.exists() else None


def save_keys(uid, state):
    """Write to disk and read back, so the keys are safe before the card is changed."""
    KEY_FOLDER.mkdir(mode=0o700, exist_ok=True)
    temporary = key_path(uid).with_suffix(".tmp")
    with open(os.open(temporary, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as handle:
        json.dump(state, handle, indent=2)
        handle.flush()
        os.fsync(handle.fileno())
    temporary.replace(key_path(uid))
    if load_keys(uid) != state:
        raise CardError("saved keys could not be read back; the card was not changed")


def make_keys(uid):
    """Card-specific keys from a random test master key, as in design point N10."""
    master = os.urandom(16)
    derived = {str(n): _cmac(master, b"\x01" + uid + bytes([n])).hex() for n in (0, 3)}
    return {"uid": uid.hex(), "master_key": master.hex(), "new_keys": derived, "key3_passed": False}


def login(card, key_no, key):
    card.select()
    card.login(key_no, key)


def active_version(card, key_no):
    """Find which key is active by logging in with the other, unchanged key."""
    login(card, 3 if key_no == 0 else 0, FACTORY_KEY)
    return card.key_version(key_no)


def replace(card, key_no, old, new, version):
    login(card, 0, old if key_no == 0 else FACTORY_KEY)
    card.change_key(key_no, old, new, version)


def show(card):
    login(card, 0, FACTORY_KEY)
    print("  key versions:", {n: card.key_version(n) for n in range(5)})


def run(card, key_no):
    state = load_keys(card.uid)
    if key_no == 0 and not (state and state["key3_passed"]):
        raise CardError("do 'run 3' on this card first")
    if state is None:
        state = make_keys(card.uid)
    login(card, 0, FACTORY_KEY)
    versions = {str(n): card.key_version(n) for n in (0, 3)}
    if NEW_VERSION in versions.values():
        raise CardError("a key was already replaced; use 'restore'")
    if state.setdefault("factory_versions", versions) != versions:
        raise CardError(f"key versions differ from the saved ones: {versions}; nothing was changed")
    login(card, 3, FACTORY_KEY)
    if card.read(FILE_NO, FILE_SIZE) != EMPTY:
        raise CardError("the token file is not empty; nothing was changed")
    save_keys(card.uid, state)
    new = bytes.fromhex(state["new_keys"][str(key_no)])
    print(f"  new keys saved in {KEY_FOLDER.name}/{key_path(card.uid).name}")

    print(f"Replacing key {key_no}")
    replace(card, key_no, FACTORY_KEY, new, NEW_VERSION)
    check("card reports the new key version", active_version(card, key_no) == NEW_VERSION)
    login(card, key_no, new)
    check("login with the new key works", True)
    card.select()
    check("login with the factory key is refused", rejected(card.login, key_no, FACTORY_KEY))

    if key_no == 3:
        login(card, 3, new)
        card.write(FILE_NO, MARKER)
        card.select()  # ends the login
        plain_write = bytes([FILE_NO, 0, 0, 0, 1, 0, 0, 0xFF])
        check("writing without a login is refused", rejected(card._native, 0x8D, plain_write))
        card.select()
        plain_read = bytes([FILE_NO, 0, 0, 0, 1, 0, 0])
        check("reading without a login is refused", rejected(card._native, 0xAD, plain_read))
        login(card, 3, new)
        check("contents are unchanged", card.read(FILE_NO, FILE_SIZE) == MARKER)
        card.write(FILE_NO, EMPTY)
        check("file is empty again", card.read(FILE_NO, FILE_SIZE) == EMPTY)

    restore(card)
    if key_no == 3:
        state["key3_passed"] = True
        save_keys(card.uid, state)


def restore(card):
    state = load_keys(card.uid)
    if state is None:
        raise CardError("no saved keys for this card")
    original = state["factory_versions"]
    # Only one key is ever replaced at a time. Key 0's version is read by logging in with key 3,
    # and the reverse, so use whichever login still works with the factory key.
    print("Restoring factory keys")
    try:
        versions = {3: active_version(card, 3)}
    except CardError as exc:
        if "91AE" not in str(exc):
            raise
        versions = {0: active_version(card, 0)}
    for key_no, version in versions.items():
        if version == NEW_VERSION:
            new = bytes.fromhex(state["new_keys"][str(key_no)])
            replace(card, key_no, new, FACTORY_KEY, original[str(key_no)])
            print(f"  key {key_no} restored")
        elif version != original[str(key_no)]:
            raise CardError(f"key {key_no} has unknown version {version}; left alone")
    for key_no in (0, 3):
        login(card, key_no, FACTORY_KEY)
        check(f"factory key {key_no} works", card.key_version(key_no) == original[str(key_no)])
    if card.read(FILE_NO, FILE_SIZE) == MARKER:  # left by an interrupted run
        card.write(FILE_NO, EMPTY)
        check("test text removed", card.read(FILE_NO, FILE_SIZE) == EMPTY)


def main(args):
    actions = {("check",): show, ("restore",): restore,
               ("run", "3"): lambda c: run(c, 3), ("run", "0"): lambda c: run(c, 0)}
    action = actions.get(tuple(args))
    if action is None:
        sys.exit(__doc__)
    try:
        card = KeyCard()
    except (CardError, SmartcardException) as exc:
        sys.exit(f"STOPPED: {exc}")
    print("Card:", card.uid.hex(" ").upper())
    try:
        action(card)
    except (CardError, SmartcardException) as exc:
        hint = "" if args == ["check"] else "\nIf a key was being replaced, keep keys/ and run 'restore'."
        sys.exit(f"STOPPED: {exc}{hint}")
    finally:
        card.close()
    print("DONE")


if __name__ == "__main__":
    main(sys.argv[1:])
