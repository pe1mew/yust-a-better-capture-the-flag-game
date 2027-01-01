#!/usr/bin/env python3
"""Tests the hunter's part of the app for the next version against the Python version: reading codes, taking tokens, keeping them, and
handing them in. Bluetooth itself is pretended.

The tests of test_cards.py for taking run again, with the app's Java code as the phone of every hunter and receiver. The leader, the Game
Master and the cards are the Python version. On simulated cards; no phone, reader or card.

usage: test_hunter.py JDK [formats | NTAG424 | NTAG213 | NTAG215 | NTAG216 | blank-NTAG213 ...]   without a part: all of them
"""
import json
import os
import subprocess
import sys
import tempfile
from contextlib import contextmanager
from pathlib import Path
from random import Random

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import test_cards as t  # noqa: E402
from test_cards import END, NOW, START, SimTag, c, cards, expect, record, refused, rules, x  # noqa: E402
from ntag424 import CardError  # noqa: E402
from smartcard.Exceptions import SmartcardException  # noqa: E402

APP = HERE.parent / "android/app/src/main/java/nl/pe1mew/ctfnext"
DEMO_APP = HERE.parents[1] / "android/app/src/main/java/nl/pe1mew/ctfdemo"
CORE = ("Announcement", "Codes", "GameCard", "GameFile", "HandIn", "Incoming", "Joined", "Keys", "Leader", "Message", "Ntag21xCard", "Ntag424", "Ntag424Card",
        "Parts", "Player", "Receiver", "Sender", "Taker", "TapGuard", "TeamCards", "Token", "Visit")
REASONS = {"NOT_GAME": cards.NOT_GAME, "OTHER_GAME": cards.OTHER_GAME, "UNKNOWN": cards.UNKNOWN, "IS_COPY": cards.IS_COPY,
           "NOT_VALID": cards.NOT_VALID, "OWN_TEAM": cards.OWN_TEAM, "OTHER_TEAM": cards.OTHER_TEAM, "TAKEN_BEFORE": cards.TAKEN_BEFORE,
           "EMPTY": cards.EMPTY, "NOT_STARTED": cards.NOT_STARTED, "OVER": cards.OVER, "HAS_TOKEN": cards.HAS_TOKEN,
           "NO_TEAM": cards.NO_TEAM, "LIMIT": cards.LIMIT}
CODE_REASONS = {"NOT_A_CODE": c.NOT_A_CODE, "OTHER_VERSION": c.OTHER_VERSION, "DAMAGED": c.DAMAGED, "WRONG_TIME": c.WRONG_TIME}
MEANINGS = {"SAME": c.SAME, "NEW_LEADER": c.NEW_LEADER, "OLD_LEADER": c.OLD_LEADER, "OTHER": c.OTHER}


class App:
    """The Java program."""

    def __init__(self, jdk, folder):
        sources = [*(APP / f"{name}.java" for name in CORE), *(HERE / f"java/nl/pe1mew/ctfnext/{name}.java" for name in ("AppRunner", "Link"))]
        subprocess.run([f"{jdk}/bin/javac", "-Xlint:all,-serial", "-Werror", "--release", "17", "-d", folder, *map(str, sources)],
                       check=True)
        self.process = subprocess.Popen([f"{jdk}/bin/java", "-cp", folder, "nl.pe1mew.ctfnext.AppRunner"], text=True,
                                        stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        self.commands = 0  # to the card, in the last tap

    def say(self, *words):
        self.process.stdin.write(" ".join(map(str, words)) + "\n")
        self.process.stdin.flush()

    def ask(self, *words):
        self.say(*words)
        return self.process.stdout.readline().rstrip("\n")

    def tap(self, chip, *words, watch=lambda: None):
        chip.auth, self.commands = None, 0
        self.say(*words)
        while (line := self.process.stdout.readline().rstrip("\n")).startswith("apdu "):
            self.commands += 1
            watch()
            try:
                if isinstance(chip, SimTag):
                    self.say(chip.phone(bytes.fromhex(line[5:])).hex())
                else:
                    data, sw1, sw2 = chip.transmit(bytes.fromhex(line[5:]))
                    self.say(bytes([*data, sw1, sw2]).hex())
            except SmartcardException:
                self.say("cut")
        return line


app = None


def answer(line):
    """What comes after ok, or the same exception as the Python version gives."""
    word, _, rest = line.partition(" ")
    if word == "ok":
        return rest
    if word == "refused" and rest in REASONS:
        raise cards.CardRefused(REASONS[rest], rest)
    if word == "refused" and rest in MEANINGS:
        raise rules.RuleError(rest)
    raise {"again": SmartcardException, "card": CardError, "storage": OSError}.get(word, AssertionError)(line)


class File:
    """What the app has saved. Reads and writes the file itself, so a change of its format is noticed here."""

    def __init__(self, path):
        self.path = Path(path)

    @property
    def state(self):
        first, *lines, last = self.path.read_text().splitlines()
        assert (first, last) == ("ctf-player 2", "end"), "not a complete file"
        rows = [line.split(" ") for line in lines]
        return {"code": next(row[1] for row in rows if row[0] == "code"),
                "sequence": next(int(row[1]) for row in rows if row[0] == "sequence"),
                "tokens": {row[1]: row[2] == "1" for row in rows if row[0] == "token"},
                "taking": {row[1]: row[2] for row in rows if row[0] == "taking"}}

    @contextmanager
    def change(self):
        state = self.state
        yield state
        lines = [f"code {state['code']}", f"sequence {state['sequence']}", *(f"token {token} {int(done)}" for token, done in state["tokens"].items()),
                 *(f"taking {uid} {token}" for uid, token in state["taking"].items())]
        self.path.write_text("\n".join(["ctf-player 2", *lines, "end", ""]))
        answer(app.ask("open", self.path))


receivers = {}  # everyone in Python who can read messages, by public key


def know_receivers():
    """A test may look into the messages of the app."""
    real = rules._Receiver.__init__

    def init(self, path):
        real(self, path)
        receivers[x.public_bytes(self.message_key())] = self.message_key()
    rules._Receiver.__init__ = init


def private(phone):
    return phone.key.private_numbers().private_value.to_bytes(32).hex()


def messages(path, phone, receiver):
    """What the app hands in, as Python objects. Each next one comes after an answer to the one before, as rules.py does it."""
    number = answer(app.ask("handin", path, private(phone), phone.public.hex()))
    while line := answer(app.ask("next", number)):
        message, content = map(bytes.fromhex, line.split())
        incoming = x.Incoming(receivers[receiver], message)
        assert incoming.content == content and incoming.signed_by(phone.public)
        request = x.read_content(content)
        yield request
        plain = x.results_answer(content[0], request.tokens, [x.ACCEPTED] * len(request.tokens))
        answer(app.ask("accept", number, incoming.seal_answer(plain).hex()))


class JavaPlayer:
    """The same functions as rules.Player."""

    def __init__(self, path, phone):
        self.path, self.store, self.phone = path, File(path), phone

    @property
    def code(self):
        return c.PlayerCode.read(bytes.fromhex(self.store.state["code"]))

    def scan(self, code, confirmed=False):
        return MEANINGS[answer(app.ask("scan", self.path, code.made, c.code_text(code).encode().hex(), "yes" if confirmed else "no"))]

    def to_hand_in(self):
        return [bytes.fromhex(token) for token in answer(app.ask("tohandin", self.path)).split()]

    def handed_in(self, tokens, key):
        answer(app.ask("handedin", self.path, key.hex(), *(token.hex() for token in tokens)))

    def hand_in(self, phone):
        assert phone == self.phone.public
        return messages(self.path, self.phone, self.code.hand_in_key)


class JavaTaking(t.Taking):
    """A hunter or receiver with the app. A leader who hunts stays the Python version."""
    count = 0

    def __new__(cls, game, leader, role=None, phone=None):
        return super().__new__(cls) if role else PythonTaking(game, leader, role, phone)

    def __init__(self, game, leader, role=None, phone=None):
        self.phone, self.leader, self.role, self.master = phone or t.Phone(), leader, role, game.master
        code = leader.player_code(role, NOW)
        self.phone.scan(code)
        path = Path(tempfile.mkdtemp(dir=game.folder)) / "player.txt"
        answer(app.ask("join", path, NOW, c.code_text(code).encode().hex()))
        self.player, self.store = JavaPlayer(path, self.phone), File(path)
        self.taker = self

    def reload(self):
        answer(app.ask("open", self.player.path))

    def half_taken(self):
        return [bytes.fromhex(uid) for uid in self.store.state["taking"]]

    def take(self, chip, now=START, watch=lambda: None):
        JavaTaking.count += 1
        kind = "NTAG21x" if isinstance(chip, SimTag) else "NTAG424"
        again, team, leader, counter, issued, uid = answer(
            app.tap(chip, "take", self.player.path, kind, chip.uid.hex(), now, watch=watch)).split()
        self.again = again == "again"
        return c.Token(int(team), int(leader), int(counter), int(issued), bytes.fromhex(uid), b"")

    def hand_in(self, lose_answer=False):
        """The whole way: with the app's own messages, and it also reads the answers itself."""
        receiver, statuses = self.leader if self.role == c.HUNTER else self.master, []
        number = answer(app.ask("handin", self.player.path, private(self.phone), self.phone.public.hex()))
        while line := answer(app.ask("next", number)):
            reply = receiver.receive(bytes.fromhex(line.split()[0]), NOW)
            statuses += reply.statuses
            if lose_answer:
                return statuses
            joiner = x.Joiner()
            said = app.ask("accept", number, [joiner.add(part) for part in reply.parts][-1].hex())
            if said.startswith("refusal "):
                return said.replace("refusal", "refused")
            assert list(map(int, answer(said).split())) == list(reply.statuses)
        assert answer(app.ask("finished", number)) == "true"
        return statuses


PythonTaking = t.Taking


def describe(code):
    """As AppRunner does."""
    game = c.game_id(code.master_key) if code.kind == c.LEADER else code.game
    text = f"{code.kind} {game.hex()} {code.made} {code.team}"
    if code.kind == c.LEADER:
        return f"{text} {code.invite.hex()} {code.master_key.hex()} {code.team_kind}"
    keys = "".join(f" {team}:{key.hex()}" for team, key in sorted(code.team_keys.items()))
    return (f"{text} {code.entry.leader} {code.start} {code.end} {code.file_key.hex()} {code.hand_in_key.hex()} "
            f"{bytes(code.animals).hex()} [{code.link}]{keys}")


def both(text, now):
    """(what Python makes of a code, what the app makes of it)"""
    try:
        python = describe(c.read_code(text, now))
    except c.CodeError as exc:
        python = f"refused {exc.reason}"
    java = app.ask("code", now, text.encode().hex())
    return python, f"refused {CODE_REASONS[java[8:]]}" if java.startswith("refused ") else java


def test_same_files():
    for name in ("Ntag424", "TapGuard"):
        demo = (DEMO_APP / f"{name}.java").read_text().replace("package nl.pe1mew.ctfdemo;", "package nl.pe1mew.ctfnext;")
        expect(f"{name}.java is the same as in the demo app", (APP / f"{name}.java").read_text() == demo)


def test_examples():
    examples = json.loads((HERE / "examples.json").read_text())
    now = examples["now"]
    good = {name: value for name, value in examples.items() if isinstance(value, dict) and set(value) == {"text", "bytes"}}
    results = {name: both(value["text"], now) for name, value in good.items()}
    expect("the app reads every example of a code like Python", len(results) == 6 and all(
        python == java and not java.startswith("refused") for python, java in results.values()))
    wrong = [(value["why"], both(value["text"], now)) for value in examples["refused_codes"]]
    expect("it refuses every wrong example for the same reason", len(wrong) == 16 and all(
        python == java and java.startswith("refused") for _, (python, java) in wrong))
    keys = [f"{team}:{key}" for team, key in examples["team_public_keys"].items()]
    expect("it reads every example of a token", all(app.ask("token", value["token"], *keys) == (
        f"{value['team']} {value['leader_number']} {value['counter']} {value['issued']} {value['card_uid']}")
        for value in examples["tokens"]))
    expect("and refuses the wrong ones", all(app.ask("token", value["token"], *keys) == "none" for value in examples["refused_tokens"]))


def valid(x_of_key):
    try:
        return bool(c.full_point(b"\2" + x_of_key))
    except c.CodeError:
        return False


def test_changed_codes():
    """Thousands of damaged and unusual codes: Python and the app always agree."""
    examples, random = json.loads((HERE / "examples.json").read_text()), Random("codes")
    now, seen, different = examples["now"], {}, []
    sources = [bytes.fromhex(value["bytes"]) for value in examples.values()
               if isinstance(value, dict) and set(value) == {"text", "bytes"}]

    def check(text, at=now):
        python, java = both(text, at)
        kind = java if java.startswith("refused") else "read"
        seen[kind] = seen.get(kind, 0) + 1
        if python != java:
            different.append((text, python, java))

    for source in sources:
        coded = lambda data: f"CTF7:{c.to_base45(bytes(data))}"  # noqa: E731
        for position in range(len(source)):
            for value in {source[position] ^ 1 << random.randrange(8), random.randrange(256), 0, 255, 2, 3, 4}:
                check(coded(source[:position] + bytes([value]) + source[position + 1:]))
        for length in range(len(source)):
            check(coded(source[:length]))
        check(coded(source + b"\0"))
        for late in (-121, -120, 120, 121):
            check(coded(source), now + late)
        text = coded(source)
        for _ in range(200):
            position = random.randrange(len(text))
            check(text[:position] + random.choice(c.BASE45 + "aé€,") + text[position + 1:])
    player = next(source for source in sources if source[0] == c.HUNTER)
    link_at = c.PLAYER_FIELDS.size + player[c.PLAYER_FIELDS.size - 1] * 34 - 33
    for first, rest in ((4, "www.example.org"), (4, "WWW.example.org/x"), (2, "example.org"), (2, "x"), (2, ""), (4, ""), (4, "a.b"),
                        (4, ".a."), (4, "a/b.c"), (4, "a..b"), (4, "example.org/ x"), (4, " example.org"), (4, "example.org "), 
                        (4, "a.b/" + "x" * 32), (4, "a.b/" + "x" * 33), (4, "."), (4, "..."), (4, "/a.b"), (3, "example.org"),
                        (4, "example.org\x7f"), (4, "ex\xe9.org")):
        data = bytes([first]) + rest.encode("latin-1")
        check(f"CTF7:{c.to_base45(player[:link_at] + bytes([len(data)]) + data)}")
    small = next(number for number in range(1, 100) if valid(number.to_bytes(32)))
    key_at, prime = c.PLAYER_FIELDS.size - 34, 2 ** 256 - 2 ** 224 + 2 ** 192 + 2 ** 96 - 1
    for x_of_key in (small, small + prime, prime, 0, 2 ** 256 - 1):
        check(f"CTF7:{c.to_base45(player[:key_at] + bytes([2]) + x_of_key.to_bytes(32) + player[key_at + 33:])}")
    for later in (-1, 0, 1):  # the end of the game, from its start at byte 11
        end = int.from_bytes(player[11:15]) + later
        check(f"CTF7:{c.to_base45(player[:15] + end.to_bytes(4) + player[19:])}")
    for text in ("", ":", "CTF", "CTF:", "CTF7", "CTF7:", "CTF7:0", "CTF7:00", "CTF7:::", "CTF07:00", "CTF-7:00", "CTF٧:00", "ctf7:00",
                 "XCTF7:00", "CTF76:00", "https://example.org", "CTF7:😀", "CTFx:00"):
        check(text)
    expect(f"{sum(seen.values())} changed codes give the same answer in both", not different and len(seen) == 5,
           f"{different[:2] or ''}{seen}")


def test_storage(folder):
    """The phone can't save, at every moment that it matters. The card is never emptied for nothing."""
    for kind in ("NTAG424", "NTAG213"):
        game = t.Game(folder)
        hunter = JavaTaking(game, game.join(2)[0], c.HUNTER)
        chip = game.ready(kind)
        token = game.team.load(t.tap(chip), START)
        place = hunter.player.path.parent

        def fails(watch=lambda: None):
            try:
                hunter.take(chip, watch=watch)
            except OSError:
                return True
            finally:
                os.chmod(place, 0o700)
            return False

        os.chmod(place, 0o500)
        expect(f"{kind}: if the phone can't save, the card keeps its token", fails() and record(chip) == token and not hunter.tokens())

        def lock_when_empty():
            if record(chip) == b"":
                os.chmod(place, 0o500)
        expect(f"{kind}: if saving fails after the card was emptied, the token is still half taken", fails(lock_when_empty)
               and record(chip) == b"" and hunter.half_taken() == [chip.uid] and not hunter.tokens())
        hunter.reload()
        expect(f"{kind}: and the same card finishes it", hunter.take(chip).team == 1 and hunter.tokens() == [token])
    good = hunter.player.path.read_text()
    broken = []
    for damaged in ("", good[:-1], good[:-4], good[:len(good) // 2], good.replace("ctf-player 2", "ctf-player 1"), good.replace("sequence", "sequences"),
                    good.replace("sequence 0\n", ""),
                    good.replace("code 02", "code 09"), good.replace("token ", "tokens ")):
        hunter.player.path.write_text(damaged)
        try:
            hunter.reload()
            broken.append(damaged[:30])
        except OSError:
            if hunter.player.path.read_text() != damaged:
                broken.append("changed")
    expect("a damaged file is refused, and left as it is", not broken, str(broken))
    hunter.player.path.write_text(good)
    hunter.reload()
    try:
        answer(app.ask("join", hunter.player.path, NOW, c.code_text(hunter.leader.player_code(c.HUNTER, NOW)).encode().hex()))
        expect("a saved game is never overwritten", False)
    except OSError:
        expect("a saved game is never overwritten", hunter.player.path.read_text() == good)
    hunter.player.path.write_text(good.replace(" 0\n", " 1\n"))
    game.team.load(t.tap(chip), START)
    expect("a file that something else changed is not overwritten", fails() and record(chip))
    leader_code = c.code_text(game.master.leader_code(4, NOW)).encode().hex()
    try:
        answer(app.ask("join", place / "x.txt", NOW, leader_code))
        expect("a leader's code is not for a player", False)
    except rules.RuleError:
        expect("a leader's code is not for a player", not (place / "x.txt").exists())


class Strange:
    """A card that answers as this function says: None is the real answer."""

    def __init__(self, chip, reply):
        self.chip, self.reply, self.uid = chip, reply, chip.uid

    def answer(self, command):
        other = self.reply(command)
        if other is not None:
            return other
        if isinstance(self.chip, SimTag):
            return self.chip.phone(command).hex()
        data, sw1, sw2 = self.chip.transmit(command)
        return bytes([*data, sw1, sw2]).hex()


def test_phone_only(folder):
    """What a phone can meet and the reader can't."""
    game = t.Game(folder)
    leader = game.join(2)[0]
    hunter = JavaTaking(game, leader, c.HUNTER)

    def take(chip, reply):
        kind = "NTAG21x" if isinstance(chip, SimTag) else "NTAG424"
        chip.auth, strange = None, Strange(chip, reply)
        app.say("take", hunter.player.path, kind, chip.uid.hex(), START)
        while (line := app.process.stdout.readline().rstrip("\n")).startswith("apdu "):
            app.say(strange.answer(bytes.fromhex(line[5:])))
        return line

    chip = game.ready("NTAG424")
    token, writes = game.team.load(t.tap(chip), START), []

    def second_write(command):
        writes.append(command) if command[1] == 0x8D else None
        return "security" if len(writes) == 2 else None
    expect("C9: a token is captured, also if Android stops at the public status", take(chip, second_write).startswith("ok done")
           and len(writes) == 2 and hunter.tokens() == [token] and not hunter.half_taken())
    expect("another kind of smart card is not a game card", take(chip, lambda command: "6e00" if command[1] == 0x64 else None)
           == "refused NOT_GAME" and take(chip, lambda command: "6a82" if command[1] == 0xA4 else None) == "refused NOT_GAME")
    tag = game.ready("NTAG213")
    second = game.team.load(t.tap(tag), START)
    refusal = take(tag, lambda command: "00" if command[0] == 0xA2 else None)
    expect("a tag that refuses to be emptied keeps its token, and it isn't counted", refusal.startswith("card ") and record(tag) == second
           and hunter.tokens() == [token] and answer(app.ask("counts", hunter.player.path)) == "1 1")
    expect("the next tap takes it", hunter.take(tag).team == 1 and answer(app.ask("counts", hunter.player.path)) == "2 0")


def test_leaving(folder):
    game = t.Game(folder)
    hunter = JavaTaking(game, game.join(2)[0], c.HUNTER)
    chips = [game.ready("NTAG213") for _ in range(2)]
    tokens = [game.team.load(t.tap(chip), START) for chip in chips]
    hunter.take(chips[0])
    with hunter.store.change() as state:
        state["taking"][chips[1].uid.hex()] = tokens[1].hex()
    path, kept, key = hunter.player.path, hunter.player.path.parent / "left.txt", hunter.phone.code.file_key.hex()
    path.with_name("player.txt.tmp").write_text(path.read_text())
    os.chmod(path.parent, 0o500)
    answer(app.ask("open", path))
    failed = app.ask("leave", path, kept).startswith("storage")
    os.chmod(path.parent, 0o700)
    expect("if leaving fails, the player is still in the game", failed and key in path.read_text() and not kept.exists())
    answer(app.ask("open", path))
    answer(app.ask("leave", path, kept))
    left = "".join(file.read_text() for file in path.parent.iterdir())
    expect("J7, T8: after leaving, the tokens are still there and the key of the cards is not", key not in left and not path.exists()
           and all(token.hex() in left for token in tokens) and left.startswith("ctf-left 2\n") and left.endswith("\nend\n"))
    os.chmod(path.parent, 0o300)  # can be written, but not opened to be synced
    code = c.code_text(hunter.leader.player_code(c.HUNTER, NOW)).encode().hex()
    failed = app.ask("join", path, NOW, code).startswith("storage")
    expect("if only the last step of saving fails, the game is there after all", failed and app.ask("open", path) == "ok")
    os.chmod(path.parent, 0o700)


def refuses(what, *words):
    return app.ask(*words).startswith(what)


def test_parts():
    random = Random("parts")
    message = random.randbytes(44741)
    expect("parts: the same as those of Python", all(answer(app.ask("cut", size, data.hex())).split() == [part.hex() for part in x.parts(data, size)]
           for size in (20, 182, 499, 500, 512) for data in (message[:1], message[:496], message[:497], message[:1400], message)))

    def add(connection, part):
        line = app.ask("part", connection, part.hex())
        return None if line == "ok" else line if line.startswith("wrong") else bytes.fromhex(line[3:])

    def same(parts):
        joiner, connection, results = x.Joiner(), answer(app.ask("connect")), []
        for part in parts:
            try:
                python = joiner.add(part)
            except x.MessageError as exc:
                python = "wrong unreadable" if exc.reason == x.NOT_READABLE else "wrong"
            java = add(connection, part)
            if java != python:
                expect("parts: Python and the app agree", False, f"{part[:8].hex()} {python} {java}")
            results.append(java)
        return results
    pieces = x.parts(message[:1400])
    expect("parts: put together again", same(x.parts(message))[-1] == message and same(pieces)[-1] == message[:1400])
    seen = []
    for _ in range(300):  # lost, repeated, swapped and strange parts, in any order
        several = [random.choice([*pieces, *pieces, *pieces, x.parts(b"other")[0], b"", b"\0\0\0\1", b"\0\0\0\0a", b"\0\1\0\4aa", pieces[1] + b"a",
                                  x.UNREADABLE]) for _ in range(random.randrange(12))]
        seen += same([*several, *pieces])
    expect("parts: whatever came before, part 0 starts again", {type(one) for one in seen} == {bytes, str, type(None)})
    expect("parts: a message of more than 64 kB is refused", same(x.parts(bytes(x.MAX_MESSAGE)))[-1] == bytes(x.MAX_MESSAGE)
           and same(x.parts(bytes(x.MAX_MESSAGE + 1)))[-1] == "wrong")


def test_handing_in(folder):
    """What the sender does with answers. The rest is in test_player and test_whole_chain."""
    game = t.Game(folder)
    leader = game.join(2)[0]
    hunter = JavaTaking(game, leader, c.HUNTER)
    with hunter.store.change() as state:
        state["tokens"] = {game.token(1, number).hex(): False for number in range(1, 502)}
    path, who = hunter.player.path, (private(hunter.phone), hunter.phone.public.hex())
    waiting = lambda: len(hunter.player.to_hand_in())  # noqa: E731
    number = answer(app.ask("handin", path, *who))

    def following():
        return x.Incoming(leader.message_key(), bytes.fromhex(answer(app.ask("next", number)).split()[0]))

    first = following()
    second = following()
    old, new = x.read_content(first.content), x.read_content(second.content)
    expect("H10: trying again is a new message with a new number, and the same tokens", (old.sequence, new.sequence) == (1, 2)
           and old.tokens == new.tokens and len(new.tokens) == 500 and new.more)
    tokens, fine = new.tokens, [x.ACCEPTED] * 500
    good = x.results_answer(x.HAND_IN, tokens, fine)
    wrong = [first.seal_answer(good), second.seal_answer(good)[:-1], b"", *(second.seal_answer(plain) for plain in (
        x.results_answer(x.LEADER_HAND_IN, tokens, fine), x.results_answer(x.HAND_IN, tokens[:-1], fine[:-1]), good + b"\0", good[:-1],
        x.results_answer(x.HAND_IN, (*tokens[1:], tokens[0]), fine), good[:8] + b"\0" + good[9:], good[:-1] + b"\4", good[:-1] + b"\xff", b"\5"))]
    before = path.read_text()
    expect("an answer that is damaged, to another message, or not about exactly these tokens changes nothing",
           all(refuses(("error java.security.GeneralSecurityException", "error javax.crypto.AEADBadTagException"), "accept", number, each.hex())
               for each in wrong) and path.read_text() == before)
    expect("a refusal changes nothing either", all(app.ask("accept", number, second.seal_refusal(why).hex()) == f"refusal {why}"
           for why in (1, 2, 3, 5)) and path.read_text() == before)
    os.chmod(path.parent, 0o500)
    failed = refuses("storage", "accept", number, second.seal_answer(good).hex()), refuses("storage", "next", number)
    os.chmod(path.parent, 0o700)
    expect("if the phone can't save, everything stays to be handed in, and no message is made", all(failed) and waiting() == 501)
    third = following()
    expect("and trying again works", x.read_content(third.content).tokens == tokens and x.read_content(third.content).sequence == 3
           and answer(app.ask("accept", number, third.seal_answer(good).hex())).split() == ["1"] * 500 and waiting() == 1
           and app.ask("finished", number) == "ok false")
    hunter.reload()
    last = x.read_content(following().content)
    expect("the last message says that nothing follows", (len(last.tokens), last.more, last.sequence) == (1, False, 4))

    hunter = JavaTaking(game, leader, c.HUNTER)
    path = hunter.player.path
    with hunter.store.change() as state:
        state["tokens"] = {game.token(1, 1).hex(): False}
    number = answer(app.ask("handin", path, private(hunter.phone), hunter.phone.public.hex()))
    message = following()
    game.master.replace_leader(2, NOW)
    hunter.player.scan(game.join(2)[0].player_code(c.HUNTER, NOW))
    unasked = answer(app.ask("handin", path, private(hunter.phone), hunter.phone.public.hex()))
    token = x.read_content(message.content).tokens
    app.ask("accept", number, message.seal_answer(x.results_answer(x.HAND_IN, token, [1])).hex())
    expect("H5: a late answer of a replaced leader doesn't count, and doesn't look finished", waiting() == 1
           and app.ask("next", number) == "ok" and app.ask("finished", number) == "ok false")
    before = path.read_text()
    game.master.replace_leader(2, NOW)
    hunter.player.scan(game.join(2)[0].player_code(c.HUNTER, NOW))
    changed = path.read_text()
    expect("H5: nothing more is sent to a leader who was replaced before an answer came", app.ask("next", unasked) == "ok"
           and app.ask("finished", unasked) == "ok false" and before != changed == path.read_text())


def test_sequence_kept(folder):
    """H10: a receiver who leaves and joins the same game again must not start from 1: the Game Master would take that for old messages."""
    game = t.Game(folder)
    receiver = JavaTaking(game, game.leader, c.RECEIVER)
    path, text = receiver.player.path, c.code_text(game.leader.player_code(c.RECEIVER, NOW)).encode().hex()
    number = lambda: receiver.store.state["sequence"]  # noqa: E731
    receiver.hand_in()
    receiver.hand_in()
    receiver.reload()
    used = number()
    answer(app.ask("leave", path, path.with_name("left-1.txt")))
    left = path.with_name("left-1.txt").read_text()
    answer(app.ask("join", path, NOW, text))
    expect("H10: a player who joins the same game again goes on counting", (used, number()) == (2, 2))
    receiver.hand_in()
    answer(app.ask("leave", path, path.with_name("left-2.txt")))
    answer(app.ask("join", path, NOW, text))
    expect("H10: from the last time, if there were several", number() == 3)
    path.write_text("damaged")
    answer(app.ask("leavedamaged", path, path.with_name("left-3.txt")))
    answer(app.ask("join", path, NOW, text))
    expect("H10: if the last number isn't known, from the time of the code", number() == NOW)
    path.unlink()
    for name in ("left-1.txt", "left-2.txt", "left-3.txt"):
        path.with_name(name).unlink()
    path.with_name("left-1.txt").write_text(left.replace("game ", "game 0").replace("sequence 2", "sequence 9"))
    answer(app.ask("join", path, NOW, text))
    expect("H10: another game doesn't count", number() == 0)
    receiver.reload()
    old = answer(app.ask("handin", path, private(receiver.phone), receiver.phone.public.hex()))
    before = path.read_text()
    answer(app.ask("leave", path, path.with_name("left-4.txt")))
    answer(app.ask("join", path, NOW, text))
    same = path.read_text() == before
    expect("a hand-in from before leaving can't change the same game after joining it again", same
           and refuses("storage", "next", old) and path.read_text() == before and receiver.hand_in() == [])


def test_commands(folder):
    """How many times the phone talks to the card: that is most of the time that a tap takes."""
    for kind, most in (("NTAG424", 14), ("NTAG213", 14)):
        game = t.Game(folder)
        hunter = JavaTaking(game, game.join(2)[0], c.HUNTER)
        chip = game.ready(kind)
        game.team.load(t.tap(chip), START)
        hunter.take(chip)
        expect(f"{kind}: taking a token needs at most {most} commands", app.commands <= most, str(app.commands))


def main(jdk, parts):
    global app
    with tempfile.TemporaryDirectory() as folder:
        (Path(folder) / "classes").mkdir()
        app = App(jdk, f"{folder}/classes")
        know_receivers()
        t.Taking = JavaTaking
        for part in parts or ("formats", *t.KINDS):
            if part == "formats":
                test_same_files()
                test_examples()
                test_changed_codes()
                test_storage(folder)
                test_phone_only(folder)
                test_leaving(folder)
                test_parts()
                test_handing_in(folder)
                test_sequence_kept(folder)
                test_commands(folder)
                t.test_player(folder)
                t.test_whole_chain(folder)
                continue
            for test in (t.test_taking, t.test_taking_cut, t.test_taking_other_action, t.test_nothing_lost):
                test(folder, part)
        expect(f"the app's code took part in {JavaTaking.count} taps", JavaTaking.count > 5)
        app.process.stdin.close()
        app.process.wait()
    print(f"ALL PASSED ({t.t.passed})")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2:])
