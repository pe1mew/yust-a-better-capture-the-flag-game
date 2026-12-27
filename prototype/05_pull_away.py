#!/usr/bin/env python3
"""Pull-away test: what does file 3 hold when the card leaves during a write?

Alternately writes a token and empties the file, without pausing, while you pull the card away.
After each pull it reads the file back and compares it with the contents before and after the
interrupted write. Overwrites file 3 and leaves it empty. Changes no keys or access settings.

usage: 05_pull_away.py [number of pulls, default 20]
"""
import importlib
import sys
import time
from collections import Counter
from pathlib import Path

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
from smartcard.Exceptions import SmartcardException

from ntag424 import CardError, Ntag424

base = importlib.import_module("03_token_roundtrip")
FILE_NO, FILE_SIZE, EMPTY = base.FILE_NO, base.FILE_SIZE, base.EMPTY
MAX_WRITES = 6000  # limits wear on the card
WAIT_SECONDS = 120

OUTCOMES = {
    "old": "OLD contents: the write did not happen",
    "new": "NEW contents: the write happened, but the reader was not told",
    "mixed": "DAMAGED: neither the old nor the new contents",
}


def open_card(expected_uid=None):
    """Wait for the card, log in and return (card, contents). Retries if it moves while landing."""
    deadline = time.monotonic() + WAIT_SECONDS
    while True:
        card = None
        try:
            card = Ntag424(wait=WAIT_SECONDS)
            if expected_uid and card.uid != expected_uid:
                raise SystemExit("STOPPED: this is a different card; nothing was written to it")
            card.select()
            settings = card.file_settings(FILE_NO)
            if settings["size"] != FILE_SIZE or settings["comm_mode"] != 3 or settings["rw_key"] > 4:
                raise SystemExit(f"STOPPED: file 3 is not set up as expected: {settings}")
            card.login(settings["rw_key"], base.FACTORY_KEY)
            return card, card.read(FILE_NO, FILE_SIZE)
        except (SmartcardException, CardError) as exc:
            if card:
                card.close()
            # Never repeat a rejected login: failed logins count on the card.
            if "91AE" in str(exc) or time.monotonic() > deadline:
                raise SystemExit(f"STOPPED: no working connection to the card: {exc}")
            time.sleep(0.3)


def classify(contents, old, new):
    if contents == old:
        return "old"
    return "new" if contents == new else "mixed"


def empty_card(card, uid):
    for _ in range(5):
        card.close()
        card, _ = open_card(uid)
        try:
            card.write(FILE_NO, EMPTY)
            base.check("card is empty", card.read(FILE_NO, FILE_SIZE) == EMPTY)
            return
        except (SmartcardException, CardError) as exc:
            print(f"  retrying: {exc}")
    raise SystemExit("STOPPED: could not empty the card; run the test again to clear it")


def main(pulls):
    results = Counter()
    writes = 0
    card, contents = open_card()
    uid = card.uid
    print("Card:", uid.hex(" ").upper())
    if contents != EMPTY:
        folder = Path(__file__).parent / "backups"
        folder.mkdir(exist_ok=True)
        backup = folder / f"{uid.hex()}-file3-{time.strftime('%Y%m%d-%H%M%S')}.bin"
        backup.write_bytes(contents)
        print("File was not empty; saved", backup.name)

    signing_key = Ed25519PrivateKey.generate()  # throwaway key, never stored
    token = base.make_token(signing_key, uid, counter=1)
    record = (bytes([len(token)]) + token).ljust(FILE_SIZE, b"\x00")

    try:
        for pull in range(1, pulls + 1):
            print(f"\a\n[{pull}/{pulls}] Writing... PULL THE CARD AWAY", flush=True)
            while True:
                if writes >= MAX_WRITES:
                    print(f"Stopped after {writes} writes to limit wear on the card")
                    return
                new = EMPTY if contents == record else record
                writes += 1
                try:
                    card.write(FILE_NO, new)
                except (SmartcardException, CardError) as exc:
                    action = "emptying" if new == EMPTY else "writing a token"
                    print(f"  interrupted while {action} ({exc})")
                    break
                contents = new
            print("  PUT THE CARD BACK and let it lie still", flush=True)
            old = contents
            card.close()
            card, contents = open_card(uid)
            outcome = classify(contents, old, new)
            results[action, outcome] += 1
            print("  ->", OUTCOMES[outcome])
            if outcome == "mixed":
                print("     contents:", contents.hex())
    finally:
        print(f"\nResults ({writes} writes, {sum(results.values())} pulls)")
        for (action, outcome), count in sorted(results.items()):
            print(f"  {count:3} x {action}: {OUTCOMES[outcome]}")
        print("Emptying the card; leave it on the reader", flush=True)
        empty_card(card, uid)


if __name__ == "__main__":
    try:
        main(int(sys.argv[1]) if len(sys.argv) > 1 else 20)
    except KeyboardInterrupt:
        sys.exit("Stopped by user")
    print("DONE")
