#!/usr/bin/env python3
"""Tests the demo without a reader, card or phone: the Master's code and the app's real card code
work on the same simulated card, with the connection cut at every possible moment.

usage: test_demo.py [path to a JDK | swift] [cards | bluetooth]

With a JDK it tests the Android app's code, and with "swift", on a Mac, that of the iPhone app.

The two parts don't depend on each other, so they can run at the same time.
"""
import json
import subprocess
import sys
import tempfile
from pathlib import Path

DEMO = Path(__file__).resolve().parents[1]
sys.path[:0] = [str(DEMO), str(DEMO / "tests")]

from smartcard.Exceptions import SmartcardException  # noqa: E402

import master_core as core  # noqa: E402  (first: it makes the other modules findable)
import ntag21x  # noqa: E402
import messages  # noqa: E402
from sim_card import FACTORY_FILE, SimCard, SimTag  # noqa: E402

SWIFT = sys.argv[1:2] == ["swift"]
JDK = Path(sys.argv[1]) if len(sys.argv) > 1 and not SWIFT else None
PART = sys.argv[2] if len(sys.argv) > 2 else "all"
FACTORY = [bytes(16)] * 5


def tap(chip):
    card = core.KeyCard.__new__(core.KeyCard)
    card.conn, card.uid = chip, chip.uid
    chip.auth = None
    return card


class Phone:
    def __init__(self, folder):
        self.process = subprocess.Popen(self._swift(folder) if SWIFT else self._java(folder), text=True,
                                        stdin=subprocess.PIPE, stdout=subprocess.PIPE)

    @staticmethod
    def _swift(folder):
        sources = [*(DEMO / "ios/CTFDemo/Core").glob("*.swift"), DEMO / "tests/PhoneRunner.swift"]
        program = str(Path(folder) / "PhoneRunner")
        subprocess.run(["swiftc", "-parse-as-library", "-o", program, *map(str, sources)], check=True)
        return [program]

    @staticmethod
    def _java(folder):
        tool = lambda name: str(JDK / "bin" / name) if JDK else name  # noqa: E731
        app = DEMO / "android/app/src/main/java/nl/pe1mew/ctfdemo"
        sources = [app / f"{name}.java" for name in ("Ntag424", "CardStatus", "Capture", "Exchange", "Identity",
                                                 "GameCard", "Ntag424Card", "Ntag21xCard", "TapGuard")]
        sources.append(DEMO / "tests/PhoneRunner.java")
        subprocess.run([tool("javac"), "-d", folder, *map(str, sources)], check=True)
        return [tool("java"), "-cp", folder, "PhoneRunner"]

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

    def tap(self, master, chip):
        return self._card(f"{'tap21x' if isinstance(chip, SimTag) else 'tap'} {master.token_file_key().hex()} {master.public_key().hex()} {core.TEAM} "
                          f"{chip.uid.hex()}", chip)

    def check(self, chip):
        """What a phone that has not joined sees."""
        return self._card("check21x" if isinstance(chip, SimTag) else "check", chip)

    def _card(self, command, chip):
        chip.auth = None
        self._say(command)
        while (line := self.process.stdout.readline().strip()).startswith("apdu "):
            try:
                if isinstance(chip, SimTag):
                    self._say(chip.phone(bytes.fromhex(line[5:])).hex())
                else:
                    data, sw1, sw2 = chip.transmit(bytes.fromhex(line[5:]))
                    self._say(bytes([*data, sw1, sw2]).hex())
            except SmartcardException:
                self._say("cut")
        return line


GAME_PAGES = set(range(4, 40))  # all pages of a tag that the game may write
LINK = "https://example.org/ctf"


def link_of(message):
    """Reads an NFC message the way a phone does, without using the code that wrote it."""
    flags, type_length, length, kind = message[:4]
    prefixes = {2: "https://www.", 4: "https://"}
    if flags != 0xD1 or type_length != 1 or kind != ord("U") or len(message) != 4 + length:
        return None
    return prefixes[message[4]] + message[5:].decode("ascii")


def test_link(master):
    for wrong in ("http://example.org", "example", "https://exa mple.org", "https://example.org/" + "x" * 30, "https://ex\u00e4mple.org"):
        if not refuses(master.set_found_url, wrong):
            expect(f"refused as a link: {wrong}", False)
    expect("wrong and too long links are refused", master.found_url() == "")
    master.set_found_url(" example.org/ctf ")
    expect("https:// is added", master.found_url() == LINK)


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
    return (chip.file == FACTORY_FILE and chip.files[2] == SimCard().files[2]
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


def test_receipt(master, phone, chip, token_file):
    """A card with a flag's receipt counts as empty, and the receipt stays until a new token is loaded."""
    receipt = core.RECEIPT_FIELDS.pack(0x52, 1, bytes(8), 1, 1, 1798372800, chip.uid) + bytes(64)
    chip.file = (bytes([len(receipt)]) + receipt).ljust(128, b"\0")
    with_receipt = chip.file
    phone.reset()
    line = phone.tap(master, chip)
    expect("phone treats a card with a receipt as empty, and leaves it",
           line.startswith("refused This card is empty") and chip.file == with_receipt, line)
    phone._say(f"pending {chip.uid.hex()} {token_file[1:90].hex()}")
    first, second = phone.tap(master, chip), phone.tap(master, chip)
    expect("a token that the flag took is not claimed by an earlier broken tap",
           first == second and first.endswith("collected 0"), first)
    master.load_token(tap(chip))
    expect("a new token replaces the receipt, which the Master keeps",
           chip.file[0] == core.TOKEN_SIZE and receipt.hex() in master.state["receipts"])
    chip.file = bytes([50]) + bytes(127)
    line = phone.tap(master, chip)
    expect("unknown contents are refused and left alone", line.startswith("refused The card holds")
           and "unknown" in refuses(master.load_token, tap(chip)) and chip.file == bytes([50]) + bytes(127), line)
    phone.reset()
    chip.file = token_file
    phone.tap(master, chip)


def test_keys(new_master):
    """The card itself keeps a phone from doing what only the Master may do."""
    master, chip = new_master("keys"), SimCard()
    master.onboard(tap(chip))
    phone_key = core._cmac(master.token_file_key(), b"\x01" + chip.uid + bytes([3]))
    card = tap(chip)
    card.select()
    card.login(3, phone_key)
    expect("a phone can't change a card's keys", "919D" in refuses(card.change_key, 1, bytes(16), bytes(16), 9))
    card.select()
    card.login(3, phone_key)
    expect("a phone can't change access rights",
           "919D" in refuses(card._secure, 0x5F, bytes([2]), core.FACTORY_SETTINGS))
    others = [core._cmac(master.token_file_key(), b"\x01" + chip.uid + bytes([n])) for n in (0, 1, 2, 4)]
    expect("the token file key gives no other card key", not set(others) & set(chip.keys))

    old = SimCard("04AABBCCDDEE11")
    entry = {"factory_versions": [1] * 5, "factory_status": "000000"}
    master.state["cards"][old.uid.hex()] = entry
    old.keys = [master.card_key(old.uid, n) for n in range(5)]
    old.versions, old.file = [0x42] * 5, core.EMPTY
    old.settings[2] = core.GAME_SETTINGS
    expect("a card from the older version gets no token", "older version" in refuses(master.load_token, tap(old)))
    master.reset(tap(old))
    expect("a card from the older version can be restored", old.keys == FACTORY and factory_new(old))


def test_restore_unfinished(new_master):
    """A card whose onboarding broke off must be restored completely, also if none of its keys was replaced yet."""
    master, runs = new_master("unfinished"), 0
    master.set_found_url(LINK)
    for after in (False, True):
        for cut in range(1, 200):
            chip = SimCard()
            if not interrupted(chip, lambda: master.onboard(tap(chip)), cut, after):
                master.reset(tap(chip))
                break
            runs += 1
            master.reset(tap(chip))
            if not (factory_new(chip) and chip.keys == FACTORY and chip.versions == [1] * 5 and not chip.failed_logins
                    and not master.state["cards"]):
                expect(f"restoring after onboarding was cut at {cut}, after={after}", False)
    expect(f"a card is restored completely after {runs} interruptions of onboarding", runs > 100)

    chip = SimCard()
    chip.file = b"\5hello".ljust(128, b"\0")
    before = chip.file, dict(chip.files), dict(chip.settings)
    refused = refuses(master.onboard, tap(chip))
    master.reset(tap(chip))
    expect("restoring leaves the contents of another app alone", "not empty" in refused
           and before == (chip.file, chip.files, chip.settings) and not master.state["cards"])


def test_ntag21x(new_master, phone, kind):
    """NTAG213, 215 or 216 tags, next to NTAG424 cards in the same game."""
    master, tag, card = new_master(f"ntag{kind}"), SimTag(kind=kind), SimCard()
    original = bytes(tag.memory)
    print(f"--- NTAG{kind}")
    master.set_found_url(LINK)
    phone.reset()
    expect("a new tag is not a game card", phone.check(tag) == "Not a game card")
    expect("a tag needs onboarding first", "not onboarded" in refuses(master.load_token, tap(tag)))
    master.onboard(tap(tag))
    master.onboard(tap(card))
    data = bytes(tag.memory[16:60])
    expect("any phone sees the link for lost and found", data[0] == 3 and link_of(data[2:2 + data[1]]) == LINK
           and data[2 + data[1]] == 0xFE)
    master.set_found_url("")
    master.onboard(tap(tag))
    expect("onboarding again changes the link: now none", tag.memory[16:20] == bytes.fromhex("0300FE00"))
    longest = "https://" + "abcdef.nl/" + "x" * 26
    master.set_found_url(longest)
    master.onboard(tap(tag))
    data = bytes(tag.memory[16:60])
    expect("the longest link just fits", link_of(data[2:2 + data[1]]) == longest and data[43] == 0xFE
           and tag.memory[60:64] == ntag21x.MARK + b"\x01")
    master.set_found_url(LINK)
    master.onboard(tap(tag))
    expect("any phone sees: team A, empty (tag)", phone.check(tag) == "Team A, empty")
    master.load_token(tap(tag))
    master.load_token(tap(card))
    expect("both kinds of card carry a token", phone.check(tag) == phone.check(card) == "Team A, carries a token")
    expect("a full tag gets no second token", "already carries" in refuses(master.load_token, tap(tag)))
    loaded = bytes(tag.memory)
    lines = phone.tap(master, tag), phone.tap(master, card)
    expect("one phone takes the tokens of both", all(x.startswith("ok") for x in lines)
           and lines[1].endswith("collected 2"), " / ".join(lines))
    expect("both are empty after that", phone.check(tag) == phone.check(card) == "Team A, empty")
    tag.memory[:] = loaded
    line = phone.tap(master, tag)
    expect("a token put back on the tag is refused", line.startswith("refused This token was already"), line)
    other = SimTag("04DD11BB22CC44", kind)
    master.onboard(tap(other))
    other.memory[4 * 16:4 * 40] = loaded[4 * 16:4 * 40]
    line = phone.tap(master, other)
    expect("a token copied to another tag is refused", line.startswith("refused The token was copied"), line)
    copy = SimTag("04FF11BB22CC66", kind)
    copy.memory[4 * 15:4 * 40] = loaded[4 * 15:4 * 40]
    copy.written.clear()
    expect("a tag that is a full copy of another can't be onboarded as it is",
           "restore it first" in refuses(master.onboard, tap(copy)) and not copy.written)
    for cut in range(1, 200):
        again = SimTag("04FF11BB22CC66", kind)
        again.memory[4 * 15:4 * 40] = loaded[4 * 15:4 * 40]
        if not interrupted(again, lambda: master.reset(tap(again)), cut, "erased"):
            break
        master.reset(tap(again))
        if any(again.memory[4 * 15:4 * 40]):
            expect(f"clearing a copy, cut at {cut}", False)
    master.reset(tap(copy))
    expect("but it can be cleared", not any(copy.memory[4 * 15:4 * 40]) and phone.check(copy) == "Not a game card"
           and copy.written <= GAME_PAGES)
    master.onboard(tap(copy))
    expect("and then onboarded", phone.check(copy) == "Team A, empty")
    changed = bytearray(loaded)
    changed[4 * 17 + 5] ^= 1
    tag.memory[:] = changed
    line = phone.tap(master, tag)
    expect("a changed token on a tag is refused", line.startswith("refused The signature"), line)
    master.reset(tap(tag))
    expect("restoring a tag puts everything back", tag.memory == original)
    expect("locks, settings and password were never written", tag.written <= GAME_PAGES)
    if not SWIFT:  # an iPhone reads one card each time the player presses the button
        # Found and lost times as measured on a Galaxy S23 with a tag that was held against it.
        line = phone.ask("guard e1@0@490 e1@723@1513 e1@1742@2112 e1@2551@3961 e1@4409@5179")
        expect("a held tag that is lost for a moment is one tap", line == "tap held held held held", line)
        line = phone.ask("guard e1@0@400 e2@700@900 e1@1200@1300 e1@2900@3000")
        expect("another card, or the same one after a while, is a new tap", line == "tap tap tap tap", line)
    locked = SimTag("04EE11BB22CC55", kind)
    locked.memory[10] = 0x0F
    expect("a locked tag is refused", "locked" in refuses(master.onboard, tap(locked)))
    protected = SimTag("04EE11BB22CC56", kind)
    protected.memory[4 * SimTag.SIZES[kind][2] + 3] = 20
    expect("a tag with a password is refused", f"this NTAG{kind} has a password" in refuses(master.onboard, tap(protected)))
    unknown = SimTag("04EE11BB22CC57", kind)
    unknown.memory[14] = 0x20
    expect("a tag of another size is refused", "unknown kind" in refuses(master.onboard, tap(unknown)))
    classic = SimTag(kind=kind)
    classic.getATR = lambda: list(bytes.fromhex("3B8F8001804F0CA000000306030001000000006A"))
    expect("MIFARE Classic is refused", "MIFARE Classic 1K" in refuses(master.onboard, tap(classic)))

    runs = 0
    for after in (False, True, "erased"):
        for action in ("onboard", "load_token", "reset"):
            for cut in range(1, 300):
                tag = SimTag(kind=kind)
                if action != "onboard":
                    master.onboard(tap(tag))
                before = master.state["counter"]
                if not interrupted(tag, lambda: getattr(master, action)(tap(tag)), cut, after):
                    break
                runs += 1
                if action == "load_token":
                    seen = phone.check(tag)
                    phone.reset()
                    if seen == "Team A, carries a token" and not phone.tap(master, tag).startswith("ok"):
                        expect(f"load cut at {cut}, after={after}: a false token", False)
                    if seen == "Team A, carries a token":
                        master.state["cards"].clear()
                        master.state["pending"].clear()
                        continue
                retry = refuses(getattr(master, action), tap(tag))
                ok = {"onboard": not retry and phone.check(tag) == "Team A, empty",
                      "load_token": tag.memory[4 * 16] == core.TOKEN_SIZE and master.state["counter"] == before + 1,
                      "reset": not retry and bytes(tag.memory) == original}[action]
                if not ok:
                    expect(f"tag {action} cut at {cut}, after={after}", False, retry)
                master.state["cards"].clear()
                master.state["pending"].clear()
    expect(f"Master recovers from {runs} interruptions with a tag", runs > 100)

    runs = 0
    for after in (False, True, "erased"):
        for cut in range(1, 50):
            tag = SimTag(kind=kind)
            master.onboard(tap(tag))
            master.load_token(tap(tag))
            phone.reset()
            tag.cut, tag.cut_after = tag.count + cut, after
            first = phone.tap(master, tag)
            reached, tag.cut = tag.count >= tag.cut, None
            if not reached:
                break
            runs += 1
            second = phone.tap(master, tag)
            if not (first.startswith("again") and second.startswith("ok") and second.endswith("collected 1")
                    and phone.check(tag) == "Team A, empty"):
                expect(f"phone with tag cut at {cut}, after={after}", False, f"{first} / {second}")
            master.state["cards"].clear()
    expect(f"phone recovers from {runs} interruptions with a tag, and counts once", runs > 10)


def test_joining(new_master, phone):
    hunter, collector = messages.HUNTER, messages.COLLECTOR
    master = new_master("joining")
    qr = master.setup_text(hunter)
    phone.reset()
    expect("the QR holds no card key", master.state["card_master_key"] not in qr
           and master.token_file_key().hex() not in qr)
    link = SimLink(phone)
    setup = json.loads(qr)
    phone._say(f"join {setup['mk']} {setup['inv']} {hunter}")
    phone._say("connect")
    messages.receive(master, link)
    expect("a phone joins and gets its grant and the token file key", phone.ask("grant") != "none"
           and link.answer == f"done joined {master.token_file_key().hex()}")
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


def test_refusals(new_master, phone):
    """The phone hears why it is refused, and keeps its tokens."""
    master, stranger = new_master("refusing"), new_master("other")

    def told(func):
        """What the phone hears: the last answer on a link where the Master gives an error."""
        phone._say(f"handin {messages.public_bytes(master.master_key()).hex()}")
        phone._say("connect")
        link = SimLink(phone)
        try:
            func(link)
        except (messages.MessageError, OSError):
            return link.answer
        return "no error"

    phone.reset()
    phone.join(stranger, messages.HUNTER)
    give_tokens(phone, master, 2)
    answer = told(lambda link: messages.receive(master, link))
    expect("told: no valid grant", answer == f"done refusal {messages.NO_GRANT}", answer)
    phone.join(master, messages.HUNTER)
    stolen = phone.ask("grant")
    phone.reset()
    phone.ask(f"grant {stolen}")
    give_tokens(phone, master, 2)
    answer = told(lambda link: messages.receive(master, link))
    expect("told: not signed by this phone", answer == f"done refusal {messages.NOT_SIGNED}", answer)
    answer = told(lambda link: messages.receive(stranger, link))
    expect("told, without encryption: not readable", answer == f"notice {messages.NOT_READABLE}", answer)

    phone.reset()
    phone.join(master, messages.HUNTER)
    give_tokens(phone, master, 2)
    count = master.count_tokens

    def broken(*_):
        raise OSError("disk full")
    master.count_tokens = broken
    answer = told(lambda link: messages.receive(master, link))
    master.count_tokens = count
    expect("told: the Master has a problem", answer == f"done refusal {messages.MASTER_PROBLEM}", answer)
    expect("after every refusal the tokens are still there, and count later", phone.ask("count") == "2"
           and phone.hand_in(master) == [messages.COUNTED] * 2)

    give_tokens(phone, master, 1)
    phone._say(f"handin {messages.public_bytes(master.master_key()).hex()}")
    sent = []
    for _ in range(2):
        phone._say("connect")
        link = SimLink(phone, answer_size=500)
        link.write_answer = lambda data: sent.append(data)
        messages.receive(master, link)
    expect("two answers to the same message never look the same", sent[0][4:16] != sent[1][4:16]
           and sent[0][16:] != sent[1][16:])


def test_tag_example(master, phone, examples):
    """The pages in the example, written by the Master and read by the app."""
    example, token = examples["ntag21x"], bytes.fromhex(examples["token"])
    tag = SimTag(examples["card_uid"])
    used = slice(4 * ntag21x.GAME, 4 * (ntag21x.BODY + ntag21x.BODY_PAGES))
    tag.memory[used] = bytes(4 * (2 + ntag21x.BODY_PAGES))
    ntag21x.prepare(tap(tag), core.TEAM)
    empty = tag.memory[used].hex()
    ntag21x.write_token(tap(tag), token)
    expect("examples: NTAG21x pages are what the Master writes",
           (empty, tag.memory[used].hex()) == (example["empty"], example["with_token"]))
    phone.reset()
    seen = []
    for name in ("empty", "with_receipt", "with_token"):
        tag.memory[used] = bytes.fromhex(example[name])
        seen.append(phone.check(tag))
    line = phone.tap(master, tag)
    expect("examples: NTAG21x pages are what the app reads", line.startswith("ok Team 1, token number 7")
           and seen == ["Team A, empty", "Team A, empty", "Team A, carries a token"], line)
    tag.memory[used] = bytes.fromhex(example["with_receipt"])
    line = phone.tap(master, tag)
    expect("examples: a receipt on an NTAG21x stays there", line.startswith("refused This card is empty")
           and tag.memory[used].hex() == example["with_receipt"], line)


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
           and master.token_file_key().hex() == examples["token_file_key"]
           and all(master.card_key(token[10:17], n).hex() == k for n, k in enumerate(examples["card_keys"]))
           and master._token_valid(token) and master.grant_valid(bytes.fromhex(examples["grant"])))
    test_tag_example(master, phone, examples)
    if SWIFT:  # on Android this part is in the screen, which can't run here
        used = " ".join(["2 1", setup["pub"], setup["mk"], setup["inv"]])
        wrong = [json.dumps({**setup, **change}) for change in
                 ({"ctfdemo": 4}, {"role": 3}, {"inv": "00"}, {"pub": "04" + "00" * 64}, {"mk": "zz"})]
        expect("examples: the setup QR is read, and a wrong one refused",
               phone.ask("setup " + examples["setup_qr"]) == used
               and all(phone.ask("setup " + text) == "wrong" for text in [*wrong, "hello"]))
    for name in ("join", "hand_in"):
        e = examples[name]
        phone._say(f"fixed {setup['mk']} {e['content']} {e['signature']} {e['message_private_key']} "
                   f"{e['message_public_key']}")
        same = phone.ask("chunk 0")[1:] == e["message"]
        message = messages.Message(master.master_key(), bytes.fromhex(e["message"])[4:])
        nonce = bytes.fromhex(e["answer"])[4:16]
        answer = (b"\0\0\0\1" + message.seal_answer(bytes.fromhex(e["answer_plain"]), nonce)).hex()
        phone._say("connect")
        refusal = phone.ask(f"answer {e['refusal']}")
        expect(f"examples: {name} matches both sides", same and answer == e["answer"]
               and refusal == f"done refusal {messages.NO_GRANT}"
               and message.content.hex() == e["content"]
               and message.signed_by(bytes.fromhex(examples["phone_public_key"])))


def main(folder):
    def new_master(name):
        master = core.Master(Path(folder) / name / "keys.json", say=lambda text: None)
        master.create_keys()
        return master

    phone = Phone(folder)
    if PART in ("all", "cards"):
        test_cards(new_master, phone)
        test_keys(new_master)
        test_restore_unfinished(new_master)
        for kind in (213, 215, 216):
            test_ntag21x(new_master, phone, kind)
    if PART in ("all", "bluetooth"):
        test_joining(new_master, phone)
        test_hand_in(new_master, phone)
        test_refusals(new_master, phone)
        test_examples(phone, folder)
    print("ALL PASSED" if PART == "all" else f"ALL PASSED ({PART})")


def test_cards(new_master, phone):
    master, chip = new_master("a"), SimCard()
    test_link(master)
    master.set_found_url(LINK)
    expect("existing keys are not overwritten", refuses(master.create_keys))
    expect("token refused on a new card", refuses(master.load_token, tap(chip)))
    line = phone.tap(master, chip)
    expect("phone refuses a new card", line.startswith("refused"), line)

    master.onboard(tap(chip))
    expect("all five keys are replaced and different", len(set(chip.keys)) == 5 and bytes(16) not in chip.keys)
    expect("factory contents are cleared", chip.file == core.EMPTY)
    expect("any phone sees: team A, empty", phone.check(chip) == "Team A, empty")
    data = chip.files[2]
    expect("any phone sees the link for lost and found", link_of(data[2:2 + int.from_bytes(data[:2])]) == LINK
           and data[253:] == bytes([1, 1, 1]))
    chip.auth = None
    expect("nobody can change the status without a login",
           "919D" in refuses(tap(chip)._native, 0x8D, bytes([2, 255, 0, 0, 1, 0, 0, 2])))
    line = phone.tap(master, chip)
    expect("phone refuses an empty card", line.startswith("refused This card is empty"), line)

    master.load_token(tap(chip))
    saved = chip.file
    before = bytes(chip.files[2]), saved, list(chip.keys)
    expect("any phone sees: team A, carries a token", phone.check(chip) == "Team A, carries a token")
    expect("checking a card changes nothing", before == (chip.files[2], chip.file, chip.keys))
    expect("second token on a full card refused", refuses(master.load_token, tap(chip)))
    line = phone.tap(master, chip)
    expect("phone takes and verifies the token", line.startswith("ok") and chip.file == core.EMPTY, line)
    expect("the status is empty again after that", phone.check(chip) == "Team A, empty")
    expect("a card that is not prepared is not a game card", phone.check(SimCard()) == "Not a game card")
    chip.files[2] = chip.files[2][:253] + bytes([1, 1, 77])
    expect("an unknown status is not guessed", phone.check(chip) == "Game card, unknown status")
    chip.files[2] = chip.files[2][:253] + bytes([1, 1, 2])
    phone.tap(master, chip)
    expect("a wrong status is corrected by the next game app", phone.check(chip) == "Team A, empty")
    test_receipt(master, phone, chip, saved)
    chip.file = saved
    line = phone.tap(master, chip)
    expect("same token put back is refused", line.startswith("refused This token was already"), line)

    chip.file = core.EMPTY
    master.load_token(tap(chip))
    good = chip.file
    chip.file = good[:5] + bytes([good[5] ^ 1]) + good[6:]
    line = phone.tap(master, chip)
    expect("changed token refused and left on the card",
           line.startswith("refused The signature") and chip.file != core.EMPTY, line)
    other = SimCard("04AABBCCDDEEFF")
    master.onboard(tap(other))
    other.file = good
    line = phone.tap(master, other)
    expect("token copied to another card refused", line.startswith("refused The token was copied"), line)
    stranger = new_master("b")
    line = phone.tap(stranger, chip)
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
                          and chip.files[2][253:] == bytes([1, 1, core.CARD_EMPTY])
                          and link_of(chip.files[2][2:2 + chip.files[2][1]]) == LINK)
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
            first = phone.tap(master, chip)
            reached, chip.cut = chip.count >= chip.cut, None
            if not reached:
                break
            runs += 1
            second = phone.tap(master, chip)
            # Losing the card while only the status is written doesn't matter: the token is in.
            ok = (first.startswith("again") and second.startswith("ok")) or (
                first.startswith("ok") and second.startswith("refused This card is empty"))
            if not (ok and second.endswith("collected 1") and chip.file == core.EMPTY
                    and phone.check(chip) == "Team A, empty"):
                expect(f"phone cut at {cut}, after={after}", False, f"{first} / {second}")
            master.state["cards"].clear()
    expect(f"phone recovers from {runs} interruptions and counts the token once", runs > 10)



if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as temporary:
        main(temporary)
