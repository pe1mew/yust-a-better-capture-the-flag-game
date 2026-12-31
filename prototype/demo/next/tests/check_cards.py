#!/usr/bin/env python3
"""Checks a pile of REAL cards on the reader, one after another: what kind it is, and whether the game can use it. Only reads, without a login.

Put a card on the reader, wait for the line and the sound, and take the next one. One sound: good. Three sounds: look at the screen.
Stop with Ctrl-C; then comes the total. A card that was on the reader before is not counted twice.

usage: check_cards.py
"""
import subprocess
import sys
import time
from collections import Counter
from pathlib import Path
from types import SimpleNamespace

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

from real_card import KEYS, cards, core, need_free, ntag21x  # noqa: E402
from ntag424 import CardError  # noqa: E402
from smartcard.Exceptions import SmartcardException  # noqa: E402

GOOD, RESTORE, WRONG = "good", "RESTORE THIS ONE", "NOT USABLE"


def check(card, stock):
    """(result, kind, why)"""
    kind = "unknown"
    try:
        tag = ntag21x.is_tag(card)
        kind = ntag21x.kind(card)[0] if tag else "NTAG424"
        if card.uid.hex() in stock.store.state["cards"]:
            return RESTORE, kind, "a test stopped halfway on it. Leave it on the reader, stop with Ctrl-C and run: real_card.py restore"
        need_free(card, stock)
        if tag:
            ntag21x.pages(card, 0, 40)  # everything that the game uses can be read
        return GOOD, kind, ""
    except SystemExit as exc:  # from need_free
        return WRONG, kind, str(exc).removeprefix("STOP: ")
    except CardError as exc:
        return WRONG, kind, str(exc)


def sound(times):
    if sys.platform == "darwin":
        subprocess.Popen(["sh", "-c", "afplay /System/Library/Sounds/Tink.aiff;" * times], stderr=subprocess.DEVNULL)
    else:
        print("\a" * times, end="", flush=True)


def total(seen):
    print(f"\n{len(seen)} cards checked")
    for (result, kind), count in sorted(Counter((result, kind) for _, result, kind in seen.values()).items()):
        print(f"  {count:3}  {kind}  {result}")


def main():
    path = KEYS / "next-test" / "cards.json"
    stock = cards.CardStock(path) if path.exists() else SimpleNamespace(store=SimpleNamespace(state={"cards": {}}))
    seen, there, gone = {}, None, 0
    print("Put the first card on the reader. Stop with Ctrl-C.", flush=True)
    try:
        while True:
            card = None
            try:
                card = core.KeyCard(.2)
                if card.uid == there:
                    gone = 0
                    time.sleep(.2)
                    continue
                result, kind, why = check(card, stock)
                again = card.uid in seen
                number = seen[card.uid][0] if again else len(seen) + 1
                seen[card.uid], there, gone = (number, result, kind), card.uid, 0
                print(f"{number:3}{' (again)' if again else ''}  {kind}  {result}{': ' if why else ''}{why}", flush=True)
                sound(1 if result == GOOD else 3)
            except CardError as exc:
                if "no contactless reader" in str(exc):
                    sys.exit("No card reader found. Is it connected?")
                gone += 1  # no card; only after a few times it is really gone
                there = there if gone < 3 else None
            except SmartcardException:
                time.sleep(.2)  # it was still moving: try again
            finally:
                if card:
                    try:
                        card.close()
                    except SmartcardException:
                        pass
    except KeyboardInterrupt:
        total(seen)


if __name__ == "__main__":
    if len(sys.argv) > 1:
        sys.exit(__doc__)
    main()
