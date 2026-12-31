#!/usr/bin/env python3
"""Tests preparing cards, adding them to a team, and loading and taking tokens in the next version. On simulated cards, with the
connection cut at every possible moment. No reader, card or phone.

usage: test_cards.py [NTAG424 | NTAG213 | NTAG215 | NTAG216 | blank-NTAG213 ...]   without a kind: all of them
"""
import dataclasses
import itertools
import json
import sys
import tempfile
from pathlib import Path
from random import Random
from unittest import mock

HERE = Path(__file__).resolve().parent
sys.path[:0] = [str(HERE.parent), str(HERE), str(HERE.parents[1] / "tests")]

import test_rules as t  # noqa: E402  (first: it makes the other modules findable)
from test_rules import END, NOW, START, Phone  # noqa: E402

import cards  # noqa: E402
import codes as c  # noqa: E402
import exchange as x  # noqa: E402
import found  # noqa: E402
import master_core as core  # noqa: E402
import ntag21x  # noqa: E402
import rules  # noqa: E402
from sim_card import SimCard, SimTag  # noqa: E402
from smartcard.Exceptions import SmartcardException  # noqa: E402

expect = t.expect
LINK, OTHER_LINK = "https://example.org/ctf", "https://www.example.org/other"
KINDS = {"NTAG424": SimCard, "NTAG213": lambda uid: SimTag(uid, 213), "NTAG215": lambda uid: SimTag(uid, 215),
         "NTAG216": lambda uid: SimTag(uid, 216), "blank-NTAG213": lambda uid: blank_tag(uid)}
BLANK_TEXT = bytes.fromhex("0103A00C340300FE")  # as on a new NTAG213
GAME_PAGES = set(range(4, 40))
numbers = itertools.count(1)


def blank_tag(uid):
    """A tag as it comes from the shop: page 15 has zeros, just like one that was pulled away while a leader added it."""
    tag = SimTag(uid, 213)
    tag.memory[16:160] = BLANK_TEXT.ljust(144, b"\0")
    return tag


def new_chip(kind="NTAG424"):
    return KINDS[kind](f"04{next(numbers):012x}")


def tap(chip):
    card = core.KeyCard.__new__(core.KeyCard)
    card.conn, card.uid, chip.auth = chip, chip.uid, None
    return card


def contents(chip):
    """Everything that can be on it."""
    return bytes(chip.memory) if isinstance(chip, SimTag) else (dict(chip.files), dict(chip.settings), list(chip.keys), list(chip.versions))


def status(chip):
    """(format, team, status or length), straight from the memory."""
    return tuple(chip.memory[4 * 15 + 2:4 * 16 + 1]) if isinstance(chip, SimTag) else tuple(chip.files[2][253:])


def empty_status(chip, team):
    return status(chip) == ((3, team, 0) if isinstance(chip, SimTag) else (1, team, 1))


def record(chip):
    data = chip.memory[4 * 16:4 * 40] if isinstance(chip, SimTag) else chip.file
    return bytes(data[4:4 + data[0]] if isinstance(chip, SimTag) else data[1:1 + data[0]])


def put(chip, data):
    """Someone writes this to the card, with a modified app."""
    if isinstance(chip, SimTag):
        chip.memory[4 * 16:4 * 40] = (bytes([len(data), 0, 0, 0]) + data).ljust(96, b"\0")
    else:
        chip.file = (bytes([len(data)]) + data).ljust(128, b"\0")


def link(chip):
    if isinstance(chip, SimTag):
        return ntag21x.read_link(tap(chip))
    return core.read_link(tap(chip))


def refused(action, *args, **options):
    """The reason, or "" if it was not refused."""
    try:
        action(*args, **options)
    except cards.CardRefused as exc:
        return exc.reason
    return ""


class Game(t.Game):
    """A game with its cards. Team 1 is hunted."""

    def __init__(self, folder, stock=None, **options):
        self.stock = stock or cards.CardStock.create(Path(tempfile.mkdtemp(dir=folder)) / "cards.json")
        super().__init__(folder, card_master_key=self.stock.key, **options)
        self.leader, self.phone = self.join(1)
        self.team = cards.TeamCards(self.leader)

    def prepare(self, chip, address=LINK, **options):
        return self.stock.prepare(tap(chip), address, self.master.team_keys(), **options)

    def restore(self, chip, **options):
        return self.stock.restore(tap(chip), self.master.team_keys(), **options)

    def ready(self, kind="NTAG424"):
        """A card of the team."""
        chip = new_chip(kind)
        self.prepare(chip)
        self.team.add(tap(chip), NOW)
        return chip


def take(chip, file_key):
    """What a hunter's or receiver's phone does (C7), without the storing."""
    token, card = record(chip), tap(chip)
    if isinstance(chip, SimTag):
        ntag21x._write(card, ntag21x.MARKER, bytes(4))
    else:
        cards._login(card, 3, cards.card_key(file_key, chip.uid, 3))
        card.write(3, bytes(128))
        card.write(2, b"\1", 255)
    return token


def test_preparing(folder, kind):
    game, chip = Game(folder), new_chip(kind)
    original = contents(chip)
    expect(f"{kind}: a new card is not a game card", cards.look(tap(chip)) is None
           and refused(game.team.add, tap(chip), NOW) == refused(game.team.load, tap(chip), START) == cards.NOT_GAME)
    expect(f"{kind}: there is nothing to restore on it", refused(game.restore, chip) == cards.NOT_GAME and contents(chip) == original)
    expect(f"{kind}: C13: a prepared card is empty and has no team", game.prepare(chip) is False
           and cards.look(tap(chip)) == cards.Look(0, False) and empty_status(chip, 0) and record(chip) == b"" and link(chip) == LINK)
    if kind == "NTAG424":
        expect("NTAG424: it has five keys of its own, and only key 3 comes from the key that phones have",
               chip.keys == [cards.card_key(game.master.token_file_key() if n == 3 else game.stock.key, chip.uid, n) for n in range(5)]
               and len(set(chip.keys)) == 5 and chip.versions == [0x42] * 5)
        expect("NTAG424: everyone may read the public file, and only game apps may write it", chip.settings[2] == core.GAME_SETTINGS)
    else:
        expect(f"{kind}: F6: page 15 is 43 46 03 and team 0", chip.memory[60:64] == bytes.fromhex("43460300"))
    expect(f"{kind}: a card without a team gets no token", refused(game.team.load, tap(chip), START) == cards.NO_TEAM)
    expect(f"{kind}: C14: the leader adds it", game.team.add(tap(chip), NOW) is True and game.team.count() == 1
           and cards.look(tap(chip)) == cards.Look(1, False) and empty_status(chip, 1))
    expect(f"{kind}: C14: the same card counts once", game.team.add(tap(chip), NOW) is False and game.team.count() == 1)
    game.prepare(chip, "")
    expect(f"{kind}: preparing it again removes the team, and the link if there is none now", empty_status(chip, 0) and link(chip) == "")
    game.prepare(chip, OTHER_LINK)
    expect(f"{kind}: or writes another link", link(chip) == OTHER_LINK)
    expect(f"{kind}: G45: the stock knows how many cards must be restored", game.stock.count() == 1)
    game.restore(chip)
    expect(f"{kind}: C5: restoring brings everything back", contents(chip) == original and game.stock.count() == 0)
    game.prepare(chip)
    expect(f"{kind}: a restored card can be prepared again", empty_status(chip, 0))
    if kind != "NTAG424":
        expect(f"{kind}: F4: only pages 4 to 39 were written", chip.written <= GAME_PAGES)
    else:
        expect("NTAG424: C10: no login was refused", chip.failed_logins == 0)


def test_loading(folder, kind):
    game, chip = Game(folder, limit=3), None
    chip = game.ready(kind)
    before = contents(chip)
    expect(f"{kind}: before the start only after a confirmation (G52), and never after the end (Z2)",
           refused(game.team.load, tap(chip), START - 1) == cards.NOT_STARTED and refused(game.team.load, tap(chip), END) == cards.OVER
           == refused(game.team.add, tap(chip), END) and contents(chip) == before and game.team.issued() == 0)
    token = game.team.load(tap(chip), START - 1, early=True)
    read = c.Token.read(record(chip), game.master.team_keys())
    expect(f"{kind}: the card carries the token, with everything in it", record(chip) == token and (
        read.team, read.leader, read.counter, read.issued, read.uid) == (1, 0, 1, START - 1, chip.uid)
        and read.made_with(game.leader.joined.join_key) and cards.look(tap(chip)) == cards.Look(1, True))
    before = contents(chip)
    expect(f"{kind}: C6: a full card gets no second token, and isn't added", refused(game.team.load, tap(chip), START) == cards.HAS_TOKEN
           == refused(game.team.add, tap(chip), START) and contents(chip) == before and game.team.issued() == 1)
    expect(f"{kind}: L1: preparing a card with a real token changes only the link", game.prepare(chip, OTHER_LINK) is True
           and link(chip) == OTHER_LINK and record(chip) == token and cards.look(tap(chip)) == cards.Look(1, True))

    receipt = b"\x52" + bytes(89)
    put(chip, receipt)
    second = game.team.load(tap(chip), START)
    expect(f"{kind}: R2: a receipt is kept, and the next number replaces it", receipt.hex() in game.leader.state["receipts"]
           and record(chip) == second and c.Token.read(second, game.master.team_keys()).counter == 2 and game.team.left() == 1)

    copy = game.ready(kind)
    put(copy, second)
    before = contents(copy)
    expect(f"{kind}: G60: a copied token is refused everywhere, and nothing changes", refused(game.team.load, tap(copy), START)
           == refused(game.team.add, tap(copy), START) == refused(game.prepare, copy) == cards.IS_COPY and contents(copy) == before)
    expect(f"{kind}: G60: the Game Master clears it without a question", game.restore(copy) is True and cards.look(tap(copy)) is None)
    expect(f"{kind}: G60: clearing a real token asks first", refused(game.restore, chip) == cards.REAL_TOKEN and record(chip) == second
           and game.restore(chip, confirmed=True) is False and cards.look(tap(chip)) is None)

    chip = game.ready(kind)
    false = second[:1] + second[1:-1] + bytes([second[-1] ^ 1])
    put(chip, false)
    expect(f"{kind}: a token that is not valid is refused and stays", refused(game.team.load, tap(chip), START) == cards.NOT_VALID
           and record(chip) == false)
    expect(f"{kind}: preparing the card clears it", game.prepare(chip) is False and record(chip) == b"" and empty_status(chip, 0))
    put(chip, bytes(50))
    before = contents(chip)
    expect(f"{kind}: unknown contents are left alone", {refused(game.team.add, tap(chip), NOW), refused(game.prepare, chip)}
           == {cards.UNKNOWN} and contents(chip) == before)
    game.restore(chip)
    expect(f"{kind}: restoring gets rid of them", cards.look(tap(chip)) is None)
    chip = game.ready(kind)
    game.team.load(tap(chip), START)
    chip = game.ready(kind)
    before = contents(chip)
    expect(f"{kind}: T12: the leader stops at the limit", refused(game.team.load, tap(chip), START) == cards.LIMIT
           and contents(chip) == before and game.team.left() == 0 and game.team.issued() == 3)


def test_teams(folder, kind):
    game = Game(folder)
    other = cards.TeamCards(game.join(2)[0])
    chip = game.ready(kind)
    before = contents(chip)
    expect(f"{kind}: C15: a card of another team gets no token", refused(other.load, tap(chip), START) == cards.OTHER_TEAM)
    expect(f"{kind}: C14: it moves to another team only after a question", refused(other.add, tap(chip), NOW) == cards.OTHER_TEAM
           and contents(chip) == before and other.count() == 0 and other.add(tap(chip), NOW, confirmed=True) is True
           and empty_status(chip, 2) and refused(game.team.load, tap(chip), START) == cards.OTHER_TEAM)
    game.team.add(tap(chip), NOW, confirmed=True)
    game.master.replace_leader(1, NOW)
    new = cards.TeamCards(game.join(1)[0])
    token = c.Token.read(new.load(tap(chip), START), game.master.team_keys())
    expect(f"{kind}: a new leader loads the cards of the old one, with the own numbers, and counts them", (token.leader, token.counter)
           == (1, 1) and new.count() == 1)

    later = Game(folder, game.stock)
    left_over = record(chip)
    expect(f"{kind}: in a next game with the same cards, an old token is not valid", left_over
           and refused(later.team.load, tap(chip), START) == cards.NOT_VALID)
    later.prepare(chip)
    later.team.add(tap(chip), NOW)
    later.team.load(tap(chip), START)
    expect(f"{kind}: after preparing, the card works in that game", cards.look(tap(chip)) == cards.Look(1, True))

    stranger = Game(folder)
    before = contents(chip)
    wanted = cards.OTHER_GAME if kind == "NTAG424" else cards.IS_COPY
    expect(f"{kind}: another Game Master can't prepare it", refused(stranger.prepare, chip) == wanted and contents(chip) == before)
    if kind == "NTAG424":
        logins = chip.failed_logins
        expect("NTAG424: nor restore it", refused(stranger.restore, chip) == cards.OTHER_GAME and chip.failed_logins == logins == 0)
        game.restore(chip, confirmed=True)
        game.prepare(chip)
        expect("NTAG424: a leader of another game is refused, after one login", refused(stranger.team.add, tap(chip), NOW)
               == cards.OTHER_GAME and chip.failed_logins == 1)
    else:
        expect(f"{kind}: but can clear such a tag, which has no keys", stranger.restore(chip) is True and cards.look(tap(chip)) is None
               and not any(chip.memory[4 * 15:4 * 40]) and chip.memory[16:20] == ntag21x.NO_MESSAGE)
        old = SimTag("04AA11BB22CC33", int(kind[-3:]))
        ntag21x.prepare(tap(old), 1)
        expect(f"{kind}: F6: a tag of the current contract is not a game card here, and the other way round",
               refused(game.team.add, tap(old), NOW) == cards.NOT_GAME and cards.look(tap(old)) is None
               and ntag21x.team_of(tap(game.ready(kind))) == 0)


class Taking:
    """Someone's phone that takes tokens and hands them in: a hunter, a receiver, or a leader who hunts."""

    def __init__(self, game, leader, role=None, phone=None):
        self.phone, self.leader, self.role, self.master = phone or Phone(), leader, role, game.master
        if role:
            self.phone.scan(leader.player_code(role, NOW))
            self.store = rules.Player.join(Path(tempfile.mkdtemp(dir=game.folder)) / "player.json", self.phone.code).store
        else:
            self.store = leader.store
        self.reload()

    def reload(self):
        """As after closing and opening the app."""
        if self.role:
            self.player = rules.Player(self.store.path)
            self.taker = cards.Taker.for_player(self.player)
        else:
            self.leader.__init__(self.store.path)  # the same phone: hunters hand in to it too
            self.taker = cards.Taker.for_leader(self.leader, self.phone.public)
        self.store = self.taker.store

    def take(self, chip, now=START):
        taken = self.taker.take(tap(chip), now)
        self.again = taken.again
        return taken.token

    def tokens(self):
        return [bytes.fromhex(token) for token in (self.store if self.role else self.leader).state["tokens"]]

    def hand_in(self, lose_answer=False):
        """To whoever this phone hands in to. Returns the statuses."""
        statuses = []
        for request in self.player.hand_in(self.phone.public):
            plain, reason, _ = self.phone.send(self.leader if self.role == c.HUNTER else self.master, request, self.player.code.hand_in_key)
            if plain is None:
                return f"refused {reason}"
            statuses += x.read_results(plain, x.HAND_IN, request.tokens)
            if lose_answer:
                break
            self.player.handed_in(request.tokens, self.player.code.hand_in_key)
        return statuses


def test_taking(folder, kind):
    game = Game(folder)
    hunters, phone = game.join(2)
    hunter, receiver = Taking(game, hunters, c.HUNTER), Taking(game, game.leader, c.RECEIVER)
    boss, stranger = Taking(game, hunters, phone=phone), Taking(game, game.join(3)[0], c.RECEIVER)
    chip = game.ready(kind)
    expect(f"{kind}: an empty card and a card that is not ours are refused", refused(hunter.take, chip) == cards.EMPTY
           and refused(hunter.take, new_chip(kind)) == cards.NOT_GAME)
    if kind == "NTAG424":
        half_ready = game.ready(kind)
        half_ready.versions[1] = 1
        expect(f"{kind}: C4: a card without all our keys is not a game card", refused(hunter.take, half_ready) == cards.NOT_GAME)
        other = Game(folder).ready(kind)
        expect(f"{kind}: C10: a card of another game is refused after one login", refused(hunter.take, other) == cards.OTHER_GAME
               and other.failed_logins == 1)
    token = game.team.load(tap(chip), START)
    before = contents(chip)
    expect(f"{kind}: Z2: nothing is taken before the start or after the end", refused(hunter.take, chip, START - 1) == cards.NOT_STARTED
           and refused(hunter.take, chip, END) == cards.OVER and contents(chip) == before)
    expect(f"{kind}: a receiver takes only tokens of the own team", refused(stranger.take, chip) == cards.OTHER_TEAM
           and contents(chip) == before)
    taken = hunter.take(chip)
    expect(f"{kind}: G54: a hunter takes it, and sees whose it was", taken.team == 1 and hunter.tokens() == [token]
           and record(chip) == b"" and cards.look(tap(chip)) == cards.Look(1, False) and not hunter.taker.half_taken())
    if kind != "NTAG424":
        after = bytes(chip.memory)
        expect(f"{kind}: F3: taking changes only the marker", [page for page in range(len(after) // 4)
               if before[4 * page:4 * page + 4] != after[4 * page:4 * page + 4]] == [ntag21x.MARKER])
    expect(f"{kind}: the empty card is refused by everyone", {refused(who.take, chip) for who in (hunter, receiver, boss)} == {cards.EMPTY})
    put(chip, token)
    before = contents(chip)
    expect(f"{kind}: a token that is put back is not taken twice", refused(hunter.take, chip) == cards.TAKEN_BEFORE
           and contents(chip) == before)
    copy = game.ready(kind)
    put(copy, token)
    before = contents(copy)
    expect(f"{kind}: T7, G60: a copied token is refused and stays", refused(receiver.take, copy) == cards.IS_COPY
           and contents(copy) == before)
    changed = token[:7] + bytes([token[7] ^ 1]) + token[8:]
    old = b"\2" + token[1:]
    whys = []
    for bad in (changed, old, b"\3\x09" + token[2:]):
        put(copy, bad)
        before = contents(copy)
        whys.append(refused(receiver.take, copy) if contents(copy) == before else "changed")
    expect(f"{kind}: T7: so are a changed token, an older version and an unknown team", whys == [cards.NOT_VALID] * 3)
    put(copy, b"\2\2" + token[2:])
    expect(f"{kind}: an older version is refused as such, also of the own team", refused(hunter.take, copy) == cards.NOT_VALID)
    put(copy, b"\x52" + bytes(89))
    before = record(copy)
    expect(f"{kind}: R3: a card with a receipt counts as empty, and keeps it", refused(receiver.take, copy) == cards.EMPTY
           and record(copy) == before)
    put(copy, bytes(50))
    expect(f"{kind}: unknown contents are left alone", refused(receiver.take, copy) == cards.UNKNOWN and record(copy) == bytes(50))

    chip = game.ready(kind)
    game.team.load(tap(chip), START)
    expect(f"{kind}: a receiver takes it as delivered", receiver.take(chip).team == 1 and len(receiver.tokens()) == 1)
    game.team.load(tap(chip), START)
    expect(f"{kind}: G39: a leader who hunts takes it, next to what the hunters bring", boss.take(chip).team == 1
           and hunter.hand_in() == [1] and boss.leader.score() == 2)
    boss.reload()
    expect(f"{kind}: G39: both are stored on the leader's phone", len(boss.tokens()) == boss.leader.score() == 2)
    put(copy, b"\3\7" + token[2:])
    expect(f"{kind}: a hunter hears that a token of a team outside this game is not valid", refused(hunter.take, copy) == cards.NOT_VALID
           and refused(receiver.take, copy) == cards.OTHER_TEAM)
    own = cards.TeamCards(boss.leader)
    game.prepare(chip)
    own.add(tap(chip), NOW)
    own.load(tap(chip), START)
    before = contents(chip)
    expect(f"{kind}: a hunter can't take from the own team", refused(hunter.take, chip) == refused(boss.take, chip) == cards.OWN_TEAM
           and contents(chip) == before)


def test_limit(folder, kind):
    """T12: a leader who hunts knows the limit, so a token above it stays on the card. A hunter doesn't know it."""
    game = Game(folder, limit=2)
    hunters, phone = game.join(2)
    chip, boss = game.ready(kind), Taking(game, hunters, phone=phone)
    team = game.master.state["teams"]["1"]
    for counter, reason in ((3, cards.NOT_VALID), (2, "")):
        token = c.make_token(rules.load_key(team["key"]), bytes.fromhex(team["leaders"][0]["join_key"]), 1, 0, counter, START, chip.uid)
        put(chip, token)
        expect(f"{kind}: T12: with limit 2, a leader who hunts {'refuses' if reason else 'takes'} token {counter}",
               refused(boss.take, chip) == reason and record(chip) == (token if reason else b""))


def test_whole_chain(folder):
    """From a new card to the result, with only real parts: codes, cards, messages and counting."""
    game = Game(folder, link=LINK)
    hunters, phone = game.join(2)
    hunter, receiver, boss = Taking(game, hunters, c.HUNTER), Taking(game, game.leader, c.RECEIVER), Taking(game, hunters, phone=phone)
    chips = [game.ready(kind) for kind in KINDS]
    for chip, who in zip(chips, (hunter, hunter, receiver, receiver, boss)):
        game.team.load(tap(chip), START)
        who.take(chip)
    game.team.load(tap(chips[0]), START)
    receiver.take(chips[0])
    expect("a card can be loaded again after its token was taken", len(receiver.tokens()) == 3 and game.team.issued() == 6)
    expect("hunters and receiver hand in", hunter.hand_in() == [1, 1] and receiver.hand_in() == [1, 1, 1]
           and game.leader_hands_in(hunters, phone) == [1, 1, 1])
    result = game.master.result()
    expect("from new cards to the result: 3 delivered and 3 captured", (result.delivered, result.captured) == (3, 3)
           and game.master.handed_in(1) and game.master.handed_in(2))


def test_player(folder):
    """What a player's phone does with its tokens."""
    game = Game(folder)
    old, _ = game.join(2)
    hunter = Taking(game, old, c.HUNTER)
    chips = [game.ready("NTAG213") for _ in range(3)]
    for chip in chips[:2]:
        game.team.load(tap(chip), START)
        hunter.take(chip)
    expect("without an answer everything stays to be handed in", hunter.hand_in(lose_answer=True) == [1, 1]
           and len(hunter.player.to_hand_in()) == 2 and hunter.hand_in() == [1, 1] and not hunter.player.to_hand_in())
    expect("T8: the tokens stay on the phone after that", len(hunter.tokens()) == 2)
    game.team.load(tap(chips[2]), START)
    hunter.take(chips[2])
    expect("only what is new is handed in next time", hunter.hand_in() == [1] and old.score() == 3)
    before = hunter.player.code
    hunter.player.scan(old.player_code(c.HUNTER, NOW + 60))
    expect("J8: a refreshed code of the same leader changes nothing", hunter.player.code != before and not hunter.player.to_hand_in())
    late = Taking(game, old, c.HUNTER)
    game.team.load(tap(chips[2]), START)
    late.take(chips[2])
    with late.store.change() as state:
        state["tokens"].update((game.token(1, number).hex(), False) for number in range(1000, 1500))
    sending, old_key = late.player.hand_in(late.phone.public), late.player.code.hand_in_key
    request = next(sending)
    game.master.replace_leader(2, NOW + 90)
    new, phone = game.join(2)
    late.player.scan(new.player_code(c.HUNTER, NOW + 100))
    late.player.handed_in(request.tokens, old_key)
    expect("H5: the late answer of a replaced leader doesn't count", late.player.to_hand_in() == late.tokens()
           and next(sending, None) is None)
    other = game.join(3)[0]
    expect("J8: a code of another team or role is refused", all(t.not_allowed(hunter.player.scan, code) for code in (
        other.player_code(c.HUNTER, NOW), new.player_code(c.RECEIVER, NOW), game.master.leader_code(4, NOW))))
    meaning = hunter.player.scan(new.player_code(c.HUNTER, NOW + 100))
    hunter.reload()
    hunter.leader = new
    expect("H5: after the code of a new leader everything is handed in again", meaning == c.NEW_LEADER and hunter.hand_in() == [1, 1, 1]
           and game.leader_hands_in(new, phone) == [1, 1, 1])
    expect("J8: going back to the old leader asks first", t.not_allowed(hunter.player.scan, before)
           and hunter.player.scan(before, confirmed=True) == c.OLD_LEADER and len(hunter.player.to_hand_in()) == 3)
    receiver = Taking(game, game.leader, c.RECEIVER)
    game.team.load(tap(chips[0]), START)
    receiver.take(chips[0])
    receiver.hand_in()
    game.master.replace_leader(1, NOW + 90)
    receiver.player.scan(game.join(1)[0].player_code(c.RECEIVER, NOW + 100))
    expect("N4: a receiver has nothing to hand in again after a new leader", not receiver.player.to_hand_in())
    expect("a leader's code is not for a player", t.not_allowed(rules.Player.join, game.folder / "x.json", game.master.leader_code(4, NOW)))
    many = [game.token(1, number) for number in range(1, 502)]
    with receiver.store.change() as state:
        state["tokens"] = dict.fromkeys((token.hex() for token in many), False)
    sizes = [(len(request.tokens), request.more, request.sequence) for request in receiver.player.hand_in(receiver.phone.public)]
    expect("501 tokens go in two messages with their own numbers", [size[:2] for size in sizes] == [(500, True), (1, False)]
           and sizes[1][2] == sizes[0][2] + 1)


def test_taking_cut(folder, kind):
    """C7: cut at every command. The same card finishes it, once."""
    game = Game(folder)
    hunters, phone = game.join(2)
    for name, who in (("hunter", Taking(game, hunters, c.HUNTER)), ("receiver", Taking(game, game.leader, c.RECEIVER)),
                      ("leader", Taking(game, hunters, phone=phone))):
        runs, half, done = 0, 0, set()
        for after, cut in cuts(kind):
            if after in done:
                continue
            chip = game.ready(kind)
            token = game.team.load(tap(chip), START)
            count, told = len(who.tokens()), []
            if not cut_at(chip, cut, after, lambda: told.append(who.take(chip))):
                done.add(after)
                continue
            runs += 1
            who.reload()
            waiting = chip.uid in who.taker.half_taken()
            half += waiting
            safe = record(chip) == token or token in who.tokens() or waiting
            safe = safe and bool(told) == (token in who.tokens())  # C9: once it is stored, the player hears that it is captured
            late = END + 60 if record(chip) == b"" else START  # Z2: finishing is possible after the end too
            why = refused(who.take, chip, late)
            again = refused(who.take, chip)
            if not (safe and why in ("", cards.EMPTY) and again == cards.EMPTY and token in who.tokens() and len(who.tokens()) == count + 1
                    and record(chip) == b"" and cards.look(tap(chip)) == cards.Look(1, False) and not who.taker.half_taken()
                    and not getattr(chip, "failed_logins", 0)):
                expect(f"{kind}: taking by a {name}, cut at command {cut} ({after})", False, why)
        expect(f"{kind}: C4: a {name} recovers from every cut, and has the token once", runs > 10 and half > 2,
               f"{runs} cuts, {half} half taken")


def receipt_for(token, later=0):
    """What a flag leaves on the card. The signature is not real. later: for a later token of the same card."""
    fields = (1, 1, bytes(8), token[1], int.from_bytes(token[2:6]) + later, START, token[10:17])
    return core.RECEIPT_FIELDS.pack(*fields) + bytes(64)


def test_taking_other_action(folder, kind):
    """C18: after a half taken token, the card comes back with something else on it."""
    game = Game(folder)
    hunters, _ = game.join(2)
    still_on, gone = 0, 0
    for after, cut in cuts(kind):
        if cut > 40:
            continue
        chip = game.ready(kind)
        first = game.team.load(tap(chip), START)
        hunter, receiver = Taking(game, hunters, c.HUNTER), Taking(game, game.leader, c.RECEIVER)
        if not cut_at(chip, cut, after, lambda: hunter.take(chip)) or not hunter.taker.half_taken():
            continue
        still_on, gone = still_on + bool(record(chip)), gone + (not record(chip))
        if record(chip):  # still on the card: the carrier delivers it after all
            receiver.take(chip)
        second = game.team.load(tap(chip), START)
        both = [hunter.take(chip)]
        still = hunter.again
        still = still and cards.look(tap(chip)) == cards.Look(1, True)
        both.append(hunter.take(chip))
        still = still and not hunter.again
        numbers = [int.from_bytes(token[3:6]) for token in (first, second)]
        if not still or hunter.tokens() != [first, second] or [token.counter for token in both] != numbers:
            expect(f"{kind}: a half taken token gets lost when the card was loaded again (command {cut}, {after})", False)
    expect(f"{kind}: C18: a half taken token isn't lost when the card was loaded again: one tap for each", still_on and gone,
           f"{still_on} still on the card, {gone} gone")

    def half_taken(wipe=True):
        chip = game.ready(kind)
        token = game.team.load(tap(chip), START)
        hunter = Taking(game, hunters, c.HUNTER)
        with hunter.store.change() as state:
            state["taking"][chip.uid.hex()] = token.hex()
        if wipe:
            put(chip, b"")
        return chip, token, hunter

    chip, token, hunter = half_taken()
    second = game.team.load(tap(chip), START)
    for what, contents_now in (("a receipt for a later token", None), ("a receipt of another card", receipt_for(second)),
                               ("a receipt without a token", b"\x52" + bytes(89)),
                               ("unknown contents", bytes(50))):
        chip, token, hunter = half_taken()
        contents_now = contents_now or receipt_for(token, later=1)
        put(chip, contents_now)
        hunter.take(chip, END + 60)
        expect(f"{kind}: C18: {what} on the card doesn't erase a half taken token", hunter.tokens() == [token]
               and record(chip) == contents_now and not hunter.taker.half_taken())
    chip, token, hunter = half_taken()
    game.restore(chip)
    hunter.take(chip, END + 60)
    expect(f"{kind}: C18: nor does restoring the card", hunter.tokens() == [token] and not hunter.taker.half_taken())
    chip, token, hunter = half_taken(wipe=False)
    if kind != "NTAG424":
        chip.memory[60:64] = bytes(4)
        expect(f"{kind}: a token that is still on a card without a team is not claimed", refused(hunter.take, chip) == cards.NOT_GAME
               and not hunter.tokens() and hunter.taker.half_taken() == [chip.uid])
    chip, token, hunter = half_taken(wipe=False)
    expect(f"{kind}: after the end, a token that is still on the card stays there, and the phone stops asking for it",
           refused(hunter.take, chip, END) == cards.OVER and record(chip) == token and not hunter.taker.half_taken())
    chip, token, hunter = half_taken()
    put(chip, receipt_for(token))
    expect(f"{kind}: a half taken token that a flag took is not claimed", refused(hunter.take, chip) == cards.EMPTY and not hunter.tokens()
           and not hunter.taker.half_taken())


def test_nothing_lost(folder, kind):
    """Random loading and taking by three phones, half of it cut off. Every token that was ever on the card is still somewhere."""
    random = Random("taking " + kind)
    for _ in range(40):
        game = Game(folder)
        hunters, phone = game.join(2)
        people = [Taking(game, hunters, c.HUNTER), Taking(game, game.leader, c.RECEIVER), Taking(game, hunters, phone=phone)]
        chip, seen, history = game.ready(kind), set(), []
        for _ in range(16):
            who = random.choice([None, None, *people])
            cut, after = random.randrange(1, 40), random.choice((False, True) if kind == "NTAG424" else (False, True, "erased"))
            cut = cut if random.random() < .5 else 9999
            history.append((people.index(who) if who else "load", cut, after))
            try:
                cut_at(chip, cut, after, (lambda: who.take(chip)) if who else lambda: game.team.load(tap(chip), START))
            except cards.CardRefused as exc:
                history[-1] += (exc.reason,)
            seen |= {record(chip)} - {b""}
            there = {record(chip), *(bytes.fromhex(half) for one in people for half in one.store.state["taking"].values()),
                     *(token for one in people for token in one.tokens())}
            if not seen <= there:
                expect(f"{kind}: a token was lost", False, str(history))
        for who in people:
            for _ in range(2):  # a half taken one, and what is on the card now
                refused(who.take, chip)
        people[0].hand_in()
        people[1].hand_in()
        game.leader_hands_in(hunters, phone)
        result = game.master.result()
        if result.delivered + result.captured != len(seen):
            expect(f"{kind}: every token counts once", False, f"{len(seen)} {result} {history}")
    expect(f"{kind}: after 40 random histories no token is lost, and each counts exactly once", True)


def halfway_right(chip, action):
    """C11: the main key is replaced last, and restored first. L1: no half link. Looks at the card as it is right after the cut."""
    if action == "prepare again":
        tag = isinstance(chip, SimTag)
        data, whole = (bytes(chip.memory[16:60]), found.for_ntag21x) if tag else (chip.files[2][:45], found.for_ntag424)
        if data[:2] not in (b"\0\0", b"\3\0") and data not in (whole(LINK), whole(OTHER_LINK)):
            return False
    if isinstance(chip, SimTag) or action not in ("prepare", "restore"):
        return True
    main, others = chip.versions[0] == core.ONBOARDED, [version == core.ONBOARDED for version in chip.versions[1:]]
    return not main or all(others)


def cuts(kind):
    return itertools.product((False, True, "erased") if kind != "NTAG424" else (False, True), range(1, 300))


def test_cut(folder, kind):
    """Cut the connection at every command. Holding the same card against the phone again must finish the job, with nothing lost."""
    game = Game(folder)
    runs, finished = dict.fromkeys(("prepare", "prepare again", "add", "load", "restore", "clear a copy"), 0), set()
    for action in runs:
        for after, cut in cuts(kind):
            if (action, after) in finished:
                continue
            if action == "clear a copy" and kind == "NTAG424":
                break
            chip = new_chip(kind)
            original = contents(chip)
            if action != "prepare":
                game.prepare(chip)
            if action in ("load", "restore", "prepare again"):
                game.team.add(tap(chip), NOW)
            if action == "restore":
                game.team.load(tap(chip), START)
            if action == "clear a copy":
                game.stock._forget(tap(chip))
            issued, counted = game.team.issued(), game.team.count()
            run = {"prepare": lambda: game.prepare(chip), "prepare again": lambda: game.prepare(chip, OTHER_LINK),
                   "add": lambda: game.team.add(tap(chip), NOW), "load": lambda: game.team.load(tap(chip), START),
                   "restore": lambda: game.restore(chip, confirmed=True), "clear a copy": lambda: game.restore(chip)}[action]
            chip.cut, chip.cut_after = chip.count + cut, after
            try:
                run()
                reached = chip.count >= chip.cut
            except SmartcardException:
                reached = True
            chip.cut = None
            if not reached:
                finished.add((action, after))
                continue
            runs[action] += 1
            if not halfway_right(chip, action):
                expect(f"{kind}: {action}: C11 or L1 broken when cut at command {cut} ({after})", False)
            # As after the app was closed: only what is stored is left.
            game.leader = rules.Leader(game.leader.store.path)
            game.team, game.stock = cards.TeamCards(game.leader), cards.CardStock(game.stock.store.path)
            why = refused(run)
            if action.startswith("prepare"):
                ok = not why and empty_status(chip, 0) and record(chip) == b""
                ok = ok and link(chip) == (LINK if action == "prepare" else OTHER_LINK)
            elif action == "add":
                ok = not why and empty_status(chip, 1) and game.team.count() == counted + 1 and not game.leader.state["adding"]
            elif action == "load":  # it may have been finished just before the cut
                token = c.Token.read(record(chip), game.master.team_keys())
                ok = why in ("", cards.HAS_TOKEN) and token and token.uid == chip.uid and token.counter == game.team.issued()
                ok = ok and issued < token.counter <= issued + 2  # one is lost if the card was still empty
                ok = ok and cards.look(tap(chip)) == cards.Look(1, True) and not game.leader.state["loading"]
            elif action == "restore":
                ok = why in ("", cards.NOT_GAME) and contents(chip) == original
            else:
                ok = why in ("", cards.NOT_GAME) and not any(chip.memory[4 * 15:4 * 40])
            if not ok or getattr(chip, "failed_logins", 0) or not getattr(chip, "written", set()) <= GAME_PAGES:
                expect(f"{kind}: {action}, cut at command {cut} ({after})", False, why)
    expect(f"{kind}: every action recovers from every cut", min(n for a, n in runs.items() if kind != "NTAG424" or a != "clear a copy") > 5,
           ", ".join(f"{action} {n}" for action, n in runs.items()))


def test_restore_unfinished(folder, kind):
    """A card whose preparing broke off can be restored too, wherever that was."""
    game = Game(folder)
    done, runs = set(), 0
    for after, cut in cuts(kind):
        if after in done:
            continue
        chip = new_chip(kind)
        original = contents(chip)
        chip.cut, chip.cut_after = chip.count + cut, after
        try:
            game.prepare(chip)
            if chip.count < chip.cut:
                done.add(after)
        except SmartcardException:
            runs += 1
        chip.cut = None
        why = refused(game.restore, chip)
        if contents(chip) != original or why not in ("", cards.NOT_GAME) or game.stock.count():
            expect(f"{kind}: restoring after preparing was cut at command {cut} ({after})", False, why)
    expect(f"{kind}: a half prepared card can be restored after every cut", runs > 20, str(runs))


def cut_at(chip, cut, after, action):
    """Does this with the connection cut at one command. Returns whether it was."""
    chip.cut, chip.cut_after = chip.count + cut, after
    try:
        action()
        return chip.count >= chip.cut
    except SmartcardException:
        return True
    finally:
        chip.cut = None


def use_for_something_else(chip):
    """The owner writes something with another app."""
    if isinstance(chip, SimTag):
        chip.memory[16:16 + 76] = b"\3\x48\xD1\1\x44T\2en" + b"n" * 67
    else:
        chip.files[2] = b"\0\x0fnew from the owner".ljust(256, b"\0")
        chip.file = b"\5hello".ljust(128, b"\0")


def test_other_action(folder, kind):
    """After a cut, something else happens to the card than a repetition."""
    taken = again = 0
    game = Game(folder)
    receiver = Phone().scan(game.leader.player_code(c.RECEIVER, NOW))
    for after, cut in cuts(kind):
        if cut > 60:
            continue
        chip = game.ready(kind)
        if not cut_at(chip, cut, after, lambda: game.team.load(tap(chip), START)) or not record(chip):
            continue
        tokens = [take(chip, receiver.code.file_key), game.team.load(tap(chip), START)]
        taken += 1
        if receiver.hand_in(game.master, *tokens) != [1, 1] or game.master.result().delivered != 2 * taken:
            expect(f"{kind}: a token that was taken after a cut at command {cut} ({after}) is given out again", False)
    expect(f"{kind}: T6: a token that was taken before the leader saw it on the card is never written again", taken > 0, str(taken))

    for after, cut in cuts(kind):
        if cut > 40:
            continue
        chip = new_chip(kind)
        original = contents(chip)
        game.prepare(chip)
        if not cut_at(chip, cut, after, lambda: game.team.add(tap(chip), NOW)):
            continue
        again += 1
        game.restore(chip)
        if contents(chip) != original or refused(game.team.add, tap(chip), NOW + 121) != cards.NOT_GAME or contents(chip) != original:
            expect(f"{kind}: a restored card that a leader was adding (command {cut}, {after}) becomes a game card again", False)
    expect(f"{kind}: F7: a card that was restored after a broken-off adding stays restored", again > 5, str(again))

    if kind.startswith("blank"):
        for cut in range(1, 60):
            chip = new_chip(kind)
            chip.memory[16:24] = ntag21x.NO_MESSAGE + bytes(4)  # with this, it looks the same as a tag that is prepared without a link
            original = contents(chip)
            game.prepare(chip, "")
            cut_at(chip, cut, "erased", lambda: game.team.add(tap(chip), NOW))
            game.restore(chip)
            if refused(game.team.add, tap(chip), NOW + cards.ADD_AGAIN + 1) != cards.NOT_GAME or contents(chip) != original:
                expect(f"{kind}: without a link, a restored card becomes a game card again (command {cut})", False)
        expect(f"{kind}: F7: also a tag that looks the same as one that a leader was adding", True)

    chip = game.ready(kind)
    game.team.load(tap(chip), START)
    if kind == "NTAG424":
        chip.files[2] = chip.files[2][:255] + b"\1"
        game.prepare(chip)
        repaired = cards.look(tap(chip)) == cards.Look(1, True)
        take(chip, receiver.code.file_key)
        chip.files[2] = chip.files[2][:255] + b"\2"
        game.team.add(tap(chip), NOW)
        expect("NTAG424: C9: a public status that is out of date is corrected", repaired and empty_status(chip, 1))


def test_leader_between(folder, kind):
    """Between two taps of the leader, someone else did something with the card."""
    receipt = b"\x52" + bytes(range(89))
    runs = dict.fromkeys(("receipt", "other token", "receipt replaced", "again", "other team", "restored"), 0)
    for after, cut in cuts(kind):
        if cut > 80:
            continue
        wrong = lambda what: expect(f"{kind}: {what}, cut at command {cut} ({after})", False)  # noqa: E731
        game, chip = Game(folder), new_chip(kind)
        game.prepare(chip)
        game.team.add(tap(chip), NOW)
        if cut_at(chip, cut, after, lambda: game.team.load(tap(chip), START)) and game.leader.state["loading"]:
            runs["receipt"] += 1
            put(chip, receipt)
            token = game.team.load(tap(chip), START)
            if receipt.hex() not in game.leader.state["receipts"] or record(chip) != token or c.Token.read(
                    token, game.master.team_keys()).counter != 2:
                wrong("R2: a receipt on a card that was being loaded is lost")
            take(chip, game.master.token_file_key())
            if cut_at(chip, cut, after, lambda: game.team.load(tap(chip), START)) and game.leader.state["loading"]:
                runs["other token"] += 1
                put(chip, token)  # not the one that was being written
                if refused(game.team.load, tap(chip), START) != cards.HAS_TOKEN or record(chip) != token:
                    wrong("another token is taken for the one that was being loaded")

        game, chip = Game(folder), new_chip(kind)
        game.prepare(chip)
        game.team.add(tap(chip), NOW)
        put(chip, receipt)
        if cut_at(chip, cut, after, lambda: game.team.load(tap(chip), START)):
            runs["receipt replaced"] += 1
            if record(chip) not in (b"", receipt) and not c.Token.read(record(chip), game.master.team_keys()):
                wrong("replacing a receipt leaves half a token that looks whole")

        game, chip = Game(folder), new_chip(kind)
        game.prepare(chip)
        game.team.add(tap(chip), NOW)
        before = contents(chip)
        if cut_at(chip, cut, after, lambda: game.team.add(tap(chip), NOW)):
            runs["again"] += 1
            if contents(chip) != before:
                wrong("F7: adding a card of the own team again writes to it")

        game, chip = Game(folder), new_chip(kind)
        other = cards.TeamCards(game.join(2)[0])
        game.prepare(chip)
        if cut_at(chip, cut, after, lambda: game.team.add(tap(chip), NOW)) and cards.look(tap(chip)) == cards.Look(0, False):
            runs["other team"] += 1
            other.add(tap(chip), NOW)
            if refused(game.team.add, tap(chip), NOW + 60) != cards.OTHER_TEAM or not empty_status(chip, 2):
                wrong("C14: a card that another team added meanwhile moves without a question")

        game, chip = Game(folder), new_chip(kind)
        game.prepare(chip)
        if cut_at(chip, cut, after, lambda: game.team.add(tap(chip), NOW)):
            runs["restored"] += 1
            game.restore(chip)
            original = contents(chip)
            if refused(game.team.add, tap(chip), NOW + 60) != cards.NOT_GAME or contents(chip) != original:
                wrong("F7: a restored card becomes a game card again within 2 minutes")
    expect(f"{kind}: the leader's phone sees what happened to a card since a broken connection", min(runs.values()) > 0,
           ", ".join(f"{name} {count}" for name, count in runs.items()))


def test_used_since(folder, kind):
    """The owner uses a card for something else, after its preparing broke off before anything changed."""
    for action in ("prepare", "restore"):
        game, chip = Game(folder), new_chip(kind)
        real = rules.Store.save

        def save(store, state):  # the backup is stored, and then the card is gone
            real(store, state)
            raise SmartcardException("gone")

        with mock.patch.object(rules.Store, "save", save):
            try:
                game.prepare(chip)
            except SmartcardException:
                pass
        use_for_something_else(chip)
        newer = contents(chip)
        why = refused(game.prepare if action == "prepare" else game.restore, chip)
        if kind == "NTAG424":
            expect(f"NTAG424: {action} leaves newer contents alone", why == (cards.NOT_EMPTY if action == "prepare" else "")
                   and contents(chip) == newer)
            chip.file = b"\0\x7e".ljust(128, b"\0")
            newer = contents(chip)
            game.prepare(chip)
            game.restore(chip)
            expect("NTAG424: and the newer contents are the backup when it is prepared", contents(chip) == newer)
            stopped = 0
            for cut in range(1, 200):
                chip = new_chip()
                if cut_at(chip, cut, False, lambda: game.prepare(chip)) and (
                        chip.settings[2], chip.versions[3]) == (core.GAME_SETTINGS, 1):
                    chip.file = b"\5hello".ljust(128, b"\0")
                    if refused(game.prepare, chip) != cards.NOT_EMPTY or chip.file[:6] != b"\5hello":
                        expect(f"NTAG424: other contents after preparing was cut at command {cut} are wiped", False)
                    stopped += 1
            expect("NTAG424: other contents on a half prepared card are left alone too", stopped > 5, str(stopped))
        else:
            expect(f"{kind}: {action} asks before it replaces newer contents", why == cards.CHANGED and contents(chip) == newer)
            game.prepare(chip, confirmed=True)
            game.restore(chip)
            expect(f"{kind}: after a yes, the newer contents are the backup", contents(chip) == newer)


def test_mixed(folder, kind):
    """Random actions of two leaders, a player and the Game Master, half of them cut off."""
    random = Random(kind)
    for _ in range(60):
        game = Game(folder)
        other = cards.TeamCards(game.join(2)[0])
        chip, history, tokens, now = new_chip(kind), [], set(), START
        original, public = contents(chip), game.master.team_keys()
        for _ in range(14):
            now += random.choice((1, 30, 200))
            team = random.choice((game.team, other))
            name, action = random.choice((
                ("prepare", lambda: game.prepare(chip, random.choice((LINK, "", OTHER_LINK)))), ("add", lambda: team.add(tap(chip), now)),
                ("add", lambda: team.add(tap(chip), now, confirmed=True)), ("load", lambda: team.load(tap(chip), now)),
                ("load", lambda: team.load(tap(chip), now)), ("restore", lambda: game.restore(chip)),
                ("take", lambda: take(chip, game.master.token_file_key())
                 if (cards.look(tap(chip)) or cards.Look(0, 0)).carries else None)))
            before = c.Token.read(record(chip), public) if len(record(chip)) == 89 else None
            cut, after = random.randrange(1, 60), random.choice((False, True) if kind == "NTAG424" else (False, True, "erased"))
            history.append((name, now - START, cut, after))
            try:
                cut_at(chip, cut if random.random() < .5 else 9999, after, action)
            except cards.CardRefused as exc:
                history[-1] += (exc.reason,)
            token = c.Token.read(record(chip), public) if len(record(chip)) == 89 else None
            wrong = before is not None and before != token and name != "take"
            if token and token != before:
                wrong |= (token.team, token.counter) in tokens or token.uid != chip.uid
                tokens.add((token.team, token.counter))
            if wrong:
                expect(f"{kind}: a token was destroyed, or a number was used twice", False, str(history))
        if refused(game.restore, chip, confirmed=True) not in ("", cards.NOT_GAME) or contents(chip) != original or game.stock.count():
            expect(f"{kind}: a card can always be restored", False, str(history))
    expect(f"{kind}: after 60 random histories no token was destroyed, no number used twice, and every card restored", True)


def test_order(folder):
    """What must be remembered is stored before the card changes."""
    for kind, action in itertools.product(KINDS, ("prepare", "add", "load")):
        game, chip = Game(folder), new_chip(kind)
        if action != "prepare":
            game.prepare(chip)
        if action == "load":
            game.team.add(tap(chip), NOW)
        before = contents(chip)
        run = {"prepare": lambda: game.prepare(chip), "add": lambda: game.team.add(tap(chip), NOW),
               "load": lambda: game.team.load(tap(chip), START)}[action]
        with mock.patch.object(rules.os, "fsync", side_effect=OSError("disk full")):
            try:
                run()
                stopped = False
            except OSError:
                stopped = True
        if not stopped or contents(chip) != before or game.team.issued():
            expect(f"{kind}: {action} with a full disk", False)
        run()
    expect("T6, F7: with a full disk no card changes and no number is used, and later it works", True)

    game, chip = Game(folder), None
    chip = game.ready()
    real = rules.Store.save

    def save(store, state):  # the disk is full after the card was written
        if not state.get("loading", True):
            raise OSError("disk full")
        real(store, state)

    with mock.patch.object(rules.Store, "save", save):
        try:
            game.team.load(tap(chip), START)
        except OSError:
            pass
    token = record(chip)
    expect("a token that is on the card but not yet marked as loaded stays that token", token
           and game.team.load(tap(chip), START + 60) == token == record(chip) and game.team.issued() == 1)
    again = rules.Leader.join(game.folder / "again.json", game.leader.joined, game.leader.master_key, issued=game.team.issued())
    new = c.Token.read(cards.TeamCards(again).load(tap(game.ready()), START), game.master.team_keys())
    expect("T1: a leader who joins the same game again goes on counting", new.counter == 2)


def test_example(folder):
    """The worked example, against simulated cards that really have these contents."""
    example = json.loads((HERE / "examples.json").read_text())["card"]
    part = lambda name: bytes.fromhex(example[name])  # noqa: E731
    uid, tokens = part("card_uid"), []
    game = Game(folder)
    game.leader.joined = game.team.joined = dataclasses.replace(game.leader.joined, file_key=part("token_file_key"))
    card, tag = SimCard(example["card_uid"]), SimTag(example["card_uid"], 213)
    card.keys[3], card.versions, card.settings[2] = part("key_3"), [0x42] * 5, core.GAME_SETTINGS
    card.file, card.files[2] = part("ntag424_token_file"), card.files[2][:253] + part("ntag424_public_status")
    tag.memory[60:160] = part("ntag21x_pages_15_to_39")
    for chip in (card, tag):
        kind = "the tag" if chip is tag else "the NTAG424"
        contents_read, _ = game.team._contents(tap(chip), chip is tag)
        tokens.append(contents_read)
        expect(f"examples: {kind} of team 1 carries a token for this card", cards.look(tap(chip)) == cards.Look(1, True)
               and contents_read[10:17] == uid)
        if chip is tag:
            tag.memory[60:68] = part("ntag21x_page_15_no_team") + bytes(4)
        else:
            card.files[2] = card.files[2][:253] + part("ntag424_public_status_no_team")
        expect(f"examples: {kind} without a team", cards.look(tap(chip)) == cards.Look(0, False))
    expect("examples: both hold the same token", tokens[0] == tokens[1])


def test_refused_cards(folder):
    game = Game(folder)
    full, strange, locked = new_chip(), new_chip(), new_chip("NTAG213")
    full.file = b"\5hello".ljust(128, b"\0")
    strange.settings[2] = bytes.fromhex("0000E0")
    locked.memory[4 * 2 + 2] = 1
    before = [contents(chip) for chip in (full, strange, locked)]
    expect("a card with something of another app in the token file is refused", refused(game.prepare, full) == cards.NOT_EMPTY)
    expect("a card with other settings is refused", refused(game.prepare, strange) == cards.UNKNOWN)
    try:
        game.prepare(locked)
        message = ""
    except core.CardError as exc:
        message = str(exc)
    expect("F4: a locked tag is refused", "locked" in message)
    expect("nothing on them changed, and nothing was stored", before == [contents(chip) for chip in (full, strange, locked)]
           and game.stock.count() == 0)
    chip = game.ready()
    chip.files[2] = chip.files[2][:253] + bytes([9, 1, 1])
    expect("a public status of a later version is not guessed", cards.look(tap(chip)) is None
           and refused(game.team.load, tap(chip), START) == cards.UNKNOWN)
    try:
        game.stock.prepare(tap(new_chip()), "http://example.org", {})
        wrong = False
    except core.CardError:
        wrong = True
    expect("a wrong web address is refused before anything changes", wrong and game.stock.count() == 1)
    chip = new_chip("NTAG215")
    game.prepare(chip)
    chip.memory[4 * 15:4 * 16] = bytes(4)
    expect("F7: a tag with zeros on page 15 that the leader wasn't adding is not a game card",
           refused(game.team.add, tap(chip), NOW) == cards.NOT_GAME)
    game.prepare(chip)
    expect("the Game Master can prepare it again", empty_status(chip, 0))
    path = game.stock.store.path
    game.stock.lost(chip.uid)
    expect("G45: a card that is lost can be taken off the list", game.stock.count() == 1 and t.not_allowed(game.stock.lost, chip.uid))
    expect("only the owner can read the card keys", path.stat().st_mode & 0o777 == 0o600 and game.stock.key.hex() in path.read_text())
    expect("existing card keys are never overwritten", t.not_allowed(cards.CardStock.create, path))
    expect("the leader's file has no card master key", game.stock.key.hex() not in json.dumps(game.leader.state))


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as temporary:
        for kind_of_card in sys.argv[1:] or KINDS:
            for test in (test_preparing, test_loading, test_teams, test_cut, test_restore_unfinished, test_other_action, test_leader_between,
                         test_used_since, test_mixed, test_taking, test_limit, test_taking_cut,
                         test_taking_other_action, test_nothing_lost):
                test(temporary, kind_of_card)
        for test in (test_whole_chain, test_player, test_order, test_example, test_refused_cards):
            test(temporary)
    print(f"ALL PASSED ({t.passed})")
