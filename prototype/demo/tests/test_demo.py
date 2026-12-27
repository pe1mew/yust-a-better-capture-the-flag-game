#!/usr/bin/env python3
"""Tests the demo without a reader, card or phone: the Master's code and the app's real card code
work on the same simulated card, with the connection cut at every possible moment.

usage: test_demo.py [path to a JDK]
"""
import json
import subprocess
import sys
import tempfile
from pathlib import Path

DEMO = Path(__file__).resolve().parents[1]
sys.path[:0] = [str(DEMO), str(DEMO / "tests")]

from smartcard.Exceptions import SmartcardException  # noqa: E402

import master_core as core  # noqa: E402
from sim_card import FACTORY_FILE, SimCard  # noqa: E402

JDK = Path(sys.argv[1]) if len(sys.argv) > 1 else None
FACTORY = [bytes(16)] * 5


def tap(chip):
    card = core.KeyCard.__new__(core.KeyCard)
    card.conn, card.uid = chip, chip.uid
    chip.auth = None
    return card


class Phone:
    def __init__(self, folder):
        tool = lambda name: str(JDK / "bin" / name) if JDK else name  # noqa: E731
        sources = [*(DEMO / "android/app/src/main/java/nl/pe1mew/ctfdemo").glob("[NC]*.java"),
                   DEMO / "tests/PhoneRunner.java"]
        subprocess.run([tool("javac"), "-d", folder, *map(str, sources)], check=True)
        self.process = subprocess.Popen([tool("java"), "-cp", folder, "PhoneRunner"], text=True,
                                        stdin=subprocess.PIPE, stdout=subprocess.PIPE)

    def _say(self, text):
        self.process.stdin.write(text + "\n")
        self.process.stdin.flush()

    def reset(self):
        self._say("newphone")

    def tap(self, setup_text, chip):
        setup = json.loads(setup_text)
        chip.auth = None
        self._say(f"tap {setup['cmk']} {setup['pub']} {setup['team']} {chip.uid.hex()}")
        while (line := self.process.stdout.readline().strip()).startswith("apdu "):
            try:
                data, sw1, sw2 = chip.transmit(bytes.fromhex(line[5:]))
                self._say(bytes([*data, sw1, sw2]).hex())
            except SmartcardException:
                self._say("cut")
        return line


def expect(label, ok, detail=""):
    print(f"{'PASS' if ok else 'FAIL'}: {label}" + (f"  [{detail}]" if detail else ""))
    if not ok:
        sys.exit(1)


def refuses(func, *args):
    try:
        func(*args)
    except core.CardError as exc:
        return str(exc)
    return ""


def interrupted(chip, action, cut, after):
    """Run an action, cutting the connection at one command. True if the cut was reached."""
    chip.cut, chip.cut_after = chip.count + cut, after
    try:
        action()
        return chip.count >= chip.cut
    except SmartcardException:
        return True
    finally:
        chip.cut = None


def main(folder):
    def new_master(name):
        master = core.Master(Path(folder) / name / "keys.json", say=lambda text: None)
        master.create_keys()
        return master

    phone, master = Phone(folder), new_master("a")
    chip = SimCard()
    expect("existing keys are not overwritten", refuses(master.create_keys))
    expect("token refused on a new card", refuses(master.load_token, tap(chip)))
    line = phone.tap(master.setup_text(), chip)
    expect("phone refuses a new card", line.startswith("refused"), line)

    master.onboard(tap(chip))
    expect("all five keys are replaced and different", len(set(chip.keys)) == 5 and bytes(16) not in chip.keys)
    expect("factory contents are cleared", chip.file == core.EMPTY)
    line = phone.tap(master.setup_text(), chip)
    expect("phone refuses an empty card", line.startswith("refused This card is empty"), line)

    master.load_token(tap(chip))
    saved = chip.file
    expect("second token on a full card refused", refuses(master.load_token, tap(chip)))
    line = phone.tap(master.setup_text(), chip)
    expect("phone takes and verifies the token", line.startswith("ok") and chip.file == core.EMPTY, line)
    chip.file = saved
    line = phone.tap(master.setup_text(), chip)
    expect("same token put back is refused", line.startswith("refused This token was already"), line)

    chip.file = core.EMPTY
    master.load_token(tap(chip))
    good = chip.file
    chip.file = good[:5] + bytes([good[5] ^ 1]) + good[6:]
    line = phone.tap(master.setup_text(), chip)
    expect("changed token refused and left on the card",
           line.startswith("refused The signature") and chip.file != core.EMPTY, line)
    other = SimCard("04AABBCCDDEEFF")
    master.onboard(tap(other))
    other.file = good
    line = phone.tap(master.setup_text(), other)
    expect("token copied to another card refused", line.startswith("refused The token was copied"), line)
    stranger = new_master("b")
    line = phone.tap(stranger.setup_text(), chip)
    expect("card of another Master refused", line.startswith("refused This card belongs"), line)
    chip.file = good
    master.reset(tap(chip))
    expect("restore brings back factory keys, versions and contents", chip.keys == FACTORY and chip.versions == [1] * 5
           and chip.file == FACTORY_FILE)
    master.onboard(tap(chip))
    expect("a restored card can be onboarded again", chip.versions == [0x42] * 5)

    runs = 0
    for after in (False, True):
        for action in ("onboard", "load_token", "reset"):
            for cut in range(1, 200):
                chip = SimCard()
                if action != "onboard":
                    master.onboard(tap(chip))
                before = master.state["counter"]
                reached = interrupted(chip, lambda: getattr(master, action)(tap(chip)), cut, after)
                if not reached:
                    break
                runs += 1
                # An action that finished just before the cut may refuse to run again; that is fine.
                retry = refuses(getattr(master, action), tap(chip))
                if action == "onboard":
                    ok = not retry and chip.versions == [0x42] * 5 and chip.file == core.EMPTY
                elif action == "load_token":
                    ok = chip.file[0] == core.TOKEN_SIZE and master.state["counter"] == before + 1
                else:
                    ok = (not retry and chip.keys == FACTORY and chip.versions == [1] * 5
                          and chip.file == FACTORY_FILE)
                if not ok or chip.failed_logins:
                    expect(f"{action} cut at {cut}, after={after}", False, retry)
                master.state["cards"].clear()
                master.state["pending"].clear()
    expect(f"Master recovers from {runs} interruptions, without failed logins", runs > 100)

    runs = 0
    for after in (False, True):
        for cut in range(1, 50):
            chip = SimCard()
            master.onboard(tap(chip))
            master.load_token(tap(chip))
            phone.reset()
            chip.cut, chip.cut_after = chip.count + cut, after
            first = phone.tap(master.setup_text(), chip)
            reached, chip.cut = chip.count >= chip.cut, None
            if not reached:
                break
            runs += 1
            second = phone.tap(master.setup_text(), chip)
            if not (first.startswith("again") and second.startswith("ok") and second.endswith("collected 1")
                    and chip.file == core.EMPTY):
                expect(f"phone cut at {cut}, after={after}", False, f"{first} / {second}")
            master.state["cards"].clear()
    expect(f"phone recovers from {runs} interruptions and counts the token once", runs > 10)
    print("ALL PASSED")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as temporary:
        main(temporary)
