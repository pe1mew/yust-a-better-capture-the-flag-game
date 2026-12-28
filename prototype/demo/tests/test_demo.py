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
import messages  # noqa: E402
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
        sources = [app / f"{name}.java" for name in ("Ntag424", "CardStatus", "Capture", "Exchange", "Identity")]
        sources.append(DEMO / "tests/PhoneRunner.java")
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

    def join(self, master, role, setup=None, **link):
        """Join over a simulated Bluetooth connection. True if the Master accepted the phone."""
        setup = json.loads(setup or master.setup_text(role))
        self._say(f"join {setup['mk']} {setup['inv']} {role}")
        self._say("connect")
        return messages.receive(master, SimLink(self, **link))[1] is not None

    def hand_in(self, master, **link):
        """Hand in over a simulated connection. Returns the status per token."""
        self._say(f"handin {messages.public_bytes(master.master_key()).hex()}")
        self._say("connect")
        return [r[2] for r in messages.receive(master, SimLink(self, **link))[2]]

    def tap(self, setup_text, chip):
        setup = json.loads(setup_text)
        chip.auth = None
        return self._card(f"tap {setup['cmk']} {setup['pub']} {setup['team']} {chip.uid.hex()}", chip)

    def check(self, chip):
        """What a phone that has not joined sees."""
        return self._card("check", chip)

    def _card(self, command, chip):
        chip.auth = None
        self._say(command)
        while (line := self.process.stdout.readline().strip()).startswith("apdu "):
            try:
                data, sw1, sw2 = chip.transmit(bytes.fromhex(line[5:]))
                self._say(bytes([*data, sw1, sw2]).hex())
            except SmartcardException:
                self._say("cut")
        return line


class SimLink:
    """Bluetooth connection that can break before or after any request."""

    def __init__(self, phone, cut=None, after=False, answer_size=20):
        self.phone, self.cut, self.after, self.answer_size = phone, cut, after, answer_size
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

    def write_answer(self, data):
        self.answer = self._request(f"answer {data.hex()}")
        if self.answer.startswith("bad"):
            raise messages.MessageError(self.answer)


def expect(label, ok, detail=""):
    print(f"{'PASS' if ok else 'FAIL'}: {label}" + (f"  [{detail}]" if detail else ""))
    if not ok:
        sys.exit(1)


def factory_new(chip):
    """Contents and access settings are as on a new card."""
    return (chip.file == FACTORY_FILE and chip.files[2] == bytes(256)
            and chip.settings == SimCard().settings)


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


def give_tokens(phone, master, count):
    """Put new, valid tokens of the hunted team on the phone."""
    for _ in range(count):
        master.state["counter"] += 1
        phone._say("token " + master._sign_token(bytes(7), master.state["counter"]).hex())


def fails(func, *args, **options):
    try:
        func(*args, **options)
    except messages.MessageError as exc:
        return str(exc)
    return ""


def test_joining(new_master, phone):
    hunter, collector = messages.HUNTER, messages.COLLECTOR
    master = new_master("joining")
    qr = master.setup_text(hunter)
    phone.reset()
    expect("a phone joins and gets its grant", phone.join(master, hunter, qr) and phone.ask("grant") != "none")
    phone.reset()
    expect("a used QR is refused for a second phone", not phone.join(master, hunter, qr)
           and phone.ask("grant") == "none")
    old = master.setup_text(hunter)
    master.setup_text(hunter)
    expect("an older QR that was replaced is refused", not phone.join(master, hunter, old))
    changed = json.loads(master.setup_text(collector))
    changed["role"] = hunter
    expect("a QR can't be changed to another role",
           "not for this phone" in fails(phone.join, master, hunter, json.dumps(changed)))

    runs = 0
    for after in (False, True):
        for cut in range(1, 50):
            phone.reset()
            qr = master.setup_text(hunter)
            try:
                phone.join(master, hunter, qr, cut=cut, after=after)
                break
            except ConnectionError:
                runs += 1
            if not (phone.join(master, hunter, qr) and master.grant_valid(bytes.fromhex(phone.ask("grant")))):
                expect(f"joining cut at {cut}, after={after}", False)
    expect(f"joining recovers from {runs} interruptions with the same QR", runs > 10)


def test_hand_in(new_master, phone):
    hunter, collector = messages.HUNTER, messages.COLLECTOR
    counted, already, refused = messages.COUNTED, messages.ALREADY_COUNTED, messages.REFUSED
    master = new_master("handin")

    def new_phone(role, tokens=()):
        phone.reset()
        phone.join(master, role)
        for token in tokens:
            phone._say(f"token {token.hex()}")

    new_phone(collector)
    give_tokens(phone, master, 12)
    expect("a collector hands in 12 tokens: delivered", phone.hand_in(master) == [counted] * 12
           and master.score() == (12, 0))
    stored = [bytes.fromhex(t["token"]) for t in master.state["received"].values()]
    new_phone(collector, stored[:1])
    expect("a second collector can't count the same token", phone.hand_in(master) == [already]
           and master.score() == (12, 0))
    new_phone(hunter, stored[:1])
    expect("capture beats collect", phone.hand_in(master) == [counted] and master.score() == (11, 1))
    new_phone(collector, stored[:1])
    expect("collect doesn't beat capture", phone.hand_in(master) == [already] and master.score() == (11, 1))
    forged = bytearray(stored[1])
    forged[5] = 200
    new_phone(hunter, [bytes(forged)])
    expect("forged token refused", phone.hand_in(master) == [refused] and master.score() == (11, 1))

    new_phone(hunter)
    stolen = phone.ask("grant")
    phone.reset()
    phone.ask(f"grant {stolen}")
    give_tokens(phone, master, 1)
    expect("a stolen grant is useless without the phone's key", "not signed" in fails(phone.hand_in, master))
    fields = bytearray.fromhex(stolen)
    fields[7:72] = bytes.fromhex(phone.ask("key"))
    phone.ask(f"grant {fields.hex()}")
    expect("a changed grant is refused", "no valid grant" in fails(phone.hand_in, master))
    stranger = new_master("stranger")
    phone.join(stranger, hunter)
    expect("a grant from another Master is refused", "no valid grant" in fails(phone.hand_in, master))
    phone._say(f"handin {messages.public_bytes(master.master_key()).hex()}")
    phone._say("connect")
    expect("another Master can't read the hand-in", "decrypted" in fails(messages.receive, stranger, SimLink(phone)))
    expect("a made-up receipt is refused", phone.ask("answer 00000001" + "00" * 40).startswith("bad"))

    runs = 0
    for after in (False, True):
        for cut in range(1, 100):
            new_phone(hunter)
            give_tokens(phone, master, 12)
            before = master.score()[1]
            try:
                phone.hand_in(master, cut=cut, after=after)
                break
            except ConnectionError:
                runs += 1
            # If the phone has the receipt, only the Master missed that, and there is nothing to repeat.
            ok = phone.ask("count") == "0" or phone.hand_in(master) == [counted] * 12
            if not ok or master.score()[1] != before + 12:
                expect(f"hand-in cut at {cut}, after={after}", False)
    expect(f"hand-in recovers from {runs} interruptions and counts every token once", runs > 10)


def test_examples(phone, folder):
    """The worked examples in examples.json must match both the Master's and the app's code."""
    examples = json.loads((DEMO / "tests/examples.json").read_text())
    path = Path(folder) / "examples" / "keys.json"
    path.parent.mkdir()
    path.write_text(json.dumps(examples["master"]))
    master = core.Master(path, say=lambda text: None)
    token = bytes.fromhex(examples["token"])
    setup = json.loads(examples["setup_qr"])
    expect("examples: keys, token and grant", master.public_key().hex() == setup["pub"]
           and messages.public_bytes(master.master_key()).hex() == setup["mk"]
           and all(master.card_key(token[10:17], n).hex() == k for n, k in enumerate(examples["card_keys"]))
           and master._token_valid(token) and master.grant_valid(bytes.fromhex(examples["grant"])))
    for name in ("join", "hand_in"):
        e = examples[name]
        phone._say(f"fixed {setup['mk']} {e['content']} {e['signature']} {e['message_private_key']} "
                   f"{e['message_public_key']}")
        same = phone.ask("chunk 0")[1:] == e["message"]
        message = messages.Message(master.master_key(), bytes.fromhex(e["message"])[4:])
        answer = (b"\0\0\0\1" + message.seal_answer(bytes.fromhex(e["answer_plain"]))).hex()
        expect(f"examples: {name} matches both sides", same and answer == e["answer"]
               and message.content.hex() == e["content"]
               and message.signed_by(bytes.fromhex(examples["phone_public_key"])))


def main(folder):
    def new_master(name):
        master = core.Master(Path(folder) / name / "keys.json", say=lambda text: None)
        master.create_keys()
        return master

    phone, master = Phone(folder), new_master("a")
    chip = SimCard()
    expect("existing keys are not overwritten", refuses(master.create_keys))
    expect("token refused on a new card", refuses(master.load_token, tap(chip)))
    line = phone.tap(master.setup_text(messages.HUNTER), chip)
    expect("phone refuses a new card", line.startswith("refused"), line)

    master.onboard(tap(chip))
    expect("all five keys are replaced and different", len(set(chip.keys)) == 5 and bytes(16) not in chip.keys)
    expect("factory contents are cleared", chip.file == core.EMPTY)
    expect("any phone sees: team A, empty", phone.check(chip) == "Team A, empty")
    chip.auth = None
    expect("nobody can change the status without a login",
           "919D" in refuses(tap(chip)._native, 0x8D, bytes([2, 255, 0, 0, 1, 0, 0, 2])))
    line = phone.tap(master.setup_text(messages.HUNTER), chip)
    expect("phone refuses an empty card", line.startswith("refused This card is empty"), line)

    master.load_token(tap(chip))
    saved = chip.file
    before = bytes(chip.files[2]), saved, list(chip.keys)
    expect("any phone sees: team A, carries a token", phone.check(chip) == "Team A, carries a token")
    expect("checking a card changes nothing", before == (chip.files[2], chip.file, chip.keys))
    expect("second token on a full card refused", refuses(master.load_token, tap(chip)))
    line = phone.tap(master.setup_text(messages.HUNTER), chip)
    expect("phone takes and verifies the token", line.startswith("ok") and chip.file == core.EMPTY, line)
    expect("the status is empty again after that", phone.check(chip) == "Team A, empty")
    expect("a card that is not prepared is not a game card", phone.check(SimCard()) == "Not a game card")
    chip.files[2] = chip.files[2][:253] + bytes([1, 1, 77])
    expect("an unknown status is not guessed", phone.check(chip) == "Game card, unknown status")
    chip.files[2] = chip.files[2][:253] + bytes([1, 1, 2])
    phone.tap(master.setup_text(messages.HUNTER), chip)
    expect("a wrong status is corrected by the next game app", phone.check(chip) == "Team A, empty")
    chip.file = saved
    line = phone.tap(master.setup_text(messages.HUNTER), chip)
    expect("same token put back is refused", line.startswith("refused This token was already"), line)

    chip.file = core.EMPTY
    master.load_token(tap(chip))
    good = chip.file
    chip.file = good[:5] + bytes([good[5] ^ 1]) + good[6:]
    line = phone.tap(master.setup_text(messages.HUNTER), chip)
    expect("changed token refused and left on the card",
           line.startswith("refused The signature") and chip.file != core.EMPTY, line)
    other = SimCard("04AABBCCDDEEFF")
    master.onboard(tap(other))
    other.file = good
    line = phone.tap(master.setup_text(messages.HUNTER), other)
    expect("token copied to another card refused", line.startswith("refused The token was copied"), line)
    stranger = new_master("b")
    line = phone.tap(stranger.setup_text(messages.HUNTER), chip)
    expect("card of another Master refused", line.startswith("refused This card belongs"), line)
    chip.file = good
    master.reset(tap(chip))
    expect("restore brings back factory keys, versions and contents", chip.keys == FACTORY and chip.versions == [1] * 5
           and factory_new(chip))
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
                    ok = (not retry and chip.versions == [0x42] * 5 and chip.file == core.EMPTY
                          and chip.files[2][253:] == bytes([1, 1, core.CARD_EMPTY]))
                elif action == "load_token":
                    ok = chip.file[0] == core.TOKEN_SIZE and master.state["counter"] == before + 1
                    ok = ok and chip.files[2][253:] == bytes([1, 1, core.CARD_CARRIES])
                else:
                    ok = (not retry and chip.keys == FACTORY and chip.versions == [1] * 5
                          and factory_new(chip))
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
            first = phone.tap(master.setup_text(messages.HUNTER), chip)
            reached, chip.cut = chip.count >= chip.cut, None
            if not reached:
                break
            runs += 1
            second = phone.tap(master.setup_text(messages.HUNTER), chip)
            # Losing the card while only the status is written doesn't matter: the token is in.
            ok = (first.startswith("again") and second.startswith("ok")) or (
                first.startswith("ok") and second.startswith("refused This card is empty"))
            if not (ok and second.endswith("collected 1") and chip.file == core.EMPTY
                    and phone.check(chip) == "Team A, empty"):
                expect(f"phone cut at {cut}, after={after}", False, f"{first} / {second}")
            master.state["cards"].clear()
    expect(f"phone recovers from {runs} interruptions and counts the token once", runs > 10)

    test_joining(new_master, phone)
    test_hand_in(new_master, phone)
    test_examples(phone, folder)
    print("ALL PASSED")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as temporary:
        main(temporary)
