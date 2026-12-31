#!/usr/bin/env python3
"""Tests the leader's part of the app for the next version against the Python version: joining, the codes for players, adding cards,
loading tokens, receiving those of hunters, and handing in. Bluetooth itself is pretended.

The tests of test_cards.py and test_rules.py run again, with the app's Java code as the phone of every leader. The Game Master and the cards
are the Python version, and so is what the app doesn't have yet: a leader who hunts. On simulated cards; no phone, reader or card.

usage: test_leader.py JDK [formats | link | NTAG424 | NTAG213 | NTAG215 | NTAG216 | blank-NTAG213 ...]   without a part: all of them
"""
import dataclasses
import itertools
import json
import os
import sys
import tempfile
from pathlib import Path
from random import Random

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import test_hunter as h  # noqa: E402  (first: it makes the other modules findable)
from test_hunter import answer  # noqa: E402
from test_cards import END, NOW, START, SimTag, c, cards, contents, expect, record, refused, rules, tap, x  # noqa: E402
import test_rules as r  # noqa: E402
from test_rules import Phone  # noqa: E402

t = h.t
ROLES = (c.HUNTER, c.RECEIVER)
PythonLeader, PythonTeam = rules.Leader, cards.TeamCards


class File:
    """What the app has saved for a leader. Reads the file itself, so a change of its format is noticed here."""

    def __init__(self, path):
        self.path = Path(path)

    @property
    def state(self):
        first, *lines, last = self.path.read_text().splitlines()
        assert (first, last) == ("ctf-leader 2", "end"), "not a complete file"
        rows = [line.split(" ") for line in lines]
        one = {row[0]: row[1:] for row in rows}
        return {"joined": one["joined"][0], "master_key": one["master"][0], "message_key": one["message"][0],
                "issued": int(one["issued"][0]), "sequence": int(one["sequence"][0]),
                "tokens": {row[1]: {"serial": "-".join(map(str, (*bytes.fromhex(row[1][2:6]), int(row[1][6:12], 16)))), "phone": row[2]}
                           for row in rows if row[0] == "token"},
                "cards": [row[1] for row in rows if row[0] == "card"],
                "adding": {row[1]: {"team": int(row[2]), "at": int(row[3]), "message": row[4].replace("-", "")}
                           for row in rows if row[0] == "adding"},
                "loading": {row[1]: row[2] for row in rows if row[0] == "loading"},
                "receipts": {row[1]: int(row[2]) for row in rows if row[0] == "receipt"}}


class JavaLeader(PythonLeader):
    """A leader with the app. What the app can't do yet, Python does, with a file of its own and the app's message key."""

    @classmethod
    def join(cls, path, joined, master_key, sequence=0, issued=0):
        java = Path(path).with_suffix(".txt")
        answer(h.app.ask("lead", java, joined.to_bytes().hex(), master_key.hex(), java.parent))
        java.write_text(java.read_text().replace("issued 0\nsequence 0\n", f"issued {issued}\nsequence {sequence}\n"))
        super().join(path, joined, master_key, sequence)
        with rules.Store(path).change() as state:
            state["message_key"] = File(java).state["message_key"]
        return cls(path)

    def __init__(self, path):
        self.java = Path(path).with_suffix(".txt")
        super().__init__(path)
        answer(h.app.ask("openleader", self.java))
        self.phone = Phone()  # only signs what a test looks into

    @property
    def state(self):
        java = File(self.java).state
        return {**self.store.state, **java, "tokens": {**self.store.state["tokens"], **java["tokens"]}}

    def add(self, tokens, phone):
        return list(map(int, answer(h.app.ask("addtokens", self.java, phone.hex(), *(token.hex() for token in tokens))).split()))

    def _own_tokens(self):
        """What this leader took while hunting, which Python still does."""
        for token, entry in self.store.state["tokens"].items():
            self.add([bytes.fromhex(token)], bytes.fromhex(entry["phone"]))

    def score(self):
        self._own_tokens()
        return int(answer(h.app.ask("score", self.java)))

    def receive(self, data, now):
        reason, statuses, parts = receive(self.java, data)
        return rules.Reply(parts, None, x.MessageError("refused by the app", reason) if reason else None, tuple(statuses))

    def hand_in(self):
        self._own_tokens()
        yield from h.messages(self.java, self.phone, self.master_key)

    def team_kind(self, kind):
        line = answer(h.app.ask("kind", self.java, h.private(self.phone), self.phone.public.hex(), "yes" if kind == x.HUNTED else "no"))
        return x.read_content(bytes.fromhex(line.split()[1]))

    def player_code(self, role, now):
        text = answer(h.app.ask("show", self.java, role, now))
        if text != c.code_text(super().player_code(role, now)):
            expect("the app's code is the same as that of Python", False, text)
        return c.read_code(text, now)


def receive(path, data, size=500):
    """(reason of the refusal or 0, statuses, parts of the answer)"""
    said, parts = answer(h.app.ask("receive", path, size, data.hex())).split(";")
    reason, *statuses = map(int, said.split())
    return reason, statuses, [bytes.fromhex(part) for part in parts.split()]


class JavaTeam:
    """The same functions as cards.TeamCards."""
    taps = 0

    def __init__(self, leader):
        self.path = leader.java

    def _numbers(self):
        return list(map(int, answer(h.app.ask("numbers", self.path)).split()))

    def count(self):
        return self._numbers()[0]

    def issued(self):
        return self._numbers()[1]

    def left(self):
        left = self._numbers()[2]
        return None if left < 0 else left

    def _tap(self, word, card, now, yes):
        JavaTeam.taps += 1
        kind = "NTAG21x" if isinstance(card.conn, SimTag) else "NTAG424"
        return answer(h.app.tap(card.conn, word, self.path, kind, card.uid.hex(), now, "yes" if yes else "no"))

    def add(self, card, now, confirmed=False):
        return {"true": True, "false": False}[self._tap("add", card, now, confirmed)]

    def load(self, card, now, early=False):
        self._tap("load", card, now, early)
        return record(card.conn)


def describe(joined):
    """As AppRunner does."""
    if joined is None:
        return "none"
    fields = joined.file_key, joined.join_key, joined.team_key, bytes(joined.animals), c.link_bytes(joined.link), *joined.team_keys
    return f"{joined.team} {joined.leader} {joined.limit} {joined.start} {joined.end} " + " ".join(field.hex() for field in fields)


def test_join(folder):
    """The whole way: the code of the Game Master, a message to the Python version, and its answer."""
    game = t.t.Game(folder, link="https://www.example.org", limit=9)
    phone, code = Phone(), game.master.leader_code(3, NOW)

    def ask(phone=phone):
        private = phone.key.private_numbers().private_value.to_bytes(32).hex()
        return bytes.fromhex(answer(h.app.ask("ask", c.code_text(code).encode().hex(), NOW, private, phone.public.hex())))

    def reply(message):
        joiner = x.Joiner()
        return [joiner.add(part) for part in game.master.receive(message, NOW).parts][-1]

    first, message = ask(), ask()
    expect("every message has another key", first[:65] != message[:65])
    sealed = reply(message)
    plain = bytes.fromhex(answer(h.app.ask("answer", sealed.hex())))
    joined = x.read_joined(plain)
    expect("a leader's phone joins with the code of the Game Master", (joined.team, joined.leader, joined.limit) == (3, 0, 9)
           and h.app.ask("joined", plain.hex()) == describe(joined))
    wrong = [sealed[:-1] + bytes([sealed[-1] ^ 1]), sealed[:-1], b"", sealed[:12], reply(first), x.UNREADABLE]
    expect("an answer to another message, or a damaged one, is refused",
           all("Exception" in h.app.ask("answer", each.hex()) for each in wrong))
    message = ask()
    expect("the same phone may repeat the request", answer(h.app.ask("answer", reply(message).hex())) == plain.hex())
    message = ask(Phone())
    expect("another phone is refused", h.app.ask("joined", answer(h.app.ask("answer", reply(message).hex()))) == "none")
    message = ask()
    incoming = x.Incoming(game.master.message_key(), message)
    expect("a refusal of the whole message keeps its reason", h.app.ask("answer", incoming.seal_refusal(x.RECEIVER_PROBLEM).hex())
           == f"refusal {x.RECEIVER_PROBLEM}")


def test_examples():
    examples = json.loads((HERE / "examples.json").read_text())
    for name in ("join", "join_refused", "team_kind", "hunter_hand_in", "receiver_hand_in", "leader_hand_in", "empty_hand_in"):
        e = examples[name]
        message = bytes.fromhex(answer(h.app.ask("message", e["receiver_public_key"], e["content"], *(
            e[f"{key}_key"] for key in ("phone_private", "phone_public", "message_private", "message_public")))))
        incoming = x.Incoming(rules.load_key(e["receiver_private_key"]), message)
        expect(f"examples: the app makes the message of {name}", incoming.content.hex() == e["content"]
               and incoming.signed_by(bytes.fromhex(e["phone_public_key"])) and message[:65].hex() == e["message_public_key"]
               and len(message) == len(e["message"]) // 2)
        expect("examples: and opens its answer and refusal", answer(h.app.ask("answer", e["answer"])) == e["answer_plain"]
               and h.app.ask("answer", e["refusal"]) == f"refusal {x.NOT_ALLOWED}")


def test_changed_answers():
    """Thousands of damaged answers to a new leader: Python and the app always agree."""
    good, random = bytes.fromhex(json.loads((HERE / "examples.json").read_text())["join"]["answer_plain"]), Random("joined")
    seen, different = {"joined": 0, "none": 0, "refused": 0}, []

    def check(plain):
        try:
            python = describe(x.read_joined(plain))
        except x.MessageError:
            python = "refused DAMAGED"
        java = h.app.ask("joined", plain.hex())
        seen["none" if java == "none" else "refused" if java.startswith("refused") else "joined"] += 1
        if java != python:
            different.append((plain.hex(), python[:60], java[:60]))

    for position in range(len(good)):
        for value in {good[position] ^ 1 << random.randrange(8), random.randrange(256), 0, 1, 2, 7, 8, 255} - {good[position]}:
            check(good[:position] + bytes([value]) + good[position + 1:])
        check(good[:position])
    order = 0xFFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551
    key = int.from_bytes(good[62:94])
    for number in (0, 1, order - key, order - 1, order, order + 1, 2 ** 256 - 1):
        check(good[:62] + number.to_bytes(32) + good[94:])
    for plain in (good, good + b"\0", b"", b"\4", b"\4\1", b"\4\2", b"\4\2\0", b"\4\3", b"\0\3"):
        check(plain)
    expect(f"{sum(seen.values())} changed answers give the same result in both", not different and all(seen.values()),
           f"{different[:2] or ''}{seen}")


def test_codes(folder):
    """JavaLeader compares every code with that of Python; this makes many kinds of game."""
    count = 0
    for teams, link in itertools.product(range(2, 8), ("", "https://example.org/ctf", "https://www.example.org",
                                                       "https://example.org/".ljust(44, "x"))):
        game = t.t.Game(folder, teams, link=link)
        for team in {1, teams}:
            for number in range(2):
                leader, _ = game.join(team)
                for role, now in itertools.product(ROLES, (NOW, NOW + 30, START, END + 86400)):
                    code = leader.player_code(role, now)
                    count += code.entry.valid(leader.joined.join_key) and (code.entry.leader, code.link) == (number, link)
                game.master.replace_leader(team, NOW)
    expect(f"{count} codes for hunters and receivers are the same as those of Python", count == 6 * 4 * 2 * 2 * 8, str(count))
    path = leader.java
    before = path.read_text()
    leader.player_code(c.HUNTER, NOW)
    expect("showing a code changes nothing on the phone", path.read_text() == before)


def test_tokens(folder):
    game = t.Game(folder)
    chips = [game.ready(kind) for kind in ("NTAG424", "NTAG213") * 20]
    tokens = [game.team.load(tap(chip), START + number) for number, chip in enumerate(chips)]
    wrong = [number for number, (chip, token) in enumerate(zip(chips, tokens)) if token[:25] != c.make_token(
        rules.load_key(game.master.state["teams"]["1"]["key"]), game.leader.joined.join_key, 1, 0, number + 1, START + number, chip.uid)[:25]
        or not c.Token.read(token, game.master.team_keys())]
    expect(f"{len(tokens)} tokens are the same as those of Python, and their signatures are valid", not wrong, str(wrong))


class Phoneless:
    """Makes the folder of the app read-only for as long as this lasts."""

    def __init__(self, leader):
        self.folder = leader.java.parent

    def __enter__(self):
        os.chmod(self.folder, 0o500)

    def __exit__(self, *_):
        os.chmod(self.folder, 0o700)


def test_storage(folder):
    """The phone can't save, at every moment that it matters."""
    for kind, action in itertools.product(("NTAG424", "NTAG213"), ("add", "load")):
        game, chip = t.Game(folder), t.new_chip(kind)
        game.prepare(chip)
        if action == "load":
            game.team.add(tap(chip), NOW)
        run = {"add": lambda watch=lambda: None: h.app.tap(chip, "add", game.leader.java, kind.replace("213", "21x"), chip.uid.hex(), NOW, "no",
                                                            watch=watch),
               "load": lambda watch=lambda: None: h.app.tap(chip, "load", game.leader.java, kind.replace("213", "21x"), chip.uid.hex(), START, "no",
                                                             watch=watch)}[action]
        before = contents(chip)
        with Phoneless(game.leader):
            failed = run().startswith("storage")
        expect(f"{kind}: T6, F7: if the phone can't save, {action} changes nothing on the card, and no number is used",
               failed and contents(chip) == before and game.team.issued() == 0)

        def lock_when_changed():  # the disk is full after the card was written
            if contents(chip) != before:
                os.chmod(game.leader.java.parent, 0o500)
        failed = run(lock_when_changed).startswith("storage")
        os.chmod(game.leader.java.parent, 0o700)
        after = record(chip)
        game.leader = rules.Leader(game.leader.store.path)
        expect(f"{kind}: if saving fails after the card was written, the same card finishes it", failed and game.leader.state[action + "ing"]
               and run().startswith("ok") and not game.leader.state[action + "ing"] and record(chip) == after
               and game.team.count() == 1 and game.team.issued() == (action == "load"))
    path = game.leader.java
    good, broken = path.read_text(), []
    lines = good.splitlines(keepends=True)
    without = [good.replace(line, "") for line in lines if line.split(" ")[0] in ("joined", "master", "message", "issued", "sequence", "end\n")]
    other = next(line for line in lines if line.startswith("message")).split(" ")[2].strip()
    for damaged in ("", good[:-1], good[:len(good) // 2], good.replace("ctf-leader 2", "ctf-leader 1"), good.replace("card ", "cards "),
                    good.replace("issued ", "issued -"), good.replace(other, game.leader.master_key.hex()), *without):
        path.write_text(damaged)
        if not h.app.ask("openleader", path).startswith("storage") or path.read_text() != damaged:
            broken.append(damaged[:40])
    expect("a damaged file is refused, and left as it is", len(without) == 6 and not broken, str(broken))
    path.write_text(good)
    joined, master_key = game.leader.joined.to_bytes().hex(), game.leader.master_key.hex()
    expect("a saved game is never overwritten", h.app.ask("lead", path, joined, master_key, path.parent).startswith("storage")
           and path.read_text() == good)
    text = json.dumps(game.leader.state)
    expect("the leader's file has no card master key", game.stock.key.hex() not in path.read_text() + text)


def test_leaving(folder):
    game = t.Game(folder)
    chip, leader, path = game.ready(), game.leader, game.leader.java
    t.put(chip, b"\x52" + bytes(89))
    game.team.load(tap(chip), START)
    game.team.load(tap(game.ready("NTAG213")), START)
    joined, state = leader.joined, leader.state
    secrets = [key.hex() for key in (joined.file_key, joined.join_key, joined.team_key)] + [state["message_key"]]
    apart = path.parent / "app"  # the Python part of the test has a file with these keys too
    apart.mkdir()
    mine = apart / "leader.txt"
    path.rename(mine)
    answer(h.app.ask("openleader", mine))
    os.chmod(apart, 0o500)
    failed = h.app.ask("leaveleader", mine, apart).startswith("storage")
    os.chmod(apart, 0o700)
    expect("if leaving fails, the leader is still in the game", failed and h.app.ask("openleader", mine) == "ok" and len(list(apart.iterdir())) == 1)
    mine.with_name("leader.txt.tmp").write_text(mine.read_text())
    answer(h.app.ask("leaveleader", mine, apart))
    kept, = apart.iterdir()
    expect("J7: after leaving, no key is left on the phone", not mine.exists() and not any(key in kept.read_text() for key in secrets))

    def again(answer_bytes=joined.to_bytes(), master_key=leader.master_key):
        return h.app.ask("lead", mine, answer_bytes.hex(), master_key.hex(), apart)

    def number():
        return answer(h.app.ask("numbers", mine)).split()[1]

    good = kept.read_text()
    wrong = []
    for damaged in ("", good[:-2], good.replace("issued 2", ""), good.replace("issued 2", "issued"), good.replace("issued 2", "issued -2")):
        kept.write_text(damaged)
        if not again().startswith("storage") or mine.exists() or kept.read_text() != damaged:
            wrong.append(damaged)
    expect("T1: a phone that can't read how many tokens it made doesn't start again from 0", not wrong, str(wrong))
    kept.write_text(good)
    expect("T1, T6: who joins again as the same leader goes on counting, and still has the receipts", again() == "ok" and number() == "2"
           and File(mine).state["receipts"] == state["receipts"] and File(mine).state["message_key"] != state["message_key"])
    leader.java = mine
    game.team = JavaTeam(leader)
    token = game.team.load(tap(game.ready()), START)
    expect("T1: the next token has the next number", c.Token.read(token, game.master.team_keys()).counter == 3)
    answer(h.app.ask("leaveleader", mine, apart))
    expect("leaving once more keeps the new number", again() == "ok" and number() == "3")
    answer(h.app.ask("leaveleader", mine, apart))
    game.master.replace_leader(1, NOW)
    new = game.join(1)[0]
    expect("N2: a new leader starts from 0", again(new.joined.to_bytes()) == "ok" and number() == "0")
    answer(h.app.ask("leaveleader", mine, apart))
    other = t.Game(folder)
    expect("and so does the leader of another game", again(other.leader.joined.to_bytes(), other.leader.master_key) == "ok" and number() == "0")


def test_leaving_damaged(folder):
    game = t.Game(folder)
    game.team.load(tap(game.ready()), START)
    joined, master_key = game.leader.joined, game.leader.master_key
    good, place = game.leader.java.read_text(), Path(tempfile.mkdtemp(dir=folder))
    mine = place / "leader.txt"
    secrets = [key.hex() for key in (joined.file_key, joined.join_key, joined.team_key)] + [game.leader.state["message_key"]]
    join = lambda what=joined: h.app.ask("lead", mine, what.to_bytes().hex(), master_key.hex(), place)  # noqa: E731

    def leave(text):
        """Leaves this damaged game. Returns whether every key is gone."""
        mine.write_text(text)
        mine.with_name("leader.txt.tmp").write_text(good)
        return h.app.ask("openleader", mine).startswith("storage") and h.app.ask("leavedamagedleader", mine, place, NOW) == "ok" and not any(
            key in file.read_text() for file in place.iterdir() for key in secrets) and not mine.exists()

    assert join() == "ok"
    answer(h.app.ask("leaveleader", mine, place))  # an older number of tokens is there already
    older, = place.iterdir()
    mine.write_text(good[:-4])
    older.chmod(0)
    said = h.app.ask("leavedamagedleader", mine, place, NOW)
    older.chmod(0o600)
    expect("T1: if what was kept earlier can't be read, leaving fails and can be tried again", said.startswith("storage") and mine.exists())
    expect("J7: after leaving a damaged game no key is left, whatever is damaged", all(
        leave(text) for text in (good[:-4], good.replace("issued 1", "issued"), good.replace("issued", "isued"))))
    expect("T1: and this phone can't lead as the same leader any more, also if it knew an older number", join().startswith("storage")
           and not mine.exists())
    game.master.replace_leader(1, NOW)
    new = game.join(1)[0].joined
    expect("N2: but it can as the next one", join(new) == "ok")
    expect("J7: also if it isn't even known which leader it was", all(leave(text) for text in ("", good[:9], good.replace("joined 04", "joined 05"))))

    game = t.Game(folder)
    hunter = h.JavaTaking(game, game.join(2)[0], c.HUNTER)
    chip = game.ready()
    token = game.team.load(tap(chip), START)
    hunter.take(chip)
    path, kept, key = hunter.player.path, hunter.player.path.parent / "left.txt", hunter.phone.code.file_key.hex()
    path.write_text(path.read_text()[:-4])
    refused_to_open = h.app.ask("open", path).startswith("storage")
    answer(h.app.ask("leavedamaged", path, kept))
    expect("T8, J7: a hunter who leaves a damaged game keeps the tokens, and not the key of the cards", refused_to_open and not path.exists()
           and token.hex() in kept.read_text() and key not in kept.read_text() and kept.read_text().endswith("\nend\n"))


def test_tokens_kept(folder):
    """T8: a leader's phone keeps the hunters' tokens when it leaves, and H5: it hands them in when it is back."""
    game = t.Game(folder)
    leader, phone = game.join(2)
    tokens = [game.token(1, number) for number in range(1, 4)]
    leader.add(tokens[:2], b"hunter")
    phone.send(game.master, next(leader.hand_in()))
    place, joined = leader.java.parent / "app", leader.joined
    place.mkdir()
    mine = place / "leader.txt"
    leader.java.rename(mine)
    answer(h.app.ask("openleader", mine))
    lead = lambda: h.app.ask("lead", mine, joined.to_bytes().hex(), leader.master_key.hex(), place)  # noqa: E731
    answer(h.app.ask("leaveleader", mine, place))
    kept, = place.iterdir()
    expect("T8: the tokens of hunters are still there after leaving", all(token.hex() in kept.read_text() for token in tokens[:2]))
    expect("T8, H10: and in the game again, with the number of the last message", lead() == "ok" and File(mine).state["sequence"] == 1
           and list(File(mine).state["tokens"]) == [token.hex() for token in tokens[:2]])
    answer(h.app.ask("addtokens", mine, b"other".hex(), tokens[2].hex()))
    good = mine.read_text()
    mine.write_text(good.replace(f"token {tokens[0].hex()}", "tok").replace("end\n", ""))
    answer(h.app.ask("leavedamagedleader", mine, place, NOW))
    text = "".join(file.read_text() for file in place.iterdir())
    expect("T8: after leaving a damaged game they are there too, also from before", all(token.hex() in text for token in tokens)
           and joined.join_key.hex() not in text and lead().startswith("storage"))
    for file in place.iterdir():
        file.unlink()
    mine.write_text(good.replace("joined 04", "joined 05"))
    answer(h.app.ask("leavedamagedleader", mine, place, NOW))
    kept, = place.iterdir()
    expect("T8: also if it isn't known which leader it was, and then for a day from now", kept.name.startswith(f"leader-left-{NOW}-")
           and all(token.hex() in kept.read_text() for token in tokens) and joined.join_key.hex() not in kept.read_text())


def test_cut_hand_in(folder):
    """Hunter and leader are both the app. The connection breaks off after every part, both ways, and both apps are closed each time."""
    game = t.Game(folder)
    leader, _ = game.join(2)
    hunter = h.JavaTaking(game, leader, c.HUNTER)
    tokens = [game.token(1, number) for number in (1, 2, 3)]
    path, who = hunter.player.path, (h.private(hunter.phone), hunter.phone.public.hex())

    def attempt(there, back):
        """Returns whether the leader had everything, and whether the hunter had the whole answer."""
        number = answer(h.app.ask("handin", path, *who))
        message = answer(h.app.ask("next", number)).split()[0]
        connection, whole = answer(h.app.ask("connect")), ""
        for part in answer(h.app.ask("cut", 100, message)).split()[:there]:
            whole = answer(h.app.ask("part", connection, part))
        if not whole:
            return False, False
        reason, statuses, parts = receive(leader.java, bytes.fromhex(whole), 30)
        assert (reason, statuses) == (0, [1, 1, 1])
        connection, whole = answer(h.app.ask("connect")), ""
        for part in parts[:back]:
            whole = answer(h.app.ask("part", connection, part.hex()))
        if not whole:
            return True, False
        return True, answer(h.app.ask("accept", number, whole)) == "1 1 1" and answer(h.app.ask("finished", number)) == "true"

    outcomes = []
    for there, back in [*((there, 0) for there in range(8)), *((99, back) for back in range(5))]:
        with hunter.store.change() as state:
            state["tokens"] = {token.hex(): False for token in tokens}
        outcomes.append(attempt(there, back))
        hunter.reload()
        answer(h.app.ask("openleader", leader.java))
        done = outcomes[-1][1]
        if len(hunter.player.to_hand_in()) != (0 if done else 3) or len(hunter.tokens()) != 3 or leader.score() != 3 * outcomes[-1][0]:
            expect("a broken connection loses nothing", False, f"{there} {back} {outcomes[-1]}")
        leader.java.write_text("".join(line for line in leader.java.read_text().splitlines(keepends=True) if not line.startswith("token ")))
        answer(h.app.ask("openleader", leader.java))
    expect("cut after every part of the message and of the answer: nothing is lost, and the hunter knows what to hand in again",
           set(outcomes) == {(False, False), (True, False), (True, True)}, str(outcomes))
    with hunter.store.change() as state:
        state["tokens"] = {token.hex(): False for token in tokens}
    expect("H5: when the answer was lost, the next time gives the same result, and every token is there once", attempt(99, 0) == (True, False)
           and attempt(99, 99) == (True, True) and leader.score() == 3 and not hunter.player.to_hand_in())


def test_receiving(folder):
    """The app and Python, as the same leader, answer every message in the same way."""
    game = t.Game(folder, limit=50)
    leader, _ = game.join(2)
    other, _ = game.join(3)
    twin_path = game.folder / "twin.json"
    PythonLeader.join(twin_path, leader.joined, leader.master_key)
    with rules.Store(twin_path).change() as state:
        state["message_key"] = leader.state["message_key"]
    twin, random, seen, different = PythonLeader(twin_path), Random("receiving"), {}, []
    key = x.public_bytes(leader.message_key())

    def both(message, sent=None):
        python, (reason, statuses, parts) = twin.receive(message, NOW), receive(leader.java, message)
        wanted = python.problem.reason if python.problem else 0
        if sent and reason != x.NOT_READABLE:
            joiner = x.Joiner()
            try:
                plain = sent.open_answer([joiner.add(part) for part in parts][-1])
            except x.MessageError as exc:
                plain = exc.reason
            expected = wanted or x.results_answer(x.HAND_IN, x.read_content(sent.content).tokens, python.statuses)
        else:
            plain, expected = parts, python.parts
        seen[reason] = seen.get(reason, 0) + 1
        if (reason, tuple(statuses), plain) != (wanted, python.statuses, expected):
            different.append((wanted, reason, python.statuses, statuses))

    def send(content, phone):
        sent = x.Outgoing(key, phone.key, content)
        sent.content = content
        both(sent.message, sent)
        return sent.message

    phones = [Phone().scan(leader.player_code(c.HUNTER, NOW)) for _ in range(3)]
    tokens = [game.token(team, number) for team in (1, 2, 3) for number in (1, 2, 50, 51)]
    tokens += [token[:20] + bytes([token[20] ^ 1]) + token[21:] for token in tokens[:2]] + [bytes(89)]
    for _ in range(60):
        phone = random.choice(phones)
        some = tuple(random.choice(tokens) for _ in range(random.randrange(6)))
        send(x.HandIn(random.random() < .5, random.randrange(9), phone.code.entry, phone.public, some).to_bytes(), phone)
    phone = phones[0]
    good = x.HandIn(False, 1, phone.code.entry, phone.public, tuple(tokens[:2])).to_bytes()
    for position in range(len(good)):
        for value in {good[position] ^ 1 << random.randrange(8), random.randrange(256), 0, 1, 2, 3, 255} - {good[position]}:
            if position < 100 or random.random() < .2:
                send(good[:position] + bytes([value]) + good[position + 1:], phone)
        send(good[:position], phone)
    send(good + b"\0", phone)
    send(good, phones[1])
    receiver, stranger = Phone().scan(leader.player_code(c.RECEIVER, NOW)), Phone().scan(other.player_code(c.HUNTER, NOW))
    for who in (receiver, stranger):
        send(x.HandIn(False, 1, who.code.entry, who.public, ()).to_bytes(), who)
    for content in (x.JoinRequest(bytes(16), phone.public), x.TeamKind(1, 2, 0, 1), x.LeaderHandIn(False, 1, 2, 0, (tokens[0],))):
        send(content.to_bytes(), phone)
    send(good[:94] + (501).to_bytes(2) + tokens[0] * 501, phone)
    send(good[:94] + (500).to_bytes(2) + tokens[0] * 500, phone)
    message = send(good, phone)
    for position in [*range(80), *range(80, len(message), 7)]:
        both(message[:position] + bytes([message[position] ^ 1 << random.randrange(8)]) + message[position + 1:])
        both(message[:position])
    answers = {b"".join(receive(leader.java, message)[2])[:16] for _ in range(5)}
    expect("every answer has another nonce, also to the same message", len(answers) == 5)
    # Keys that are not on the curve: the receiver must not calculate with them.
    for point in (b"\4" + bytes(64), b"\4" + b"\xff" * 64, b"\4" + bytes(63) + b"\1", b"\2" + message[1:65]):
        both(point + message[65:])
        send(good[:29] + point + good[94:], phone)
    expect(f"{sum(seen.values())} messages get the same answer from the app and from Python", not different
           and set(seen) == {0, x.NOT_UNDERSTOOD, x.NOT_SIGNED, x.NOT_ALLOWED, x.NOT_READABLE}, f"{different[:3] or ''}{seen}")
    expect("and both have kept the same", File(leader.java).state["tokens"] == twin.state["tokens"] and leader.score() == twin.score() > 2)


def test_leader_storage(folder):
    """H2, with a full disk."""
    game = t.Game(folder)
    leader, _ = game.join(2)
    phone, token = Phone().scan(leader.player_code(c.HUNTER, NOW)), game.token(1, 1)
    before = leader.java.read_text()
    with Phoneless(leader):
        said = phone.hand_in(leader, token)
        sending = h.app.ask("next", answer(h.app.ask("handin", leader.java, h.private(phone), phone.public.hex())))
        kind = h.app.ask("kind", leader.java, h.private(phone), phone.public.hex(), "yes")
    expect("H2: if the leader's phone can't save, it says so and has nothing", said == f"refused {x.RECEIVER_PROBLEM}"
           and leader.java.read_text() == before and leader.score() == 0)
    expect("H10: and it sends nothing without a saved number", sending.startswith("storage") and kind.startswith("storage"))
    expect("after that it accepts the token as new", phone.hand_in(leader, token) == [1])
    os.chmod(leader.java.parent, 0o300)  # can be written, but not opened to be synced
    said = phone.hand_in(leader, game.token(1, 2))
    os.chmod(leader.java.parent, 0o700)
    expect("an error at the very last step: repeating is safe and counts once", said == f"refused {x.RECEIVER_PROBLEM}"
           and phone.hand_in(leader, game.token(1, 2)) == [1] and leader.score() == 2)


def test_leader_at_once(folder):
    game = t.Game(folder)
    leader, _ = game.join(2)
    phones = [Phone().scan(leader.player_code(c.HUNTER, NOW)) for _ in range(8)]
    tokens = [game.token(1, number) for number in range(1, 41)]
    for _ in range(5):
        messages = [x.Outgoing(phone.code.hand_in_key, phone.key, x.HandIn(False, phone.next(), phone.code.entry, phone.public, (
            *tokens[5 * n:5 * n + 5], tokens[0])).to_bytes()).message.hex() for n, phone in enumerate(phones)]
        said = [list(map(int, each.split())) for each in answer(h.app.ask("atonce", leader.java, *messages)).split(";")[:-1]]
        if not (len(said) == 8 and all(each[1:5] == [1] * 4 for each in said) and [each[5] for each in said].count(1) == 1):
            expect("8 hunters at once", False, str(said))
    expect("8 hunters at once: every token is kept, and a shared one has one owner", leader.score() == 40
           and len(File(leader.java).state["tokens"]) == 40)


def test_points():
    """Some systems calculate with a point that is not on the curve, which gives the private key away. So the app checks it itself."""
    prime = 2 ** 256 - 2 ** 224 + 2 ** 192 + 2 ** 96 - 1
    small = next(c.full_point(b"\2" + number.to_bytes(32)) for number in range(1, 100) if h.valid(number.to_bytes(32)))
    good = [Phone().public for _ in range(20)] + [small]
    expect("a public key on the curve is accepted", all(answer(h.app.ask("point", key.hex())) == key.hex() for key in good))
    x_of, y_of = small[1:33], small[33:]
    wrong = [b"", small[:-1], small + b"\0", b"\2" + small[1:], bytes(65), b"\4" + bytes(64), small[:-1] + bytes([small[-1] ^ 1]),
             b"\4" + (int.from_bytes(x_of) + prime).to_bytes(32) + y_of, b"\4" + y_of + x_of]
    expect("any other is refused", all("InvalidKeyException" in h.app.ask("point", key.hex()) for key in wrong))


def test_announcement():
    examples = json.loads((HERE / "examples.json").read_text())["announcements"]
    random = Random("announcement")
    examples += [{"kind": kind, "team": team, "score": score, "uuid": x.Announcement(kind, team, game, score).uuid()} for kind, team, game, score in (
        (random.randint(1, 5), random.randrange(8), random.randbytes(4), random.choice([None, 0, 1, 65534, 65535, 70000])) for _ in range(200))]

    def told(one):
        return "announce", one["kind"], one["team"], one["uuid"][24:32], x.NOT_TOLD if one["score"] is None else min(one["score"], x.NOT_TOLD - 1)
    expect("the announcement is the same as that of Python", all(answer(h.app.ask(*told(one))) == one["uuid"] for one in examples))
    expect("a score that is too high is not taken for one that is not told", answer(h.app.ask("announce", 3, 1, "01020304", 70000)).endswith("fffe"))

    def heard(one, before):
        """As Android gives it: 62 bytes."""
        return (before + bytes([17, 7]) + bytes.fromhex(one["uuid"].replace("-", ""))[::-1]).ljust(62, b"\0")

    def matches(line, data):
        value, mask, team_at, game_at = line.split()
        assert data[int(game_at):int(game_at) + 4][::-1].hex() in (data_game, "deadbeef")
        return all(a & m == b for a, b, m in zip(data, bytes.fromhex(value), bytes.fromhex(mask))) and int(team_at)
    base = next(one for one in examples if one["kind"] == 3 and one["score"] is not None)
    data_game, good = base["uuid"][24:32], True
    for before in (b"", b"\2\1\x1a", b"\2\1\x1a\2\x0a\x0c"):
        line = answer(h.app.ask("filter", 3, base["team"], base["uuid"][24:32], len(before)))
        at = matches(line, heard(base, before))
        good = good and at and heard(base, before)[at] == base["team"] and len(line.split()[0]) == 124
        good = good and matches(line, heard({"uuid": base["uuid"][:-4] + "1234"}, before))  # another score
        for wrong in (base["uuid"].replace("-03", "-02"), base["uuid"][:21] + "6" + base["uuid"][22:] if base["uuid"][21] != "6" else base["uuid"][:21]
                      + "5" + base["uuid"][22:], base["uuid"][:24] + "deadbeef" + base["uuid"][32:], "7c9e0011" + base["uuid"][8:]):
            good = good and not matches(line, heard({"uuid": wrong}, before))
    expect("Android's filter finds only this leader, whatever the score", bool(good))
    # What a Mac really announced to a Galaxy S9, on 31 December 2026: kind 3, team 1, game 01020304, score 0.
    real = bytes.fromhex("02011a020a0c110700000403020101033b4c1d5a10009e7c").ljust(62, b"\0")
    data_game, other = "01020304", real.replace(b"\1\3\x3b", b"\0\2\x3b")
    expect("it finds the announcement of a real Mac, also as Game Master", matches(answer(h.app.ask("filter", 3, 1, data_game, 6)), real)
           and matches(answer(h.app.ask("filter", 2, 0, data_game, 6)), other) and not matches(answer(h.app.ask("filter", 1, 0, data_game, 6)), other))


def test_connection(folder):
    """The leader's side of a connection, one step at a time."""
    game = t.Game(folder)
    leader, _ = game.join(2)
    phone, token = Phone().scan(leader.player_code(c.HUNTER, NOW)), game.token(1, 1)

    def message(*tokens):
        return x.Outgoing(phone.code.hand_in_key, phone.key, x.HandIn(False, phone.next(), phone.code.entry, phone.public, tokens).to_bytes())

    def connect(packet=23, now=0):
        number = answer(h.app.ask("sender", leader.java, now, packet))
        return lambda what, now, *words: answer(h.app.ask(what, number, now, *words)) if what != "work" else h.app.ask("work")
    asked, one = message(token), connect()
    parts = x.parts(asked.message, 20)
    good = all(one("write", 1, part.hex()) == "true" for part in parts)
    early = one("select", 2, "0000"), one("read", 2), one("select", 2, "0001"), leader.score()
    one("work", 0)
    joiner, whole, number = x.Joiner(), None, 0
    while whole is None:
        assert one("select", 3, number.to_bytes(2).hex()) == "true"
        part = bytes.fromhex(one("read", 3))
        assert len(part) <= 20 and part == bytes.fromhex(one("read", 3))
        whole, number = joiner.add(part), number + 1
    expect("a message and its answer in the smallest packets", good and x.read_results(asked.open_answer(whole), x.HAND_IN, (token,)) == [1])
    expect("the answer is empty until it is saved, and then has no more parts than it says", early == ("true", "", "false", 0)
           and one("select", 4, number.to_bytes(2).hex()) == "false" and leader.score() == 1)
    expect("a wrong selection fails", all(one("select", 4, wrong) == "false" for wrong in ("00", "000000", "ffff")))
    one("write", 5, parts[0].hex())
    expect("part 0 forgets the earlier answer", one("read", 5) == "" and one("select", 5, "0001") == "false")
    expect("after a wrong part only part 0 is accepted", one("write", 5, parts[2].hex()) == one("write", 5, parts[1].hex()) == "false"
           and one("write", 5, parts[0].hex()) == one("write", 5, parts[1].hex()) == "true")
    expect("a message is forgotten after 15 seconds without a part", one("write", 15_006, parts[2].hex()) == "false"
           and [one("write", 20_000 + 15_000 * n, part.hex()) for n, part in enumerate(parts[:3])] == ["true"] * 3)
    expect("a connection is idle after 15 seconds", (one("idle", 65_000), one("idle", 65_001)) == ("false", "true"))

    # An answer that was still being made when the same phone began again must not become the answer to the new message.
    more = tuple(game.token(1, number) for number in (2, 20, 21, 22))
    first, second = message(token), message(*more)
    one = connect(517)
    for part in (*x.parts(first.message, 500), *x.parts(second.message, 500)[:-1]):
        assert one("write", 1, part.hex()) == "true"
    one("work", 0)
    early = one("read", 1)
    one("write", 1, x.parts(second.message, 500)[-1].hex())
    one("work", 0)
    said = x.Joiner().add(bytes.fromhex(one("read", 1)))
    expect("an answer never goes to a later message", early == "" and x.read_results(second.open_answer(said), x.HAND_IN, more) == [1] * 4)
    one = connect(517)
    for part in x.parts(b"\4" + bytes(200), 500):
        one("write", 1, part.hex())
    one("work", 0)
    expect("a message that can't be read gets the answer that isn't encrypted", one("read", 1) == x.UNREADABLE.hex())
    several = [(connect(100), message(game.token(1, n), game.token(1, 3))) for n in range(4, 9)]
    pieces = [x.parts(sent.message, 97) for _, sent in several]
    for number in range(len(pieces[0])):  # all at the same time
        assert all(one("write", 1, each[number].hex()) == "true" for (one, _), each in zip(several, pieces))
    several[0][0]("work", 0)
    said = [x.read_results(sent.open_answer(x.Joiner().add(bytes.fromhex(one("read", 1)))), x.HAND_IN,
                           x.read_content(x.Incoming(leader.message_key(), sent.message).content).tokens) for one, sent in several]
    expect("five phones at the same time each get their own answer", said == [[1, 1]] * 5 and leader.score() == 11, str(said))


def test_link(folder):
    """The app of the hunter and that of the leader, with the connection cut at every step, both ways."""
    game = t.Game(folder)
    leader, _ = game.join(2)
    hunter = h.JavaTaking(game, leader, c.HUNTER)
    path, who = hunter.player.path, (h.private(hunter.phone), hunter.phone.public.hex())
    tokens = [game.token(1, number) for number in (1, 2)] + [game.token(3, 1)]

    def start(some=tokens):
        with hunter.store.change() as state:
            state["tokens"] = {token.hex(): False for token in some}
        hunter.reload()
        leader.java.write_text("".join(line for line in leader.java.read_text().splitlines(keepends=True) if not line.startswith("token ")))
        answer(h.app.ask("openleader", leader.java))

    def send(packet, fault="BEFORE", step=0, broken=0):
        accepted, again, refused, finished, refusal, problem, *numbers = answer(h.app.ask("send", path, *who, leader.java, packet, fault, step, broken)).split()
        connections, closed, steps, ms = map(int, numbers)
        assert connections == closed
        return (int(accepted), int(again), int(refused)), finished == "true", int(refusal), problem, connections, steps, ms

    for packet in (23, 185, 517):
        start()
        *said, connections, steps, _ = send(packet)
        good = said == [(3, 0, 0), True, 0, "none"] and connections == 1 and leader.score() == 3
        chosen = range(steps) if steps < 60 else [*range(8), *range(steps // 2, steps // 2 + 4), *range(steps - 25, steps)]
        for fault in ("BEFORE", "AFTER"):
            for step in chosen:
                start()
                once = send(packet, fault, step, 1)
                good = good and once[:4] == ((3, 0, 0), True, 0, "none") and once[4] == 2 and not hunter.player.to_hand_in()
                start()
                never = send(packet, fault, step, 99)
                had = leader.score()
                good = good and never[:4] == ((0, 0, 0), False, 0, "IOException") and len(hunter.player.to_hand_in()) == 3 and had in (0, 3)
                good = good and send(packet)[:2] == ((3, 0, 0), True) and leader.score() == 3
        expect(f"packets of {packet}: a connection that breaks at any of {len(chosen)} steps, once or always, loses nothing and counts nothing twice",
               good and steps > 6)
    start()
    *said, connections, _, ms = send(517, "BEFORE", 0, 99)
    expect("without a connection it stops within a minute, and has tried often", said[3] == "IOException" and 20 < connections < 32 and 55_000 < ms <= 60_000,
           f"{connections} {ms}")
    *said, connections, _, ms = send(517, "SILENT", 0, 99)
    expect("without an answer it waits 20 seconds each time", said == [(0, 0, 0), False, 0, "IOException"] and connections == 3 and ms < 85_000, f"{connections} {ms}")
    expect("a damaged answer is not believed, and the next one is", send(517, "DAMAGED", 0, 2)[:2] == ((3, 0, 0), True))
    many = [game.token(1, number) for number in range(1, 502)]
    start(many)
    sent = send(517)
    expect("501 tokens go over one connection", sent[:2] == ((501, 0, 0), True) and sent[4] == 1 and leader.score() == 501, f"{sent} {leader.score()}")
    start(many)
    sent = send(517, "BEFORE", sent[5] - 2, 1)  # while the second message is on its way
    expect("the second message is sent again after a broken connection, and the first one isn't", sent[:2] == ((501, 0, 0), True) and sent[4] == 2
           and sent[5] < 20 and leader.score() == 501, str(sent))
    start(many)
    sent = send(517, "GONE", 111, 99)
    expect("if only the first message got through, those tokens are handed in and the rest is not", sent[:4] == ((500, 0, 0), False, 0, "IOException")
           and len(hunter.player.to_hand_in()) == 1, str(sent))
    expect("the minute starts again after every message that got through", sent[6] > 60_000)
    start()
    leader.java.parent.chmod(0o500)
    said = h.app.ask("send", path, *who, leader.java, 517, "BEFORE", 0, 0)
    leader.java.parent.chmod(0o700)
    expect("a leader who can't save is a refusal, without trying on", answer(said).split()[3:7] == ["false", str(x.RECEIVER_PROBLEM), "Refusal", "1"]
           and len(hunter.player.to_hand_in()) == 3)
    other = game.join(3)[0]
    said = answer(h.app.ask("send", path, *who, other.java, 517, "BEFORE", 0, 0)).split()
    expect("a leader who can't read it might be a stranger, so it keeps trying", said[3:6] == ["false", "0", "WrongPart"] and int(said[6]) > 20
           and len(hunter.player.to_hand_in()) == 3)
    told = answer(h.app.ask("cantread", path, *who, other.java, 0)).split()
    expect("the user hears that once, after the second time, while it keeps trying", len(told) == 4 and told[0] == "false" and int(told[1]) > 20
           and told[2] == "2", str(told))
    told = [answer(h.app.ask("cantread", path, *who, leader.java, broken)).split() for broken in (99, 0)]
    expect("but not without a connection, or after a good answer", [len(each) for each in told] == [2, 2] and [each[0] for each in told]
           == ["false", "true"], str(told))


def test_link_slow(folder):
    """What the sender does if the other side is slow, stops, or is replaced."""
    game = t.Game(folder)
    leader, _ = game.join(2)
    hunter = h.JavaTaking(game, leader, c.HUNTER)
    with hunter.store.change() as state:
        state["tokens"] = {game.token(1, number).hex(): False for number in range(1, 502)}
    hunter.reload()
    who = (hunter.player.path, h.private(hunter.phone), hunter.phone.public.hex(), leader.java)
    send = lambda *words: answer(h.app.ask("send", *who, *words)).split()  # noqa: E731
    waiting = lambda: len(hunter.player.to_hand_in())  # noqa: E731
    said = send(517, "SLOW", 0, 99)
    expect("a very slow receiver can't keep the sender busy", said[3:7] == ["false", "0", "IOException", "1"] and int(said[9]) < 160_000 and waiting() == 501,
           str(said))
    said = send(517, "STOPPED", 0, 99)
    expect("a receiver that just stopped takes nothing", said[3:6] == ["false", "0", "IOException"] and waiting() == 501 and leader.score() == 0)
    game.master.replace_leader(2, NOW)
    text = c.code_text(game.join(2)[0].player_code(c.HUNTER, NOW)).encode().hex()
    said = send(517, "MEANWHILE", 50, 1, NOW, text)
    expect("H5: if a new leader's code is scanned halfway, nothing counts and the sender says that it isn't finished",
           said[3:7] == ["false", "0", "none", "1"] and waiting() == 501, str(said))


def test_kind_answer():
    expect("D4: only 07 01 says that the kind of team was stored", answer(h.app.ask("kindstored", x.KIND_STORED.hex())) == "true"
           and all(answer(h.app.ask("kindstored", wrong.hex())) == "false" for wrong in (b"\7", b"\7\2", b"\7\1\0", b"\4\1")))


def test_phone_only(folder):
    """What a phone can meet and the reader can't."""
    game = t.Game(folder)

    def run(word, chip, reply, now=START):
        chip.auth, strange = None, h.Strange(chip, reply)
        h.app.say(word, game.leader.java, "NTAG21x" if isinstance(chip, SimTag) else "NTAG424", chip.uid.hex(), now, "no")
        while (line := h.app.process.stdout.readline().rstrip("\n")).startswith("apdu "):
            h.app.say(strange.answer(bytes.fromhex(line[5:])))
        return line

    chip = game.ready("NTAG424")
    expect("another kind of smart card is not a game card", all(run(word, chip, lambda command: "6e00" if command[1] == 0x64 else None)
           == run(word, chip, lambda command: "6a82" if command[1] == 0xA4 else None) == "refused NOT_GAME" for word in ("add", "load")))
    tag = game.ready("NTAG213")
    expect("a tag of an unknown size is not a game card", all(run(word, tag, lambda command: "e1100900" * 4 if command == b"\x30\3" else None)
           == "refused NOT_GAME" for word in ("add", "load")))
    before = contents(tag)
    expect("a tag that refuses to be written stays as it was", run("load", tag, lambda command: "00" if command[0] == 0xA2 else None)
           .startswith("card ") and contents(tag) == before)
    for page in range(16, 40):  # the tag says yes, but doesn't store this page
        t.put(tag, b"")
        tag.memory[4 * 17:4 * 40] = b"\xee" * 92  # left over from something else
        lost = run("load", tag, lambda command: "0a" if command[0] == 0xA2 and command[1] == page and (page > 16 or command[2]) else None)
        if not lost.startswith("again ") or tag.uid.hex() not in game.leader.state["loading"] or record(tag):
            expect(f"C8: a token that was not stored on page {page} is noticed", False, lost)
    expect("C8: a page that a tag didn't store is noticed", game.team.load(tap(tag), START) == record(tag) and record(tag))
    for number, what in enumerate(("token", "public status")):  # the same for the other kind of card
        chip, writes = game.ready("NTAG424"), []

        def forget(command):
            if command[1] == 0x8D:
                writes.append(command)
                if len(writes) == number + 1:
                    before = contents(chip)[0]
                    data, sw1, sw2 = chip.transmit(command)
                    chip.files = before
                    return bytes([*data, sw1, sw2]).hex()
            return None
        lost = run("load", chip, forget)
        expect(f"C8: a card that didn't store the {what} is noticed", lost.startswith("again ") and chip.uid.hex() in
               game.leader.state["loading"] and game.team.load(tap(chip), START) == record(chip) and cards.look(tap(chip)).carries)
    fresh = t.new_chip("NTAG213")
    game.prepare(fresh)
    lost = run("add", fresh, lambda command: "0a" if command[0] == 0xA2 else None, NOW)
    expect("F7: a tag that didn't store its team isn't counted yet", lost.startswith("again ") and fresh.uid.hex() not in
           game.leader.state["cards"] and game.team.add(tap(fresh), NOW))


def test_clock(folder):
    """F7: with a clock that was set back, nobody knows how long ago the card was lost."""
    for cut in range(1, 40):
        game, chip = t.Game(folder), t.new_chip("blank-NTAG213")
        game.prepare(chip)
        t.cut_at(chip, cut, "erased", lambda: game.team.add(tap(chip), NOW))
        if not any(chip.memory[60:64]):
            break
    before = contents(chip)
    expect("F7: a tag that lost its mark is not finished if the clock went back", game.leader.state["adding"] and not any(chip.memory[60:64])
           and refused(game.team.add, tap(chip), NOW - 1) == cards.NOT_GAME and contents(chip) == before
           and game.team.add(tap(chip), NOW + 120))
    path = game.leader.java
    path.write_text(path.read_text().replace("issued 0", "issued 5"))
    text, before = path.read_text(), contents(chip)
    failed = h.app.tap(chip, "load", path, "NTAG21x", chip.uid.hex(), START, "no").startswith("storage")
    expect("a file that something else changed is not overwritten, and the card stays as it was", failed and path.read_text() == text
           and contents(chip) == before)


def test_commands(folder):
    """How many times the phone talks to the card: that is most of the time that a tap takes."""
    for kind, most in (("NTAG424", (13, 16)), ("NTAG213", (13, 37))):
        game, chip, used = t.Game(folder), t.new_chip(kind), []
        game.prepare(chip)
        for action in (lambda: game.team.add(tap(chip), NOW), lambda: game.team.load(tap(chip), START)):
            action()
            used.append(h.app.commands)
        expect(f"{kind}: adding a card needs at most {most[0]} commands, and loading a token {most[1]}",
               used[0] <= most[0] and used[1] <= most[1], str(used))


def test_limit_kept(folder):
    """T12 with the app closed in between, and D3."""
    game = t.Game(folder, limit=2)
    chips = [game.ready("NTAG213") for _ in range(3)]
    game.team.load(tap(chips[0]), START)
    chips[1].cut = chips[1].count + 12
    interrupted = h.app.tap(chips[1], "load", game.leader.java, "NTAG21x", chips[1].uid.hex(), START, "no").startswith("again")
    chips[1].cut = None
    game.leader = rules.Leader(game.leader.store.path)
    expect("T6: a token that never reached its card counts for the limit", interrupted and game.team.left() == 0
           and refused(game.team.load, tap(chips[2]), START) == cards.LIMIT)
    game.master.replace_leader(1, NOW)
    new = cards.TeamCards(game.join(1)[0])
    expect("D3: a new leader has the full limit", new.left() == 2 and new.load(tap(chips[2]), START))


def main(jdk, parts):
    with tempfile.TemporaryDirectory() as folder:
        (Path(folder) / "classes").mkdir()
        h.app = h.App(jdk, f"{folder}/classes")
        rules.Leader, cards.TeamCards = JavaLeader, JavaTeam
        h.know_receivers()
        for part in parts or ("formats", "link", *t.KINDS):
            if part == "formats":
                test_examples()
                test_changed_answers()
                test_kind_answer()
                test_points()
                test_announcement()
                for test in (test_join, test_codes, test_tokens, test_storage, test_leaving, test_leaving_damaged, test_phone_only, test_clock,
                             test_tokens_kept, test_cut_hand_in, test_receiving, test_leader_storage, test_leader_at_once,
                             r.test_team_kind, r.test_hunters, r.test_counting, r.test_limit, r.test_order, r.test_replacing,
                             r.test_fake_leader, r.test_complete, r.test_replay, r.test_times, r.test_result, r.test_large,
                             test_commands, test_limit_kept, t.test_refused_cards):
                    test(folder)
                t.Taking = h.JavaTaking  # both halves of the app in one game
                t.test_whole_chain(folder)
                t.test_player(folder)
                t.Taking = h.PythonTaking
                continue
            if part == "link":
                test_connection(folder)
                test_link(folder)
                test_link_slow(folder)
                continue
            for test in (t.test_preparing, t.test_loading, t.test_teams, t.test_cut, t.test_other_action, t.test_leader_between, t.test_mixed,
                         t.test_taking, t.test_nothing_lost):
                test(folder, part)
        if parts != ["link"]:
            expect(f"the app's code took part in {JavaTeam.taps} taps", JavaTeam.taps > 5)
        h.app.process.stdin.close()
        h.app.process.wait()
    print(f"ALL PASSED ({t.t.passed})")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2:])
