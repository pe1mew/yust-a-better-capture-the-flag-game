#!/usr/bin/env python3
"""Tests who may hand in what, counting, and replacing a leader in the next version. No reader, card or phone; takes a few seconds.

Everything goes the whole way: codes are scanned as text, and messages are encrypted, cut in parts and answered.
"""
import dataclasses
import functools
import json
import os
import random
import sys
import tempfile
import threading
from pathlib import Path
from unittest import mock

HERE = Path(__file__).resolve().parent
sys.path[:0] = [str(HERE.parent), str(HERE)]

import codes as c  # noqa: E402  (first: it makes the demo's modules findable)
import exchange as x  # noqa: E402
import rules  # noqa: E402
from cryptography.hazmat.primitives.asymmetric import ec  # noqa: E402

from ntag424 import _cmac  # noqa: E402

NOW, START, END = 1798372800, 1798376400, 1798383600
UID = bytes.fromhex("04112233445566")
passed = 0


def expect(label, ok, detail=""):
    global passed
    print(f"{'PASS' if ok else 'FAIL'}: {label}" + (f"  [{detail}]" if detail else ""))
    if not ok:
        sys.exit(1)
    passed += 1


def not_allowed(action, *args):
    try:
        action(*args)
    except rules.RuleError:
        return True
    return False


class Phone:
    """Someone's phone: its key, and what it scanned."""

    def __init__(self):
        self.key = ec.generate_private_key(ec.SECP256R1())
        self.public = x.public_bytes(self.key)
        self.code = None
        self.sequence = 0

    def scan(self, code, now=NOW):
        self.code = c.read_code(c.code_text(code), now)
        return self

    def next(self):
        self.sequence += 1
        return self.sequence

    def send(self, receiver, content, key=None, now=NOW):
        """(plain answer or None, reason of the refusal or None, reply)"""
        sent = x.Outgoing(key or x.public_bytes(receiver.message_key()), self.key, content.to_bytes())
        joiner = x.Joiner()
        message = [joiner.add(part) for part in x.parts(sent.message)][-1]
        reply = receiver.receive(message, now)
        try:
            answer = [joiner.add(part) for part in reply.parts][-1]
            return sent.open_answer(answer), None, reply
        except x.MessageError as exc:
            return None, exc.reason, reply

    def hand_in(self, receiver, *tokens, more=False, entry=None):
        """Statuses, or the reason of a refusal as a text."""
        request = x.HandIn(more, self.next(), entry or self.code.entry, self.public, tokens)
        plain, reason, _ = self.send(receiver, request, self.code.hand_in_key)
        return f"refused {reason}" if plain is None else x.read_results(plain, x.HAND_IN, tokens)


class Game:
    """A game in a folder of its own, with functions for what people do."""

    def __init__(self, folder, teams=4, **options):
        self.folder = Path(tempfile.mkdtemp(dir=folder))
        self.master = rules.GameMaster.create(self.folder / "master.json", tuple(range(1, teams + 1)), START, END,
                                               **{"card_master_key": os.urandom(16), **options})

    def join(self, team, phone=None, now=NOW):
        """Returns the leader and the phone."""
        phone = (phone or Phone()).scan(self.master.leader_code(team, now), now)
        plain, _, _ = phone.send(self.master, x.JoinRequest(phone.code.invite, phone.public), phone.code.master_key)
        joined = x.read_joined(plain)
        path = self.folder / f"leader-{team}-{joined.leader}.json"
        return rules.Leader.join(path, joined, phone.code.master_key), phone

    def token(self, team, counter, leader=0, issued=NOW):
        entry = self.master.state["teams"][str(team)]
        join_key = bytes.fromhex(entry["leaders"][leader]["join_key"]) if leader < len(entry["leaders"]) else bytes(32)
        return c.make_token(rules.load_key(entry["key"]), join_key, team, leader, counter, issued, UID)

    def leader_hands_in(self, leader, phone):
        """All statuses, or the reason of a refusal as a text."""
        statuses = []
        for request in leader.hand_in():
            plain, reason, _ = phone.send(self.master, request, leader.master_key)
            if plain is None:
                return f"refused {reason}"
            statuses += x.read_results(plain, x.LEADER_HAND_IN, request.tokens)
        return statuses

    def reload(self):
        """As after closing and opening the app: only what is saved is left."""
        self.master = rules.GameMaster(self.master.store.path)


def test_create(folder):
    create = functools.partial(rules.GameMaster.create, card_master_key=bytes(16))
    game = Game(folder, 7, limit=300, link="https://example.org/ctf")
    state = game.master.state
    expect("a new game has a key for every team, all different", len({t["key"] for t in state["teams"].values()} | {state["message_key"]}) == 8)
    expect("a file with a game is never overwritten", not_allowed(create, game.master.store.path, (1, 2), START, END)
           and rules.GameMaster(game.master.store.path).state == state)
    expect("only the owner of the computer can read the file", game.master.store.path.stat().st_mode & 0o777 == 0o600)
    new = game.folder / "other.json"
    expect("a game that isn't possible is refused", all(not_allowed(create, new, *args) for args in (
        ((1,), START, END), (tuple(range(1, 9)), START, END), ((1, 13), START, END), ((1, 2), END, START), ((1, 2), START, END, 65536),
        ((1, 2), START, END, 0, "http://example.org"), ((3, 3), START, END))) and not new.exists() and not_allowed(rules.GameMaster, new))


def test_kinds(folder):
    """D4: the Game Master can choose, and the leader can change it."""
    game = Game(folder, kinds=(x.HUNTED, x.HUNTERS, None, x.HUNTED))
    team = lambda number: game.master.state["teams"][str(number)]  # noqa: E731
    expect("D4: the Game Master's choice is in the code for the leader", [game.master.leader_code(number, NOW).team_kind for number in range(1, 5)]
           == [x.HUNTED, x.HUNTERS, 0, x.HUNTED] and [team(number)["kind"] for number in range(1, 5)] == [x.HUNTED, x.HUNTERS, None, x.HUNTED])
    result = game.master.result()
    expect("H8: and it places a team that has no tokens", ([place.team for place in result.hunted], [place.team for place in result.hunters],
                                                          result.unplaced) == ([1, 4], [2], [3]))
    _, phone = game.join(1)
    say = lambda kind: phone.send(game.master, x.TeamKind(phone.next(), 1, 0, kind))[0]  # noqa: E731
    expect("D4: a leader who agrees changes nothing", say(x.HUNTED) == x.KIND_STORED and game.master.set_kind(1) is None)
    expect("D4: a leader can change it, and the Game Master still sees what it chose", say(x.HUNTERS) == x.KIND_STORED
           and team(1)["kind"] == x.HUNTERS and game.master.set_kind(1) == x.HUNTED)
    game.reload()
    expect("also after closing the app", team(1)["kind"] == x.HUNTERS and game.master.set_kind(1) == x.HUNTED)
    game.master.replace_leader(1, NOW)
    expect("a new leader sees the last choice", game.master.leader_code(1, NOW).team_kind == x.HUNTERS)
    _, phone = game.join(3)
    phone.send(game.master, x.TeamKind(phone.next(), 3, 0, x.HUNTED))
    expect("where the Game Master chose nothing, nothing was changed", team(3)["kind"] == x.HUNTED and game.master.set_kind(3) is None)
    with game.master.store.change() as state:
        del state["teams"]["1"]["set"]
    game.reload()
    expect("a game that was made before this can go on", game.master.set_kind(1) is None and game.master.handed_in(1) is False)

    game = Game(folder, kinds=(x.HUNTED, x.HUNTED, None, None))
    leader, phone = game.join(1)
    receiver = Phone().scan(leader.player_code(c.RECEIVER, NOW))
    receiver.hand_in(game.master)
    expect("H6: if only the Game Master chose hunted, the leader must still come", not game.master.handed_in(1) and game.master.not_confirmed(1)
           and 1 in game.master.result().missing)
    phone.send(game.master, x.TeamKind(phone.next(), 1, 0, x.HUNTED))
    expect("H6: and not after its phone told the same", game.master.handed_in(1) and not game.master.not_confirmed(1))
    leader, phone = game.join(2)
    Phone().scan(leader.player_code(c.RECEIVER, NOW)).hand_in(game.master, game.token(2, 1))
    expect("H6: nor when delivered tokens came in", game.master.handed_in(2))
    with game.master.store.change() as state:
        del state["teams"]["1"]["told"], state["teams"]["1"]["set"]
    expect("H6: in a game of before this, the kind was always told", game.master.handed_in(1) and not game.master.not_confirmed(1))
    create = functools.partial(rules.GameMaster.create, game.folder / "kinds.json", (1, 2), START, END, card_master_key=bytes(16))
    expect("other kinds are refused", all(not_allowed(lambda: create(kinds=kinds)) for kinds in ((1,), (1, 2, 1), (1, 3), (0, 1))))


def test_joining(folder):
    game = Game(folder, limit=300, link="https://example.org/ctf")
    first, later = game.master.leader_code(2, NOW), game.master.leader_code(2, NOW + 30)
    expect("a refreshed code for a leader keeps its invite", first.invite == later.invite and first.made != later.made)
    expect("every team has its own invite", len({game.master.leader_code(team, NOW).invite for team in range(1, 5)}) == 4)
    phone, thief = Phone().scan(first), Phone()
    request = x.JoinRequest(first.invite, phone.public)
    plain, _, _ = phone.send(game.master, request)
    joined = x.read_joined(plain)
    expect("a leader joins and gets the keys of the team", (joined.team, joined.leader, joined.limit) == (2, 0, 300)
           and joined.file_key == game.master.token_file_key() and joined.link == "https://example.org/ctf"
           and dict(enumerate(joined.team_keys, 1)) == game.master.team_keys())
    game.reload()
    expect("the same phone may ask again, and gets the same", phone.send(game.master, request)[0] == plain)
    expect("another phone can't use the invite", thief.send(game.master, x.JoinRequest(first.invite, thief.public))[0] == x.NOT_JOINED)
    expect("an unknown invite is refused", thief.send(game.master, x.JoinRequest(bytes(16), thief.public))[0] == x.NOT_JOINED)
    expect("a request for someone else's phone key is refused",
           thief.send(game.master, x.JoinRequest(first.invite, phone.public))[1] == x.NOT_SIGNED)
    expect("a team with a leader shows no code for another", not_allowed(game.master.leader_code, 2, NOW))
    expect("a team that doesn't take part is refused", not_allowed(game.master.leader_code, 5, NOW) and not_allowed(
        game.master.replace_leader, 0, NOW))
    expect("a leader's file is never overwritten", not_allowed(lambda: [
        rules.Leader.join(game.folder / "twice.json", joined, first.master_key) for _ in range(2)]))


def test_team_kind(folder):
    game = Game(folder)
    leader, phone = game.join(1)
    say = lambda who, team, number, kind: who.send(game.master, x.TeamKind(who.next(), team, number, kind))[:2]  # noqa: E731
    kind = lambda: game.master.state["teams"]["1"]["kind"]  # noqa: E731
    expect("D4: the kind of a team is unknown at first", kind() is None)
    expect("D4: the leader tells it, and can change it", say(phone, 1, 0, x.HUNTED) == (x.KIND_STORED, None) and kind() == x.HUNTED
           and say(phone, 1, 0, x.HUNTERS) == (x.KIND_STORED, None) and kind() == x.HUNTERS)
    expect("D4: nobody else can", say(Phone(), 1, 0, x.HUNTED)[1] == x.NOT_SIGNED and say(phone, 2, 0, x.HUNTED)[1] == x.NOT_ALLOWED
           and say(phone, 1, 1, x.HUNTED)[1] == x.NOT_ALLOWED and say(phone, 9, 0, x.HUNTED)[1] == x.NOT_ALLOWED and kind() == x.HUNTERS)


def test_hunters(folder):
    game = Game(folder)
    leader, _ = game.join(1)
    other, _ = game.join(2)
    ann, bob, spy = (Phone().scan(who.player_code(c.HUNTER, NOW)) for who in (leader, leader, other))
    a, b, own = game.token(2, 1), game.token(3, 1), game.token(1, 1)
    expect("H3: a leader accepts tokens of other teams, and not of the own team", ann.hand_in(leader, a, own) == [1, 3])
    expect("H5: the same phone gets the same answer again", ann.hand_in(leader, a, own) == [1, 3])
    expect("another phone with the same token hears that it was accepted already", bob.hand_in(leader, a, b) == [2, 1])
    expect("every token is kept once", leader.score() == 2)
    forged = c.make_token(ec.generate_private_key(ec.SECP256R1()), bytes(32), 2, 0, 9, NOW, UID)
    expect("a forged or changed token is refused", bob.hand_in(leader, forged, a[:20] + b"x" + a[21:]) == [3, 3] and leader.score() == 2)
    expect("a hand-in without tokens is fine", bob.hand_in(leader) == [])

    spy.code = dataclasses.replace(spy.code, hand_in_key=ann.code.hand_in_key)  # finds the wrong leader
    receiver = Phone().scan(leader.player_code(c.RECEIVER, NOW))
    receiver.code = dataclasses.replace(receiver.code, hand_in_key=ann.code.hand_in_key)
    pass_ = ann.code.entry
    expect("H3: a leader refuses a pass of another team, of a receiver, or one that was changed", {
        spy.hand_in(leader, b), receiver.hand_in(leader, b), ann.hand_in(leader, b, entry=dataclasses.replace(pass_, made=NOW + 1)),
        ann.hand_in(leader, b, entry=dataclasses.replace(pass_, secret=bytes(16)))} == {f"refused {x.NOT_ALLOWED}"})
    stolen = x.HandIn(False, 9, pass_, ann.public, (b,))
    expect("a hand-in in the name of another phone is refused", bob.send(leader, stolen)[1] == x.NOT_SIGNED)
    expect("a leader refuses what is for the Game Master", all(ann.send(leader, request)[1] == x.NOT_UNDERSTOOD for request in (
        x.JoinRequest(bytes(16), ann.public), x.TeamKind(1, 1, 0, 1), x.LeaderHandIn(False, 1, 1, 0, (b,)))))
    expect("a message for someone else can't be read", ann.send(leader, stolen, other.master_key)[1] == x.NOT_READABLE)
    expect("G39: the leader's own tokens are added, each once", leader.add([a, game.token(4, 1), own], b"own") == [2, 1, 3]
           and leader.score() == 3)
    expect("what a leader received is still there after a restart", rules.Leader(leader.store.path).state == leader.state)


def test_counting(folder):
    game = Game(folder)
    leaders = {team: game.join(team) for team in range(1, 5)}
    receiver, second = (Phone().scan(leaders[1][0].player_code(c.RECEIVER, NOW)) for _ in range(2))
    t = [game.token(1, n) for n in range(1, 6)]
    hand_in = lambda team: game.leader_hands_in(*leaders[team])  # noqa: E731
    score = lambda: (game.master.result().delivered, game.master.result().captured)  # noqa: E731

    expect("H4: a receiver delivers tokens of the own team only", receiver.hand_in(game.master, t[0], t[1], game.token(2, 1)) == [1, 1, 3]
           and score() == (2, 0))
    expect("H5: again gives the same, and counts nothing twice", receiver.hand_in(game.master, t[0], t[1]) == [1, 1] and score() == (2, 0))
    expect("another receiver with the same token: accepted already", second.hand_in(game.master, t[0]) == [2] and score() == (2, 0))
    leaders[2][0].add([t[0], t[2]], b"hunter")
    expect("T5: captured beats delivered", hand_in(2) == [1, 1] and score() == (1, 2))
    expect("H5: the receiver still gets the same answer", receiver.hand_in(game.master, t[0]) == [1] and score() == (1, 2))
    expect("T5: delivered doesn't beat captured, also when repeated", [receiver.hand_in(game.master, t[2]) for _ in range(2)] == [[2], [2]]
           and score() == (1, 2))
    leaders[3][0].add([t[0], t[3]], b"hunter")
    expect("T5: if two teams captured the same token, the first one counts", hand_in(3) == [2, 1] and hand_in(2) == [1, 1]
           and [(p.team, p.tokens) for p in game.master.result().hunters] == [(2, 2), (3, 1)])
    before = json.dumps(game.master.state["tokens"])
    game.reload()
    expect("the count is still there after a restart", json.dumps(game.master.state["tokens"]) == before and score() == (1, 3))
    expect("the same token twice in one message counts once", receiver.hand_in(game.master, t[4], t[4]) == [1, 1] and score() == (2, 3))

    hunter = Phone().scan(leaders[2][0].player_code(c.HUNTER, NOW))
    hunter.code = dataclasses.replace(hunter.code, hand_in_key=receiver.code.hand_in_key)
    expect("H4: a hunter can't hand in to the Game Master", hunter.hand_in(game.master, game.token(1, 8)) == "refused 3")
    changed = dataclasses.replace(receiver.code.entry, team=2)
    unknown = dataclasses.replace(receiver.code.entry, leader=1)
    expect("H4: a changed pass is refused", {receiver.hand_in(game.master, entry=entry) for entry in (
        changed, unknown, dataclasses.replace(changed, team=9), dataclasses.replace(changed, team=0))} == {"refused 3"})
    own = x.LeaderHandIn(False, 50, 2, 0, (game.token(2, 1),))
    plain, _, reply = leaders[2][1].send(game.master, own)
    expect("H4: a leader can't hand in tokens of the own team", x.read_results(plain, x.LEADER_HAND_IN, own.tokens) == [3]
           and reply.statuses == (3,))
    theft = x.LeaderHandIn(False, 51, 2, 0, (game.token(1, 9),))
    expect("H4: only the leader can hand in for a team, and only in the own name", leaders[3][1].send(game.master, theft)[1] == x.NOT_SIGNED
           and leaders[2][1].send(game.master, dataclasses.replace(theft, team=3))[1] == x.NOT_SIGNED
           and leaders[2][1].send(game.master, dataclasses.replace(theft, team=0))[1] == x.NOT_ALLOWED)
    stolen = x.HandIn(False, 60, receiver.code.entry, receiver.public, (t[3],))
    expect("a hand-in in the name of another receiver is refused",
           second.send(game.master, stolen, receiver.code.hand_in_key)[1] == x.NOT_SIGNED)
    expect("nothing of that was counted", score() == (2, 3))
    expect("T11: a token of a leader number that was never given out is refused",
           receiver.hand_in(game.master, game.token(1, 1, leader=1), game.token(1, 1, leader=200)) == [3, 3])

    fresh = Game(folder)
    fresh.join(1)
    leader, phone = fresh.join(2)
    leader.add([fresh.token(3, 1)], b"hunter")
    expect("T11: a token of a team whose leader never joined is refused", fresh.leader_hands_in(leader, phone) == [3])


def test_limit(folder):
    game = Game(folder, limit=5)
    leader, _ = game.join(1)
    other, phone = game.join(2)
    receiver = Phone().scan(leader.player_code(c.RECEIVER, NOW))
    expect("T12: a delivered token with a number above the limit is refused",
           receiver.hand_in(game.master, game.token(1, 5), game.token(1, 6), game.token(1, c.MAX_COUNTER)) == [1, 3, 3])
    other.add([game.token(1, 4), game.token(1, 6)], b"hunter")
    expect("T12: a leader refuses it too", other.score() == 1 and other.add([game.token(1, 6)], b"hunter") == [3])
    sent = x.LeaderHandIn(False, 40, 2, 0, (game.token(1, 4), game.token(1, 6)))  # by a modified app
    plain, _, _ = phone.send(game.master, sent)
    expect("T12: the same for a captured one", x.read_results(plain, x.LEADER_HAND_IN, sent.tokens) == [1, 3])
    game.master.replace_leader(1, NOW)
    game.join(1)
    expect("D3: a new leader has the full limit again", receiver.hand_in(
        game.master, game.token(1, 5, leader=1), game.token(1, 6, leader=1)) == [1, 3] and game.master.result().delivered == 2)
    free = Game(folder)
    leader, _ = free.join(1)
    expect("T12: without a limit, every number is fine", Phone().scan(leader.player_code(c.RECEIVER, NOW)).hand_in(
        free.master, free.token(1, c.MAX_COUNTER)) == [1])


def test_order(folder):
    """The result must not depend on who hands in first, except which of two capturing teams gets a token."""
    outcomes = set()
    for seed in range(12):
        game = Game(folder, 3)
        (one, _), (two, phone), _ = (game.join(team) for team in (1, 2, 3))
        tokens = [game.token(1, n) for n in range(1, 7)]
        receivers = [Phone().scan(one.player_code(c.RECEIVER, NOW)) for _ in range(2)]
        two.add(tokens[3:], b"hunter")
        steps = [lambda: receivers[0].hand_in(game.master, *tokens[:4]), lambda: receivers[1].hand_in(game.master, *tokens[2:5]),
                 lambda: game.leader_hands_in(two, phone)] * 2
        random.Random(seed).shuffle(steps)
        for step in steps:
            step()
        result = game.master.result()
        outcomes.add((result.delivered, result.captured))
    expect("T5: the result is the same in every order, with everything sent twice", outcomes == {(3, 3)})


def test_replacing(folder):
    game = Game(folder)
    old, old_phone = game.join(1)
    other, _ = game.join(2)
    hunter, late = Phone().scan(old.player_code(c.HUNTER, NOW)), Phone()
    receiver = Phone().scan(old.player_code(c.RECEIVER, NOW))
    captured = game.token(2, 1)
    hunter.hand_in(old, captured)
    game.leader_hands_in(old, old_phone)
    expect("H6: the team has handed in", game.master.handed_in(1))
    old_invite = old_phone.code.invite
    at = NOW + 1000
    game.master.replace_leader(1, at)
    game.reload()
    expect("N1: the old leader is refused at once", game.leader_hands_in(old, old_phone) == "refused 3"
           and old_phone.send(game.master, x.TeamKind(90, 1, 0, x.HUNTED))[1] == x.NOT_ALLOWED
           and old_phone.send(game.master, x.TeamKind(91, 1, 1, x.HUNTED))[1] == x.NOT_ALLOWED)
    expect("N1: the old leader can't join again with the old invite",
           old_phone.send(game.master, x.JoinRequest(old_invite, old_phone.public))[0] == x.NOT_JOINED)
    new, new_phone = game.join(1, now=at)
    expect("N2: the new leader has the same team keys, the next number and a new join key", new.joined.leader == 1
           and new.joined.team_key == old.joined.team_key and new.joined.join_key != old.joined.join_key
           and new.joined.limit == old.joined.limit)
    expect("H6: the team has to hand in again", not game.master.handed_in(1))
    expect("the old phone still can't act for the new leader", old_phone.send(game.master, x.TeamKind(92, 1, 1, 1))[1] == x.NOT_SIGNED)

    wrong = Phone().scan(old.player_code(c.HUNTER, NOW))
    wrong.code = dataclasses.replace(wrong.code, hand_in_key=x.public_bytes(new.message_key()))
    expect("N3: a pass of the old leader doesn't work with the new one", wrong.hand_in(new, captured) == "refused 3")
    before = hunter.code
    hunter.scan(new.player_code(c.HUNTER, at), at)
    old_again = c.read_code(c.code_text(old.player_code(c.HUNTER, at)), at)
    expect("J8: the new code means a new leader, and the old leader's code gives a warning",
           c.compare(before, hunter.code) == c.NEW_LEADER and c.compare(hunter.code, old_again) == c.OLD_LEADER)
    expect("H5: the hunter hands in the same tokens to the new leader", hunter.hand_in(new, captured) == [1])
    expect("H5: what the old leader handed in is not counted twice", game.leader_hands_in(new, new_phone) == [2]
           and game.master.result().captured == 1 and game.master.handed_in(1))

    delivered = game.token(1, 1)
    expect("N4: a receiver of the old leader doesn't have to scan again", receiver.hand_in(game.master, delivered) == [1])
    code = lambda made: late.scan(old.player_code(c.RECEIVER, made), made).hand_in(game.master, game.token(1, 2))  # noqa: E731
    expect("N4: up to 2 minutes later for a difference in clocks, and not after that", code(at + 120) == [1] and code(at + 121) == "refused 3")
    expect("T11: a token that the old leader made later is refused, with the same 2 minutes", receiver.hand_in(
        game.master, game.token(1, 3, issued=at + 120), game.token(1, 4, issued=at + 121), game.token(1, 1, leader=1, issued=at + 121))
        == [1, 3, 1])

    fresh = Game(folder)
    first = fresh.master.leader_code(1, NOW)
    fresh.master.replace_leader(1, NOW)
    second = fresh.master.leader_code(1, NOW)
    phone = Phone()
    expect("replacing a leader who never joined only makes a new invite", first.invite != second.invite
           and phone.send(fresh.master, x.JoinRequest(first.invite, phone.public))[0] == x.NOT_JOINED and fresh.join(1)[0].joined.leader == 0)
    with fresh.master.store.change() as state:
        joined = {**state["teams"]["1"]["leaders"][0], "replaced": NOW}
        state["teams"]["1"]["leaders"] = [joined] * 255 + [{**joined, "replaced": None}]
    expect("a team has at most 256 leaders", not_allowed(fresh.master.replace_leader, 1, NOW))


def test_fake_leader(folder):
    """A replaced leader with a modified app: still has the team key, the old join key, and any clock and phone key that it wants."""
    game = Game(folder)
    old, _ = game.join(1)
    other, other_phone = game.join(2)
    game.master.replace_leader(1, NOW + 1000)
    new, _ = game.join(1, now=NOW + 1000)
    team_key = rules.load_key(old.joined.team_key.hex())
    fakes = [c.make_token(team_key, old.joined.join_key, 1, 1, n, NOW + 1100, UID) for n in (1, 2)]
    real = [game.token(1, n, leader=1, issued=NOW + 1100) for n in (1, 2)]
    fake_receiver = Phone().scan(old.player_code(c.RECEIVER, NOW))
    expect("T11: it can't make tokens with the numbers of the new leader", fake_receiver.hand_in(game.master, *fakes) == [3, 3])
    hunters = [Phone().scan(other.player_code(c.HUNTER, NOW)) for _ in range(2)]
    expect("T13: at a leader, a fake doesn't take the place of the real token", hunters[0].hand_in(other, *fakes) == [1, 1]
           and hunters[1].hand_in(other, *real) == [1, 1] and other.score() == 2)
    expect("T11: the Game Master counts the real ones and refuses the fakes", game.leader_hands_in(other, other_phone) == [3, 3, 1, 1]
           and game.master.result().captured == 2)
    third, third_phone = game.join(3)
    third.add(fakes, b"hunter")
    expect("T11: a fake is also refused when the real one was accepted before", game.leader_hands_in(third, third_phone) == [3, 3]
           and fake_receiver.hand_in(game.master, *fakes) == [3, 3])
    receiver = Phone().scan(new.player_code(c.RECEIVER, NOW + 1100), NOW + 1100)
    expect("the new leader's receiver isn't blocked either", receiver.hand_in(
        game.master, game.token(1, 3, leader=1, issued=NOW + 1100)) == [1])


def test_repeated_token(folder):
    game = Game(folder)
    leader, _ = game.join(1)
    receiver = Phone().scan(leader.player_code(c.RECEIVER, NOW))
    fast, unseen = (game.token(1, n, issued=NOW + 600) for n in (1, 2))  # a clock that is 10 minutes fast
    first = receiver.hand_in(game.master, fast)
    game.master.replace_leader(1, NOW + 60)
    expect("H5: a token that was accepted stays accepted after the leader is replaced", first == [1]
           and receiver.hand_in(game.master, fast, unseen) == [1, 3])


def test_complete(folder):
    """H6 and H9: when a team has handed in."""
    def team(kind=None, count=0):
        game = Game(folder)
        game.join(1)
        leader, phone = game.join(2)
        if kind:
            phone.send(game.master, leader.team_kind(kind))
        leader.add([game.token(1, n) for n in range(1, count + 1)], b"hunter")
        return game, leader, phone, Phone().scan(leader.player_code(c.RECEIVER, NOW)), lambda: game.master.handed_in(2)

    for kind in (x.HUNTERS, None):
        game, leader, phone, stray, done = team(kind, 501)
        stray.hand_in(game.master)
        before = done()
        first, last = leader.hand_in()
        phone.send(game.master, first)
        halfway = done(), game.master.unfinished(2)
        phone.send(game.master, last)
        expect(f"a stray receiver doesn't hide that the hunters' leader must still come (told: {kind})", (before, halfway, done())
               == (False, (False, 1), True))
    game, leader, phone, receiver, done = team(x.HUNTED)
    expect("nobody came yet", not done() and game.master.unfinished(2) == 0)
    receiver.hand_in(game.master)
    expect("a hunted team is done with its receiver, also without tokens", done())
    game, leader, phone, receiver, done = team()
    receiver.hand_in(game.master)
    empty = done()
    receiver.hand_in(game.master, game.token(2, 1))
    expect("without a told kind, delivered tokens show that the team was hunted", (empty, done()) == (False, True))
    game, leader, phone, receiver, done = team()
    phone.send(game.master, next(leader.hand_in()))
    alone = done()
    receiver.hand_in(game.master, more=True)
    expect("a leader who is done doesn't hide a receiver who is halfway", (alone, done()) == (True, False))
    game, leader, phone, receiver, done = team(x.HUNTED)
    phone.send(game.master, next(leader.hand_in()))
    expect("a leader's empty hand-in doesn't complete a hunted team", not done())
    receiver.hand_in(game.master)
    both = done()
    phone.send(game.master, x.LeaderHandIn(True, 70, 2, 0, ()))
    expect("a leader who is halfway counts for a hunted team too", (both, done()) == (True, False))
    game, leader, phone, receiver, done = team(x.HUNTERS)
    receiver.hand_in(game.master, game.token(2, 1))
    expect("a delivered token doesn't hide that the hunters' leader must still come", not done())
    game, leader, phone, receiver, done = team(None, 1)
    phone.send(game.master, next(leader.hand_in()))
    game.master.replace_leader(2, NOW)
    receiver.hand_in(game.master, game.token(2, 1))
    expect("after captured tokens, a new leader must come too", not done())
    game, leader, phone, receiver, done = team(None, 1)
    phone.send(game.master, next(leader.hand_in()))
    game.master.replace_leader(2, NOW)
    new, new_phone = game.join(2)
    new_phone.send(game.master, new.team_kind(x.HUNTED))
    new_phone.send(game.master, next(new.hand_in()))
    before = done()
    receiver.hand_in(game.master)
    expect("a team that is told to be hunted after its captured tokens must send a receiver too", (before, done()) == (False, True))
    game, leader, phone, receiver, done = team(x.HUNTERS, 501)
    messages = leader.hand_in()
    phone.send(game.master, next(messages))
    phone.send(game.master, leader.team_kind(x.HUNTERS))
    phone.send(game.master, next(messages))
    expect("telling the kind between two messages of a hand-in doesn't get in the way", done())

    game, leader, phone, broken, done = team(x.HUNTED)
    second = Phone().scan(leader.player_code(c.RECEIVER, NOW))
    broken.hand_in(game.master, game.token(2, 1), more=True)
    second.hand_in(game.master, game.token(2, 2))
    stuck = done(), game.master.unfinished(2)
    game.master.close(2)
    game.reload()
    expect("H9: the Game Master can close a team when a phone broke", stuck == (False, 1) and done() and game.master.unfinished(2) == 0
           and game.master.result().delivered == 2)
    second.hand_in(game.master, more=True)
    reopened = not done()
    second.hand_in(game.master)
    expect("H9: a phone that starts again opens it, and here finishing is enough, because a receiver had come", reopened and done())
    game, leader, phone, stray, done = team(x.HUNTERS)
    game.master.close(2)
    stray.hand_in(game.master, more=True)
    stray.hand_in(game.master)
    expect("H9: closing doesn't pretend that a phone came: once open again, the hunters' leader must still come", not done())
    game.master.close(1)
    closed = game.master.handed_in(1)
    game.master.replace_leader(1, NOW)
    expect("H9: a team that never came can be closed; a new leader opens it", closed and not game.master.handed_in(1))


def test_replay(folder):
    """Someone nearby records encrypted messages and sends them again."""
    game = Game(folder)
    leader, phone = game.join(2)
    game.join(1)
    leader.add([game.token(1, n) for n in range(1, 502)], b"hunter")
    record = lambda content: x.Outgoing(leader.master_key, phone.key, content.to_bytes()).message  # noqa: E731
    messages = [record(content) for content in (leader.team_kind(x.HUNTED), leader.team_kind(x.HUNTERS), *leader.hand_in())]
    for message in messages:
        game.master.receive(message, NOW)
    state = json.dumps(game.master.state)
    replies = [(game.master.receive(message, NOW + 500), json.dumps(game.master.state)) for message in messages]
    expect("old messages change nothing, and still get an answer", game.master.handed_in(2)
           and all(after == state and not reply.problem for reply, after in replies))
    phone.send(game.master, next(leader.hand_in()))
    game.master.receive(messages[-1], NOW + 600)
    expect("an old last message doesn't complete a new hand-in", not game.master.handed_in(2))
    halfway = record(next(leader.hand_in()))
    game.master.receive(halfway, NOW)
    game.master.close(2)
    game.master.receive(halfway, NOW)
    expect("H9: the latest message, sent again, doesn't open a closed team", game.master.handed_in(2))
    receiver = Phone().scan(leader.player_code(c.RECEIVER, NOW))
    old = x.Outgoing(leader.master_key, receiver.key, x.HandIn(False, receiver.next(), receiver.code.entry, receiver.public, ()).to_bytes())
    game.master.receive(old.message, NOW)
    receiver.hand_in(game.master, more=True)
    game.master.receive(old.message, NOW)
    expect("the same for a receiver", game.master.state["teams"]["2"]["receivers"][receiver.public.hex()]["done"] is False)
    last = leader.state["sequence"]
    again = rules.Leader(leader.store.path)
    expect("a leader never uses a sequence number twice, also after a restart", again.team_kind(1).sequence == last + 1)
    joined = rules.Leader.join(game.folder / "again.json", leader.joined, leader.master_key, again.state["sequence"])
    expect("also not after joining the same game again", joined.team_kind(1).sequence == again.state["sequence"] + 1)


def test_real_codes(folder):
    """The codes that a leader's phone shows, against the game itself."""
    game = Game(folder, 4, link="https://example.org/ctf")
    state = game.master.state
    leader, _ = game.join(2)
    file_key = _cmac(bytes.fromhex(state["card_master_key"]), b"ctfdemo-token-file")
    keys = {int(team): x.public_bytes(rules.load_key(entry["key"])) for team, entry in state["teams"].items()}
    hunter, receiver = (Phone().scan(leader.player_code(role, NOW)).code for role in (c.HUNTER, c.RECEIVER))
    expect("the players' codes hold the period, animals and address of the game", all(
        (code.start, code.end, code.animals, code.link, code.team) == (START, END, (1, 2, 3, 4), "https://example.org/ctf", 2)
        for code in (hunter, receiver)))
    expect("J2: they hold the token file key, and nothing of the card master key", hunter.file_key == receiver.file_key == file_key
           and not any(bytes.fromhex(state["card_master_key"]) in code.to_bytes() for code in (hunter, receiver)))
    secrets = [state["message_key"], leader.state["message_key"], state["teams"]["2"]["key"], leader.joined.join_key.hex()]
    expect("J2: they hold no other secret", not any(
        bytes.fromhex(secret) in code.to_bytes() for secret in secrets for code in (hunter, receiver)))
    expect("hunters get the keys of the other teams, receivers of the own team", hunter.team_keys == {1: keys[1], 3: keys[3], 4: keys[4]}
           and receiver.team_keys == {2: keys[2]})
    master = x.public_bytes(rules.load_key(state["message_key"]))
    expect("hunters hand in to the leader, receivers to the Game Master", receiver.hand_in_key == master
           and hunter.hand_in_key == x.public_bytes(rules.load_key(leader.state["message_key"])))


def test_times(folder):
    game = Game(folder)
    leader, phone = game.join(2)
    game.join(1)
    late = [game.token(1, 1, issued=END + 9999), game.token(1, 2, issued=1)]
    expect("Z3: the time in a token is no reason to refuse it", leader.add(late, b"hunter") == [1, 1]
           and game.leader_hands_in(leader, phone) == [1, 1])


def test_result(folder):
    game = Game(folder, 7)
    leaders = {team: game.join(team) for team in range(1, 7)}  # nobody leads team 7
    for team, kind in ((1, x.HUNTED), (2, x.HUNTED), (3, x.HUNTED), (4, x.HUNTERS), (5, x.HUNTED)):  # 5 changed later, 6 never told
        leaders[team][1].send(game.master, leaders[team][0].team_kind(kind))
    for team, count in ((1, 2), (2, 2), (3, 1)):
        Phone().scan(leaders[team][0].player_code(c.RECEIVER, NOW)).hand_in(game.master, *(game.token(team, n) for n in range(1, count + 1)))
    for team, numbers in ((5, (11, 12, 13)), (6, (21,))):
        leaders[team][0].add([game.token(1, n) for n in numbers], b"hunter")
        game.leader_hands_in(*leaders[team])
    result = game.master.result()
    places = lambda ranking: [(p.place, p.team, p.tokens) for p in ranking]  # noqa: E731
    expect("G48: totals and two rankings, with shared places", (result.delivered, result.captured) == (5, 4)
           and places(result.hunted) == [(1, 1, 2), (1, 2, 2), (3, 3, 1)])
    expect("G48: a team is ranked by what it handed in, also if its kind is unknown or old",
           places(result.hunters) == [(1, 5, 3), (2, 6, 1), (3, 4, 0)])
    expect("H6: teams that have not handed in are named", result.missing == [4, 7])
    expect("H8: a team without tokens and without a told kind is named", result.unplaced == [7])
    expect("H6: a team without tokens can hand in too", game.leader_hands_in(*leaders[4]) == [] and game.master.result().missing == [7])

    game = Game(folder)
    (one, _), two, three = (game.join(team) for team in (1, 2, 3))
    tokens = [game.token(1, 1), game.token(1, 2)]
    Phone().scan(one.player_code(c.RECEIVER, NOW)).hand_in(game.master, *tokens)
    for leader, phone in (two, three):
        leader.add(tokens, b"hunter")
        game.leader_hands_in(leader, phone)
    result = game.master.result()
    expect("H8: a team whose tokens all count for another team stays in its ranking, with 0", places(result.hunted) == [(1, 1, 0)]
           and places(result.hunters) == [(1, 2, 2), (2, 3, 0)] and result.unplaced == [4])


def test_large(folder):
    game = Game(folder)
    hunted, hunted_phone = game.join(1)
    hunted_phone.send(game.master, hunted.team_kind(x.HUNTED))  # else a receiver without tokens doesn't show that the team is done
    leader, phone = game.join(2)
    leader.add([game.token(1, n) for n in range(1, 1002)], b"hunter")
    sizes = [(len(request.tokens), request.more) for request in leader.hand_in()]
    expect("1001 tokens go in three messages, and the last one says so", sizes == [(500, True), (500, True), (1, False)])
    plain, _, _ = phone.send(game.master, next(leader.hand_in()))
    expect("H6: after the first of them, the team has not handed in yet", plain is not None and not game.master.handed_in(2))
    expect("all of them count once", game.leader_hands_in(leader, phone) == [1] * 1001 and game.master.result().captured == 1001
           and game.master.handed_in(2))
    receiver = Phone().scan(rules.Leader(game.folder / "leader-1-0.json").player_code(c.RECEIVER, NOW))
    receiver.hand_in(game.master, more=True)
    expect("H6: the same for a receiver", not game.master.handed_in(1) and receiver.hand_in(game.master) == [] and game.master.handed_in(1))
    second = Phone().scan(rules.Leader(game.folder / "leader-1-0.json").player_code(c.RECEIVER, NOW))
    second.hand_in(game.master, more=True)
    expect("H6: with two receivers, both must have sent everything", not game.master.handed_in(1)
           and second.hand_in(game.master) == [] and game.master.handed_in(1))


def test_storage(folder):
    game = Game(folder)
    leader, _ = game.join(1)
    game.join(2)
    hunter, token = Phone().scan(leader.player_code(c.HUNTER, NOW)), game.token(2, 1)
    receiver = Phone().scan(leader.player_code(c.RECEIVER, NOW))
    for label, who, phone, thing in (("leader", leader, hunter, token), ("Game Master", game.master, receiver, game.token(1, 1))):
        for step in ("fsync", "replace"):
            before, saved = who.state, who.store.path.read_text()
            target = (rules.os, "fsync") if step == "fsync" else (rules.Path, "replace")
            with mock.patch.object(*target, side_effect=OSError("disk full")):
                answer = phone.hand_in(who, thing)
            expect(f"disk full at the {label} ({step}): refused with the reason, and nothing has changed", answer == "refused 5"
                   and who.state == before and who.store.path.read_text() == saved)
        expect(f"after that, the {label} accepts the token as new", phone.hand_in(who, thing) == [1])
    with mock.patch.object(rules.Path, "read_text", lambda self, real=rules.Path.read_text: real(self)
                           if self.suffix != ".tmp" else "{}"):
        answer = receiver.hand_in(game.master, game.token(1, 3))
    expect("a file that can't be read back is refused", answer == "refused 5" and "1-0-3" not in game.master.state["tokens"])
    twice = rules.GameMaster(game.master.store.path)
    answers = receiver.hand_in(twice, game.token(1, 4)), receiver.hand_in(game.master, game.token(1, 5))
    game.reload()
    expect("a game that is open twice loses nothing that was accepted",
           answers == ([1], "refused 5") and "1-0-4" in game.master.state["tokens"])
    other, waited, real_replace = rules.GameMaster(game.master.store.path), [], rules.Path.replace
    late = Phone().scan(leader.player_code(c.RECEIVER, NOW))
    thread = threading.Thread(target=lambda: waited.append(late.hand_in(other, game.token(1, 6))))

    def replace(path, target):  # just before the file is replaced, the other one starts saving too
        if not thread.ident:
            thread.start()
            thread.join(0.3)
            waited.append(thread.is_alive())
        return real_replace(path, target)

    with mock.patch.object(rules.Path, "replace", replace):
        answer = receiver.hand_in(game.master, game.token(1, 7))
        thread.join(10)
    expect("the other one waits while a file is being replaced, and is then refused", waited == [True, "refused 5"] and answer == [1]
           and "1-0-7" in json.loads(game.master.store.path.read_text())["tokens"])

    with mock.patch.object(rules.os, "fsync", side_effect=[None, OSError("folder")]):
        answer = receiver.hand_in(game.master, game.token(1, 8))
    expect("an error at the very last step: repeating is safe and counts once", answer == "refused 5"
           and receiver.hand_in(game.master, game.token(1, 8)) == [1] and list(game.master.state["tokens"]).count("1-0-8") == 1)
    with mock.patch.object(rules.os, "fsync", side_effect=[None, OSError("folder")]):
        try:
            rules.Leader.join(game.folder / "last-step.json", leader.joined, leader.master_key)
            failed = False
        except OSError:
            failed = True
    expect("the same when joining: the file can be opened", failed and rules.Leader(game.folder / "last-step.json").joined == leader.joined)
    path = game.master.store.path
    seen = []
    real = x.Incoming.seal_answer
    with mock.patch.object(x.Incoming, "seal_answer", lambda self, *a: seen.append("1-0-2" in path.read_text()) or real(self, *a)):
        receiver.hand_in(game.master, game.token(1, 2))
    expect("H2: a token is on the disk before the answer is made", seen == [True])


def test_at_once(folder):
    game = Game(folder)
    leader, _ = game.join(1)
    tokens = [game.token(2, n) for n in range(1, 41)]
    hunters = [Phone().scan(leader.player_code(c.HUNTER, NOW)) for _ in range(8)]
    answers = {}

    def run(n):
        answers[n] = [hunters[n].hand_in(leader, *tokens[5 * n:5 * n + 5], tokens[0]) for _ in range(3)]
    threads = [threading.Thread(target=run, args=(n,)) for n in range(8)]
    [thread.start() for thread in threads]
    [thread.join() for thread in threads]
    first = [n for n in answers if answers[n][0][5] == 1]
    expect("8 hunters at once: every token is kept, and a shared one has one owner", leader.score() == 40 and len(first) == 1
           and len(rules.Leader(leader.store.path).state["tokens"]) == 40 and all(a[0] == a[1] == a[2] for a in answers.values()))


def test_damaged(folder):
    game = Game(folder)
    leader, phone = game.join(1)
    before, rng = json.dumps(game.master.state), random.Random(2)
    replies = [game.master.receive(rng.randbytes(rng.randrange(300)), NOW) for _ in range(300)]
    expect("300 damaged messages: all answered with 'not readable'", all(r.parts == [x.UNREADABLE] and r.problem for r in replies))

    class Raw:
        def __init__(self, data):
            self.to_bytes = lambda: data
    reasons = {phone.send(game.master, Raw(bytes([rng.randrange(9)]) + rng.randbytes(rng.randrange(200))))[1] for _ in range(300)}
    expect("300 wrong contents: all refused, without an error of our own", reasons <= {x.NOT_UNDERSTOOD, x.NOT_SIGNED, x.NOT_ALLOWED},
           str(sorted(reasons, key=str)))
    expect("nothing has changed by all that", json.dumps(game.master.state) == before)


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as temporary:
        for test in (test_create, test_kinds, test_joining, test_team_kind, test_hunters, test_counting, test_limit, test_order, test_replacing,
                     test_fake_leader, test_repeated_token, test_complete, test_replay, test_real_codes, test_times, test_result,
                     test_large, test_storage, test_at_once, test_damaged):
            test(temporary)
    print(f"ALL PASSED ({passed})")
