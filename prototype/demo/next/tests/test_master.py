#!/usr/bin/env python3
"""Tests the Game Master on a Mac: its side of a connection, and its window, against the app's own code for leaders and receivers. Bluetooth
and the cards are pretended, and the connection breaks off at every step.

usage: test_master.py JDK [connection | visits | packets-23 | packets-185 | packets-517 | helper | window ...]   without a part: all of them. window needs a screen; the others don't
"""
import base64
import hashlib
import itertools
import json
import os
import queue
import socket
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path
from unittest import mock

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import test_hunter as h  # noqa: E402  (first: it makes the other modules findable)
from test_hunter import answer  # noqa: E402
from test_cards import NOW, c, cards, expect, rules, tap, x  # noqa: E402
from test_rules import Phone  # noqa: E402

import mac_link  # noqa: E402
import receiver  # noqa: E402

t = h.t


class Air:
    """Takes the place of mac/Helper.swift, and of the radio of a phone."""

    def __init__(self, packet=517):
        self.packet, self.announced, self.state, self.texts, self.starts = packet, "", "on", [], 0
        self.steps, self.cut, self.after, self.broken, self.stop = 0, None, False, 0, None
        self.answers, self.asked, self.no_codes, self.waited = {}, 0, False, False

    @staticmethod
    def rows(text):
        """Not a QR code, but another picture for every text."""
        bits = f"{int.from_bytes(hashlib.sha256(text.encode()).digest()):0256b}"
        return [bits[at:at + 16] for at in range(0, 256, 16)]

    def start(self, path):
        self.starts += 1
        self.socket = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.socket.connect(path)
        threading.Thread(target=self._run, args=(self.socket,), daemon=True).start()

    def _run(self, current):
        for line in current.makefile("rb"):
            values = json.loads(line)
            if "ask" in values:
                self.answers[values["ask"]].put(values)
                continue
            if values["command"] == "qr":
                self.texts.append(values["text"])
                if self.no_codes:
                    self._send({"id": values["id"], "error": "no codes"})
                    continue
                reply = {"rows": self.rows(values["text"])}
            else:
                self.announced = values["uuid"]
                reply = {"state": self.state, "announcing": self.state == "on" and bool(self.announced), "problem": ""}
            for each in ({"id": values["id"] - 1, "error": "late"}, {"id": values["id"], **reply}):  # a late answer must be ignored
                self._send(each)

    def _send(self, values):
        self.socket.sendall(json.dumps(values).encode() + b"\n")

    def ask(self, phone, what, data=b"", offset=0):
        self.asked += 1
        number = self.asked
        self.answers[number] = queue.Queue()
        self._send({"ask": number, "what": what, "phone": phone, "offset": offset, "room": self.packet - 3, "data": base64.b64encode(data).decode()})
        reply = self.answers[number].get(timeout=10)
        del self.answers[number]
        return base64.b64decode(reply.get("data", "")) if reply["good"] else None

    def read(self, phone):
        """As a phone does it: in pieces, if the value doesn't fit in one packet."""
        value = b""
        while True:
            piece = self.ask(phone, "read", offset=len(value))[:self.packet - 1]
            value += piece
            if len(piece) < self.packet - 1:
                return value

    # --- the app's code as the phone

    def app_line(self, *words, phone="a phone"):
        """Runs a command of the app that needs the radio. The first connections, as many as broken, break off at step cut."""
        self.connections = 0
        h.app.say(*words)
        while (line := h.app.process.stdout.readline().rstrip("\n")).startswith("radio "):
            h.app.say(self._step(line.split(" ")[1:], phone))
        return line

    def app(self, *words, **options):
        return answer(self.app_line(*words, **options)).split(" ")

    def _step(self, words, phone):
        if words[0] == "connect":
            self.connections += 1
            self.steps = 0
        now = self.connections <= self.broken and self.steps == self.cut
        self.steps += 1
        if now and not self.after:
            return "cut"
        if words[0] == "connect":
            reply = str(self.packet - 3)
        elif words[0] == "read":
            # The time in the app is pretended, but the Mac really has to work. So the app always hears once that the answer isn't there yet,
            # and then gets it, however busy this computer is. Otherwise the number of steps would differ each time.
            reply, deadline = b"", time.monotonic() + 30
            while self.waited and not reply:
                assert time.monotonic() < deadline, "no answer from the Mac"
                reply = self.read(phone)
                time.sleep(0 if reply else .005)
            reply, self.waited = reply.hex(), True
        else:
            data = bytes.fromhex(words[1])
            assert len(data) <= self.packet - 3
            self.waited = self.waited and words[0] != "message"
            reply = "cut" if self.ask(phone, words[0], data) is None else "ok"
        if self.steps - 1 == self.stop:
            return f"stop {reply}"
        return "cut" if now else reply


def test_connection(folder):
    """One step at a time, with a pretended clock."""
    work, got = [], []

    def act(data):
        got.append(data)
        return x.parts(data[::-1])
    one = receiver.Connection(act, work.append, 0)
    message = bytes(range(256)) * 5
    parts = x.parts(message, 20)

    def work_now():
        for each in work:
            each()
        work.clear()

    def whole(size):
        joiner, number = x.Joiner(), 0
        while True:
            assert one.select(number.to_bytes(2), 3)
            part = one.read(0, 3)
            assert 0 < len(part) <= size
            found = joiner.add(part)
            if found is not None:
                return found, number + 1
            number += 1
    good = all(one.write(part, 1, 20) for part in parts)
    early = one.select(b"\0\0", 2), one.read(0, 2), one.select(b"\0\1", 2), got[:]
    work_now()
    said, count = whole(20)
    expect("a message and its answer in the smallest packets", good and got == [message] and said == message[::-1])
    expect("the answer is empty until it is saved, and then has no more parts than it says", early == (True, b"", False, [])
           and not one.select(count.to_bytes(2), 3))
    expect("a wrong selection fails", not any(one.select(wrong, 3) for wrong in (b"", b"\0", b"\0\0\0", b"\xff\xff")))
    one.select(b"\0\0", 3)
    first = one.read(0, 3)
    expect("a part can be read in pieces, and not past its end", one.read(7, 3) == first[7:] and one.read(len(first), 3) == b""
           and one.read(len(first) + 1, 3) is None)
    one.write(parts[0], 5)
    expect("part 0 forgets the earlier answer", one.read(0, 5) == b"" and not one.select(b"\0\1", 5))
    expect("after a wrong part only part 0 is accepted", not one.write(parts[2], 5) and not one.write(parts[1], 5)
           and one.write(parts[0], 5) and one.write(parts[1], 5))
    expect("a message is forgotten after 15 seconds without a part", not one.write(parts[2], 20.1)
           and one.write(parts[0], 30) and one.write(parts[1], 45) and one.write(parts[2], 60))
    for part in (*x.parts(b"first" * 9), *x.parts(b"second" * 200)[:-1]):
        assert one.write(part, 70)
    work_now()
    early = one.read(0, 70)
    one.write(x.parts(b"second" * 200)[-1], 70)
    work_now()
    expect("an answer never goes to a later message", early == b"" and whole(500)[0] == (b"second" * 200)[::-1])
    one = receiver.Connection(lambda _: [x.UNREADABLE], work.append, 0)
    one.write(x.parts(b"what")[0], 1, 20)
    work_now()
    expect("the answer that isn't encrypted stays as it is", one.read(0, 1) == x.UNREADABLE)

    def closing(_):
        raise RuntimeError("cannot schedule new futures after shutdown")
    expect("a Mac that is closing takes nothing", not receiver.Connection(act, closing, 0).write(x.parts(b"what")[0], 1))
    many = receiver.Receiver(act, work.append)
    first, second = many.connection("a", 0), many.connection("b", 500)
    expect("every phone has its own connection, and one that left is forgotten", first is not second and many.connection("a", 600) is first
           and many.connection("b", 1100) is second and many.connection("a", 1101) is not first)


class Player:
    """The app as a hunter or receiver."""

    def __init__(self, folder, leader, role, *tokens):
        self.path, self.phone = Path(tempfile.mkdtemp(dir=folder)) / "player.txt", Phone()
        answer(h.app.ask("join", self.path, NOW, c.code_text(leader.player_code(role, NOW)).encode().hex()))
        self.carry(*tokens)

    def carry(self, *tokens):
        with h.File(self.path).change() as state:
            state["tokens"] = {token.hex(): False for token in tokens}

    def hand_in(self, air, **options):
        accepted, again, refused, finished, refusal, problem, _ = air.app("handover", self.path, h.private(self.phone), self.phone.public.hex(), **options)
        return (int(accepted), int(again), int(refused)), finished == "true", int(refusal), problem

    def left(self):
        return len(h.File(self.path).state["tokens"]) - sum(h.File(self.path).state["tokens"].values())


class Chief:
    """The app as a leader."""

    def __init__(self, folder):
        self.folder, self.phone = Path(tempfile.mkdtemp(dir=folder)), Phone()
        self.path = self.folder / "leader.txt"

    def _who(self):
        return h.private(self.phone), self.phone.public.hex()

    def join(self, air, text, hunted, now=NOW, **options):
        """(finished, refusal, problem, whether the code was refused)"""
        said = air.app("visitjoin", self.path, text.encode().hex(), now, *self._who(), "yes" if hunted else "no", self.folder, **options)
        self.game = said[8]
        return said[3] == "true", int(said[4]), said[5], said[7] == "true"

    def visit(self, air, tokens=True, **options):
        said = air.app("visit", self.path, *self._who(), "yes" if tokens else "no", **options)
        return tuple(map(int, said[:3])), said[3] == "true", int(said[4]), said[5]

    def receive(self, phone, *tokens):
        return answer(h.app.ask("addtokens", self.path, phone.hex(), *(token.hex() for token in tokens)))

    def reopen(self):
        answer(h.app.ask("openleader", self.path))

    def state(self):
        """(kind, whether the Game Master knows, replaced, tokens to hand in, score)"""
        kind, told, replaced, waiting, score = answer(h.app.ask("leaderstate", self.path)).split()
        return int(kind), told == "true", replaced == "true", int(waiting), int(score)


def test_visits(folder, packets=(), rest=True):
    """The connection breaks off once, or every time until the app gives up; after that everything is repeated."""
    game, air = None, Air()

    def receive(data):
        return game.master.receive(data, NOW).parts
    link = mac_link.Link(receive, air.start)
    link.announce("")
    team = lambda number=2: game.master.state["teams"][str(number)]  # noqa: E731
    code = lambda number: c.code_text(game.master.leader_code(number, NOW))  # noqa: E731

    def fresh():
        nonlocal game
        air.broken, game = 0, t.Game(folder)
        return Chief(folder), code(2)

    def breaks(steps):
        """Every step if there are few, and otherwise some of every kind."""
        for cut in range(steps) if steps < 40 else [*range(4), *range(steps // 3, steps // 3 + 3), *range(steps - 14, steps)]:
            for after in (False, True):
                yield cut, after

    def joined_once(chief):
        leaders = team()["leaders"]
        return (len(leaders) == 1 and leaders[0]["phone"] == chief.phone.public.hex() and team()["kind"] == x.HUNTERS
                and chief.state()[:3] == (x.HUNTERS, True, False))
    done, gave_up = (True, 0, "none", False), (False, 0, "IOException", False)
    for air.packet in packets:
        chief, text = fresh()
        joined, steps, stopped = chief.join(air, text, False), air.steps, [0, 0]
        expect(f"packets of {air.packet}: a leader joins and tells the kind of team in one connection", joined == done and joined_once(chief)
               and air.connections == 1 and chief.game == c.game_id(x.public_bytes(game.master.message_key())).hex())
        for air.cut, air.after in breaks(steps):
            chief, text = fresh()
            air.broken = 1
            if chief.join(air, text, False) != done or air.connections != 2 or not joined_once(chief):
                expect("joining goes on after a broken connection", False, f"{air.cut} {air.after}")
            chief, text = fresh()
            air.broken = 99
            said = chief.join(air, text, False)
            if said not in (gave_up, done) or said == done and not joined_once(chief):
                expect("joining gives up when no connection holds", False, f"{air.cut} {air.after}")
            stopped[said == done] += 1
            air.broken = 0
            if chief.path.exists():  # it had joined, and only the kind of team was not told, or not confirmed
                chief.reopen()
                right = chief.visit(air, tokens=False)[1:] == (True, 0, "none")
            else:
                right = chief.join(air, text, False) == done
            if not right or not joined_once(chief):
                expect("joining can be repeated", False, f"{air.cut} {air.after}")
        # If only the end of the first message always breaks off, the phone has joined, and the shorter second message gets through.
        expect(f"packets of {air.packet}: joining works after a break at {sum(stopped)} places, and gives up if it goes on", min(stopped) > 5,
               str(stopped))

        hunter = os.urandom(65)
        chief, text = fresh()
        chief.join(air, text, False)
        hunted = game.leader
        chief.receive(hunter, *(game.token(1, number) for number in (1, 2, 3)))
        player = Player(folder, hunted, c.RECEIVER, game.token(1, 4), game.token(1, 5))
        waiting = chief.state()[3:] == (3, 3)
        good = chief.visit(air) == ((3, 0, 0), True, 0, "none") and chief.state()[3:] == (0, 3) and waiting and air.connections == 1
        leader_steps = air.steps
        good = good and player.hand_in(air) == ((2, 0, 0), True, 0, "none") and player.left() == 0
        expect(f"packets of {air.packet}: a leader and a receiver hand in", good and game.master.handed_in(1) and game.master.handed_in(2)
               and (game.master.result().delivered, game.master.result().captured) == (2, 3))
        for who, steps in ((chief, leader_steps), (player, air.steps)):
            for air.cut, air.after in breaks(steps):
                before = game.master.state["tokens"]
                if who is player:
                    player.carry(game.token(1, 4), game.token(1, 5))
                else:
                    chief.path.write_text(chief.path.read_text().replace("handedin 3\n", ""))
                    chief.reopen()
                hand_in = who.visit if who is chief else who.hand_in
                count = (3, 0, 0) if who is chief else (2, 0, 0)
                air.broken = 1
                good = good and hand_in(air) == (count, True, 0, "none") and air.connections == 2
                if who is player:
                    player.carry(game.token(1, 4), game.token(1, 5))
                else:
                    chief.path.write_text(chief.path.read_text().replace("handedin 3\n", ""))
                    chief.reopen()
                air.broken = 99
                good = good and hand_in(air) == ((0, 0, 0), False, 0, "IOException") and (chief.state()[3] == 3 if who is chief else player.left() == 2)
                air.broken = 0
                good = good and hand_in(air) == (count, True, 0, "none") and game.master.state["tokens"] == before
        expect(f"packets of {air.packet}: handing in works after a break at every kind of step, and counts nothing twice", good)

    if not rest:
        link.close()
        return
    air.packet = 517
    chief, text = fresh()
    other, late = Chief(folder), Chief(folder)
    chief.join(air, text, True)
    expect("a code works for one phone", other.join(air, text, True) == (False, 0, "none", True) and not other.path.exists() and air.connections == 1)
    expect("the same phone may ask again", chief.path.unlink() is None and chief.join(air, text, True) == done and len(team()["leaders"]) == 1)
    expect("D4: a leader who changes the kind of team tells it again", answer(h.app.ask("setkind", chief.path, x.HUNTERS)) == ""
           and chief.state()[:2] == (x.HUNTERS, False) and chief.visit(air, tokens=False)[1] and team()["kind"] == x.HUNTERS and chief.state()[1])
    answer(h.app.ask("setkind", chief.path, x.HUNTERS))
    expect("H6: also when it is the same kind as before", chief.state()[:2] == (x.HUNTERS, False) and chief.visit(air, tokens=False)[1])
    sequence = team()["leaders"][0]["sequence"]
    chief.visit(air, tokens=False)
    expect("and not when the Game Master knows it", team()["leaders"][0]["sequence"] == sequence)
    start = game.master.state["start"]
    choose = lambda kind, now: answer(h.app.ask("choosekind", chief.path, kind, now))  # noqa: E731
    expect("D4: until the start, a leader can choose another kind", choose(x.HUNTED, start - 1) == "true" and chief.state()[:2] == (x.HUNTED, False)
           and choose(x.HUNTERS, start - 1) == "true" and chief.visit(air, tokens=False)[1] and chief.state()[:2] == (x.HUNTERS, True))
    expect("D4: from the start on it is fixed, and a refused choice changes nothing", choose(x.HUNTED, start) == "false"
           and choose(x.HUNTED, start + 3600) == "false" and chief.state()[:2] == (x.HUNTERS, True))
    expect("H6: but the same kind can be told again", choose(x.HUNTERS, start) == "true" and chief.state()[:2] == (x.HUNTERS, False)
           and chief.visit(air, tokens=False)[1] and chief.state()[1])
    saved = chief.path.read_text()
    chief.path.write_text(saved.replace("kind 2 1\n", ""))
    chief.reopen()
    first = chief.state()[0] == 0 and choose(x.HUNTED, start + 60) == "true" and chief.state()[:2] == (x.HUNTED, False)
    expect("D4: after the start, the first choice is still possible, and then it is fixed", first and choose(x.HUNTERS, start + 60) == "false")
    chief.path.write_text(saved)
    chief.reopen()
    chief.receive(os.urandom(65), game.token(1, 1))
    game.master.replace_leader(2, NOW)
    said = chief.visit(air)
    chief.reopen()
    expect("N1: a replaced leader hears that, once and for all", said == ((0, 0, 0), False, x.NOT_ALLOWED, "Refusal") and chief.state()[2:4] == (True, 1)
           and air.connections == 1)
    expect("N5: the old code is refused", late.join(air, text, True)[3] and late.join(air, code(2), True) == done and late.state()[2] is False)
    strange, text = Chief(folder), code(3)
    fresh()
    said = strange.join(air, text, True)
    expect("a Mac with another game might be a stranger, so the app keeps trying, and joins nothing", said == (False, 0, "WrongPart", False)
           and air.connections > 20 and not strange.path.exists())

    steps = []
    for number in itertools.count():
        chief, text = fresh()
        air.stop = number
        try:
            chief.join(air, text, False)
            break  # it was done before this step
        except AssertionError as exc:
            assert "InterruptedException" in str(exc), exc
        air.stop = None
        steps.append(chief.path.exists())
        if chief.path.exists():
            chief.reopen()
        right = chief.visit(air, tokens=False)[1] if chief.path.exists() else chief.join(air, text, False) == done
        if not right or not joined_once(chief):
            expect("after Stop, joining can go on", False, str(number))
    air.stop = None
    expect("Stop at any moment never leaves half a change, and joining can go on", len(steps) > 8 and steps == sorted(steps) and len(set(steps)) == 2, str(steps))

    chief, text = fresh()
    chief.join(air, text, False)
    chief.receive(os.urandom(65), game.token(1, 1))
    chief.visit(air)
    chief.receive(os.urandom(65), game.token(1, 2))
    chief.reopen()
    waiting = chief.state()[3]
    answer(h.app.ask("leaveleader", chief.path, chief.folder))
    chief.join(air, text, False)
    expect("after leaving and joining again, the phone still knows what was handed in", waiting == chief.state()[3] == 1
           and chief.visit(air)[0] == (2, 0, 0) and chief.state()[3] == 0)
    lines = chief.path.read_text()
    wrong = [h.app.ask("openleader", chief.path) for text in ("handedin 3", "handedin -1") if chief.path.write_text(lines.replace("handedin 2", text))]
    chief.path.write_text(lines.replace("handedin 2\n", "").replace("kind 2 1\n", ""))
    chief.reopen()
    expect("a wrong number is noticed, and a file of the app before this one can be read", all(line.startswith("storage") for line in wrong)
           and len(wrong) == 2 and chief.state() == (0, False, False, 2, 2))

    chief, text = fresh()
    chief.folder.chmod(0o500)
    failed = air.app_line("visitjoin", chief.path, text.encode().hex(), NOW, *chief._who(), "no", chief.folder)
    chief.folder.chmod(0o700)
    expect("a phone that can't save hasn't joined, and can join later", failed.startswith("storage") and not chief.path.exists()
           and chief.join(air, text, False) == done and joined_once(chief))

    chief, text = fresh()
    chief.join(air, text, False)
    hunted = game.leader
    many = [game.token(1, number) for number in range(1, 502)]
    chief.receive(os.urandom(65), *many)
    said = chief.visit(air)
    expect("501 tokens go in two messages over one connection", said == ((501, 0, 0), True, 0, "none") and air.connections == 1
           and game.master.result().captured == 501 and game.master.handed_in(2), str(said))
    with h.t.mock.patch.object(rules.Store, "save", side_effect=OSError("full")):
        chief.receive(os.urandom(65), game.token(1, 700))
        said = chief.visit(air)
    expect("a Mac that can't save says so, and the tokens still wait", said[1:3] == (False, x.RECEIVER_PROBLEM) and chief.state()[3] == 1
           and chief.visit(air)[:2] == ((502, 0, 0), True) and chief.state()[3] == 0, str(said))

    player = [Player(folder, hunted, c.RECEIVER, game.token(1, number), game.token(1, 600)) for number in range(601, 606)]
    results = []

    def one(each):
        """Python as the phone, because the app here does one thing at a time."""
        number, tokens = player.index(each), [bytes.fromhex(token) for token in h.File(each.path).state["tokens"]]
        master = x.public_bytes(game.master.message_key())
        entry = c.read_code(c.code_text(hunted.player_code(c.RECEIVER, NOW)), NOW).entry
        asked = x.Outgoing(master, each.phone.key, x.HandIn(False, 1, entry, each.phone.public, tuple(tokens)).to_bytes())
        for part in x.parts(asked.message, 100):
            assert air.ask(f"phone {number}", "message", part) is not None
        while not (first := air.ask(f"phone {number}", "read")):
            time.sleep(.01)
        joiner, at = x.Joiner(), 0
        while (whole := joiner.add(first)) is None:
            at += 1
            assert air.ask(f"phone {number}", "select", at.to_bytes(2)) is not None
            first = air.ask(f"phone {number}", "read")
        results.append(x.read_results(asked.open_answer(whole), x.HAND_IN, tokens))
    threads = [threading.Thread(target=one, args=(each,)) for each in player]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    expect("five receivers at the same time each get their own answer, and a token that all had counts once",
           sorted(results) == [[1, 1], *[[1, 2]] * 4] and game.master.result().delivered == 6, str(results))
    link.close()


def test_helper(folder):
    """The connection between Python and the helper."""
    air = Air()
    link = mac_link.Link(lambda _: [x.UNREADABLE], air.start)
    ready = link.announce("some uuid")
    air.state = "off"
    off = link.announce("some uuid")
    expect("the window hears whether phones can connect", ready == "" and "off" in off and air.announced == "some uuid")
    air.state = "denied"
    expect("without permission it says where to give it", "System Settings" in link.announce(""))
    air.state = "on"
    air.socket.shutdown(socket.SHUT_RDWR)
    deadline = time.monotonic() + 5
    while link._socket and time.monotonic() < deadline:
        time.sleep(.01)
    expect("a helper that stopped is started again", link.announce("again") == "" and air.starts == 2 and air.announced == "again")
    start, wrong = air.start, []

    def stops_at_once(path):
        start(path)
        air.socket.shutdown(socket.SHUT_RDWR)
    air.socket.shutdown(socket.SHUT_RDWR)
    with mock.patch.object(link, "_start", stops_at_once):
        for _ in range(100):
            try:
                link.announce("x")
                wrong.append("announced")
            except mac_link.BleError:
                pass  # any other error fails here
    starts = air.starts
    expect("a helper that stops every time only gives an error", not wrong and starts > 50, str(starts))
    link.close()
    try:
        link.announce("late")
        closed = False
    except mac_link.BleError:
        closed = True
    expect("after closing, nothing starts again", closed and air.starts == starts)
    checked = subprocess.run(["swiftc", "-typecheck", mac_link.SOURCE], capture_output=True, text=True)
    expect("the real helper can be compiled", checked.returncode == 0, checked.stderr[:500])


def test_window(folder):
    """A whole game: the window, the app as two leaders and a receiver, and pretended cards."""
    import mac_master
    home, air, clock, chips, said, busy = Path(tempfile.mkdtemp(dir=folder)) / "game", Air(), [NOW], [], [], []

    def question(title, text, **_):
        said.append(text)
        busy.append(title == "Card" and window.busy and not usable())
        return True

    def make():
        window = mac_master.Window(home, air.start, lambda wait: tap(chips[0]), lambda: clock[0])
        for kind in ("TRadiobutton", "TButton", "TEntry", "Treeview"):  # somebody who uses this computer meanwhile must not play along
            for event in window.bind_class(kind):
                window.unbind_class(kind, event)
        window.protocol("WM_DELETE_WINDOW", lambda: None)
        return window

    def until(done, seconds=10):
        deadline = time.monotonic() + seconds
        while not done() and time.monotonic() < deadline:
            window.update()
            time.sleep(.01)
        window.update()
        return done()
    log = lambda: window.log.get("1.0", "end")  # noqa: E731
    row = lambda team: window.table.item(str(team))["values"]  # noqa: E731
    usable = lambda: {name for name, button in window.buttons.items() if str(button["state"]) == "normal"}  # noqa: E731

    def on_card(chip, button):
        chips[:] = [chip]
        window.buttons[button].invoke()
        assert until(lambda: not window.busy and window.calls.empty())
        return log().rstrip().rsplit("\n", 1)[-1]

    def shown(team):
        """The code on the screen for the leader of this team."""
        window.table.selection_set(str(team))
        if not until(lambda: window.code and window.code.team == team and c.code_text(window.code) in air.texts and window.picture.winfo_manager()):
            return None
        return c.code_text(window.code)

    with (mock.patch.object(mac_master.messagebox, "askyesno", question), mock.patch.object(mac_master.messagebox, "showinfo", question),
          mock.patch.object(mac_master.messagebox, "showerror", question), mock.patch.object(mac_master, "KEYS", Path(folder) / "none")):
        window = make()
        window.update()
        expect("without a game, cards can only be looked at and restored", usable() == {"new", "look", "restore"} and air.announced == "")
        window.buttons["new"].invoke()
        window.fields["teams"].delete(0, "end")
        window.fields["teams"].insert(0, "9")
        window.start_button.invoke()
        window.busy = True
        for name, value in (("teams", "3"),):
            window.fields[name].delete(0, "end")
            window.fields[name].insert(0, value)
        refused = said[-1]
        window.start_button.invoke()
        window.busy = False
        expect("no new game while a card is being written", window.game is None and "card is ready" in said[-1] and window.dialog.grab_status())
        expect("a game that isn't possible is refused", window.game is None and "Not possible" in refused and window.dialog.winfo_exists())
        for name, value in (("teams", "3"), ("minutes", "60"), ("limit", "20")):
            window.fields[name].delete(0, "end")
            window.fields[name].insert(0, value)
        window.start_button.invoke()
        game_id = c.game_id(x.public_bytes(window.game.message_key()))
        expect("a new game", not window.dialog.winfo_exists() and window.game.state["limit"] == 20 and window.game.state["end"] == NOW + 3600
               and len(window.table.get_children()) == 3 and usable() == set(window.buttons))
        window.update()
        for event in ("<Enter>", "<Button-1>", "<ButtonRelease-1>"):
            window.modes[x.MASTER_RECEIVES].event_generate(event, x=5, y=5)
        window.update()
        expect("a click of somebody else doesn't change this test", window.mode.get() == x.MASTER_JOIN)
        expect("it announces that leaders can join", until(lambda: air.announced == x.Announcement(x.MASTER_JOIN, 0, game_id).uuid()),
               f"{air.announced}, choice {window.mode.get()}, {window.radio.get()}")

        chip, tag = t.new_chip("NTAG424"), t.new_chip("NTAG213")
        before = [t.contents(each) for each in (chip, tag)]
        expect("cards are prepared", "Cards out: 1" in on_card(chip, "prepare") and "Cards out: 2" in on_card(tag, "prepare")
               and "no team yet, empty" in on_card(chip, "look"))
        red, blue = Chief(folder), Chief(folder)
        text = shown(1)
        expect("the code of a team without a leader is on the screen", bool(text))
        window.update()
        same = lambda text: (window.image.width(), window.image.data()) == (lambda i: (i.width(), i.data()))(mac_master.qr_image(window, air.rows(text)))  # noqa: E731
        right = same(text)
        air.no_codes, hold, qr = True, threading.Event(), window.link.qr

        def slow_qr(text):
            hold.wait(5)
            return qr(text)
        with mock.patch.object(window.link, "qr", slow_qr):
            window.table.selection_set("2")
            until(lambda: "blue" in window.who.get())
            hidden = not window.picture.winfo_manager()
            hold.set()
        failed = until(lambda: "can't be shown" in log() and window.code is None) and not window.picture.winfo_manager()
        air.no_codes = False
        expect("the picture is the code of this team, and never that of another", right and hidden and failed and same(shown(3)) and same(shown(1)))
        expect("red joins, and the window shows it", red.join(air, text, True)[0] and until(lambda: row(1)[1:3] == ["leader 1", "hunted"])
               and window.code is None and not window.picture.winfo_manager() and "Red has a leader now." in log())
        expect("blue joins", blue.join(air, shown(2), False)[0] and until(lambda: row(2)[1:3] == ["leader 1", "hunters"]) and row(3)[1] == "not joined")

        window.quit_app()
        closed, window = window, make()  # Tk can't stand that the old one is cleaned up by another thread
        window.update()
        expect("after closing the window the game goes on", row(1)[1] == "leader 1" and "goes on" in log()
               and until(lambda: air.announced == x.Announcement(x.MASTER_JOIN, 0, game_id).uuid()))
        clock[0] = NOW + 3600
        window.modes[x.MASTER_RECEIVES].invoke()
        expect("it announces that it receives, and the log says so", until(lambda: "Phones can hand in now" in log()) and until(lambda: air.announced == x.Announcement(x.MASTER_RECEIVES, 0, game_id).uuid()))
        made = lambda number: t.t.Game.token(mock.Mock(master=window.game), 1, number)  # noqa: E731
        code = answer(h.app.ask("show", red.path, c.RECEIVER, NOW))
        receiver_red = Player(folder, mock.Mock(player_code=lambda role, now: c.read_code(code, NOW)), c.RECEIVER, made(1), made(2))
        blue.receive(os.urandom(65), made(2), made(3), made(4))
        expect("the receiver of red hands in", receiver_red.hand_in(air) == ((2, 0, 0), True, 0, "none") and until(lambda: row(1)[3:] == [2, "yes"])
               and "A receiver of Red handed in 2: 2 accepted." in log())
        expect("the leader of blue hands in, and captured beats delivered", blue.visit(air) == ((3, 0, 0), True, 0, "none")
               and until(lambda: row(2)[3:] == [3, "yes"]) and row(1)[3] == 1)
        window.table.selection_set("3")
        window.buttons["result"].invoke()
        expect("G48: the result", said[-1] == "Not handed in yet: Green\nHunted 1 - Hunters 3\n\nBest hunted team\n  1  Red  1\n\nBest hunters\n"
               "  1  Blue  3\n\nNothing handed in: Green", said[-1])
        window.buttons["close"].invoke()
        expect("G75: a team can be closed", row(3)[4] == "yes" and "Close green" in said[-1])
        window.table.selection_set("2")
        window.buttons["replace"].invoke()
        text = shown(2)
        expect("G47: a leader can be replaced, and the new code is shown", bool(text) and row(2)[1] == "not joined" and row(2)[3] == 3
               and blue.visit(air)[2] == x.NOT_ALLOWED and until(lambda: "REFUSED" in log()))
        window.modes[0].invoke()
        expect("Bluetooth can be switched off", until(lambda: air.announced == ""))

        token = c.make_token(rules.load_key(window.game.state["teams"]["1"]["key"]), bytes.fromhex(window.game.state["teams"]["1"]["leaders"][0]["join_key"]),
                             1, 0, 9, NOW, tag.uid)
        with mock.patch.object(cards.CardStock, "restore", autospec=True, side_effect=cards.CardStock.restore) as restoring:
            t.put(tag, token)
            tag.memory[4 * 15:4 * 16] = b"CF\x03\1"
            asked = len(said)
            last = on_card(tag, "restore")
            assert until(lambda: "Restored" in log() and not window.busy)
        expect("restoring a card with a real token asks first", len(said) == asked + 1 and "real token" in said[-1] and busy[-1] and restoring.call_count == 2, last)
        expect("and then both cards are as before", "Cards out: 0" in on_card(chip, "restore") and [t.contents(each) for each in (chip, tag)] == before)
        chips[:] = [chip]
        window.on_card(window.restore, uid=bytes(7), confirmed=True)
        expect("a yes for one card doesn't count for another", until(lambda: not window.busy and "another card" in log()))
        window.reader = mock.Mock(side_effect=t.SmartcardException("gone"))
        window.buttons["look"].invoke()
        expect("a lost card is reported, and the buttons work again", until(lambda: not window.busy and "CONNECTION LOST" in log()) and len(usable()) == 7)

        window.busy = True
        window.quit_app()
        window.busy = False
        expect("the window can't be closed while a card is being written", "Wait until the card" in said[-1] and window.winfo_exists())
        other = x.JoinRequest(bytes.fromhex(window.game.state["teams"]["2"]["leaders"][0]["invite"]), blue.phone.public)
        reply = mock.Mock(request=other, problem=None)
        expect("the log doesn't say that a refused phone joined", "could NOT join" in window.describe(window.game, reply))

        old, earlier = window.path.read_text(), window.game
        with mock.patch.object(rules.os, "replace", side_effect=OSError("full")):
            try:
                window.new_game(2, 5, 30, 0, "")
                failed = False
            except OSError:
                failed = True
        earlier.close(1)
        expect("if a new game fails, the old one goes on", failed and window.game is earlier and window.path.read_text() != old)
        for each in home.glob("game-until-*.json"):
            each.unlink()

        # A message is being saved at the moment of the new game. It goes first, and the new game stays.
        saves, go = threading.Event(), threading.Event()
        fsync = os.fsync

        def slow(handle):
            if threading.current_thread() is saving and not saves.is_set():
                saves.set()
                go.wait(5)
            fsync(handle)
        saving = threading.Thread(target=lambda: earlier.replace_leader(1, clock[0]))
        with mock.patch.object(rules.os, "fsync", slow):
            saving.start()
            saves.wait(5)
            threading.Timer(.5, go.set).start()
            window.new_game(2, 5, 30, 0, "")
            saving.join()
        old = json.dumps(earlier.state)
        late = 0
        try:
            earlier.replace_leader(2, clock[0])
        except OSError:
            late = 1
        expect("a message that is being saved doesn't bring the old game back", late and json.loads(window.path.read_text()) == window.game.state
               and len(window.game.state["teams"]) == 2 and rules.GameMaster(window.path).state == window.game.state)
        kept = list(home.glob("game-until-*.json"))
        expect("a new game keeps the old one in a file aside", len(kept) == 1 and kept[0].read_text() == old and row(1)[1] == "not joined"
               and window.game.state["start"] == clock[0] + 300 and window.game.state["card_master_key"] == window.stock.key.hex())

        window.buttons["new"].invoke()
        window.fields["teams"].delete(0, "end")
        window.fields["teams"].insert(0, "3")
        expect("a new game asks the kind of every team that takes part", [str(each["state"]) for each in window.kinds] == ["readonly"] * 3 + ["disabled"] * 4
               and {each.get() for each in window.kinds} == {"leader decides"})
        window.teams.set(" 2 ")
        expect("the number of teams is read like the game does", [str(each["state"]) for each in window.kinds[:3]] == ["readonly"] * 2 + ["disabled"])
        window.teams.set("3")
        window.kinds[0].set("hunted")
        window.kinds[1].set("hunters")
        window.kinds[4].set("hunted")  # takes no part
        window.start_button.invoke()
        expect("D4: the Game Master's choice is in the window and in the codes", [row(team)[2] for team in (1, 2, 3)] == ["hunted", "hunters", "unknown"]
               and [c.read_code(shown(team), clock[0]).team_kind for team in (1, 2, 3)] == [x.HUNTED, x.HUNTERS, 0])
        with window.game.store.change() as state:
            state["teams"]["3"].update(kind=x.HUNTED, set=x.HUNTED)
            state["teams"]["3"]["leaders"][-1]["phone"] = "00"
        window.refresh()
        expect("it shows that a leader hasn't confirmed the choice", row(3)[1:3] == ["leader 1", "hunted (not confirmed)"])
        agrees, changes = Chief(folder), Chief(folder)
        expect("a leader who agrees is not reported", agrees.join(air, shown(1), True, now=clock[0])[0] and until(lambda: row(1)[1:3] == ["leader 1", "hunted"])
               and until(lambda: "Red says: we are hunted.\n" in log()) and "CHANGED" not in log())
        expect("D4: a leader who changes it is, in the log and the table", changes.join(air, shown(2), True, now=clock[0])[0]
               and until(lambda: row(2)[2] == "hunted (you: hunters)")
               and "Blue says: we are hunted. CHANGED BY THE LEADER: you chose hunters." in log())
        window.quit_app()
        del closed


def main(jdk, parts):
    with tempfile.TemporaryDirectory() as folder:
        (Path(folder) / "classes").mkdir()
        h.app = h.App(jdk, f"{folder}/classes")
        tests = {"connection": test_connection, "visits": test_visits, **{f"packets-{size}": lambda folder, size=size: test_visits(folder, (size,), False) for size in (23, 185, 517)},
                 "helper": test_helper, "window": test_window}
        for part in parts or tests:
            tests[part](folder)
        h.app.process.stdin.close()
        h.app.process.wait()
    print(f"ALL PASSED ({t.t.passed})")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2:])
