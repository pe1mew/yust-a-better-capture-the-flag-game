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

import handin  # noqa: E402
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
        app = DEMO / "android/app/src/main/java/nl/pe1mew/ctfdemo"
        sources = [app / "Ntag424.java", app / "Capture.java", app / "HandIn.java", DEMO / "tests/PhoneRunner.java"]
        subprocess.run([tool("javac"), "-d", folder, *map(str, sources)], check=True)
        self.process = subprocess.Popen([tool("java"), "-cp", folder, "PhoneRunner"], text=True,
                                        stdin=subprocess.PIPE, stdout=subprocess.PIPE)

    def _say(self, text):
        self.process.stdin.write(text + "\n")
        self.process.stdin.flush()

    def reset(self):
        self._say("newphone")

    def ask(self, text):
        self._say(text)
        return self.process.stdout.readline().strip()

    def hand_in(self, master, phone_id="0102030405060708", keys="", **link):
        """One hand-in over a simulated Bluetooth connection."""
        self._say(f"handin {json.loads(master.setup_text())['hik']} {phone_id} {keys}".strip())
        self._say("connect")
        return handin.receive(master, SimLink(self, **link))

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


class SimLink:
    """Bluetooth connection that can break before or after any request."""

    def __init__(self, phone, cut=None, after=False, receipt_size=20):
        self.phone, self.cut, self.after, self.receipt_size = phone, cut, after, receipt_size
        self.count, self.answer = 0, ""

    def _request(self, text):
        self.count += 1
        if self.count == self.cut and not self.after:
            raise ConnectionError
        answer = self.phone.ask(text)
        if self.count == self.cut:
            raise ConnectionError
        return answer

    def read_chunk(self, number):
        return bytes.fromhex(self._request(f"chunk {number}")[1:])

    def write_receipt(self, data):
        self.answer = self._request(f"receipt {data.hex()}")
        if self.answer.startswith("bad"):
            raise handin.HandInError(self.answer)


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


def test_hand_in(new_master, phone):
    def tokens(master, count):
        phone.reset()
        for _ in range(count):
            master.state["counter"] += 1
            phone._say("token " + master._sign_token(bytes(7), master.state["counter"]).hex())

    master = new_master("handin")
    tokens(master, 12)
    results = phone.hand_in(master)
    expect("12 tokens handed in and counted", [r[2] for r in results] == [handin.COUNTED] * 12
           and len(master.received()) == 12)
    stored = [bytes.fromhex(t["token"]) for t in master.received().values()]
    phone.reset()
    phone._say(f"token {stored[0].hex()}")
    expect("same token from another phone is not counted again",
           phone.hand_in(master, "0909090909090909")[0][2] == handin.ALREADY_COUNTED and len(master.received()) == 12)
    forged = bytearray(stored[1])
    forged[5] = 200
    phone.reset()
    phone._say(f"token {forged.hex()}")
    expect("forged token refused", phone.hand_in(master)[0][2] == handin.REFUSED and len(master.received()) == 12)

    tokens(master, 1)
    stranger = new_master("stranger")
    phone._say(f"handin {json.loads(master.setup_text())['hik']} 0102030405060708")
    phone._say("connect")
    expect("another Master can't read the hand-in", "decrypted" in refuses_hand_in(stranger, SimLink(phone)))
    expect("a made-up receipt is refused", phone.ask("receipt 00000001" + "00" * 40).startswith("bad"))

    runs = 0
    for after in (False, True):
        for cut in range(1, 100):
            tokens(master, 12)
            before = len(master.received())
            try:
                phone.hand_in(master, cut=cut, after=after)
                break
            except ConnectionError:
                runs += 1
            if phone.ask("count") == "0":  # the phone has the receipt; only the Master missed that
                if len(master.received()) != before + 12:
                    expect(f"hand-in cut at {cut}, after={after}", False, "phone dropped uncounted tokens")
                continue
            results = phone.hand_in(master)
            if [r[2] for r in results] != [handin.COUNTED] * 12 or len(master.received()) != before + 12:
                expect(f"hand-in cut at {cut}, after={after}", False, str(results))
    expect(f"hand-in recovers from {runs} interruptions and counts every token once", runs > 10)


def refuses_hand_in(master, link):
    try:
        handin.receive(master, link)
    except handin.HandInError as exc:
        return str(exc)
    return ""


def test_examples(phone, folder):
    """The worked examples in examples.json must match both the Master's and the app's code."""
    examples = json.loads((DEMO / "tests/examples.json").read_text())
    path = Path(folder) / "examples" / "keys.json"
    path.parent.mkdir()
    path.write_text(json.dumps(examples["master"]))
    master = core.Master(path, say=lambda text: None)
    token = bytes.fromhex(examples["token"])
    ok = (master.setup_text() == examples["setup_qr"]
          and all(master.card_key(token[10:17], n).hex() == k for n, k in enumerate(examples["card_keys"]))
          and master._token_valid(token))
    phone.reset()
    phone._say(f"token {token.hex()}")
    keys = examples["hand_in"]["phone_private_key"] + " " + examples["hand_in"]["phone_public_key"]
    phone._say(f"handin {json.loads(master.setup_text())['hik']} {examples['hand_in']['phone_id']} {keys}")
    phone._say("connect")
    ok = ok and phone.ask("chunk 0")[1:] == examples["hand_in"]["message"]
    link = SimLink(phone, receipt_size=500)
    sent = []
    write, link.write_receipt = link.write_receipt, lambda data: (sent.append(data), write(data))
    handin.receive(master, link)
    expect("worked examples match both sides", ok and sent[0].hex() == examples["hand_in"]["receipt"]
           and link.answer.startswith("done"))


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

    test_hand_in(new_master, phone)
    test_examples(phone, folder)
    print("ALL PASSED")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as temporary:
        main(temporary)
