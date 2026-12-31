#!/usr/bin/env python3
"""Tests preparing cards, adding them to a team, and making and loading tokens in the next version. On simulated cards, with the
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


def test_whole_chain(folder):
    """From a new card to the result."""
    game = Game(folder, link=LINK)
    hunters, phone = game.join(2)
    hunter = Phone().scan(hunters.player_code(c.HUNTER, NOW))
    receiver = Phone().scan(game.leader.player_code(c.RECEIVER, NOW))
    chips = [game.ready(kind) for kind in KINDS]
    for chip in chips:
        game.team.load(tap(chip), START)
    expect("the hunter's code opens the cards", hunter.code.file_key == game.master.token_file_key())
    captured = [take(chip, hunter.code.file_key) for chip in chips[:2]]
    delivered = [take(chip, receiver.code.file_key) for chip in chips[2:]]
    expect("a card can be loaded again after its token was taken", [c.Token.read(
        game.team.load(tap(chips[0]), START), game.master.team_keys()).counter, cards.look(tap(chips[0]))]
        == [len(KINDS) + 1, cards.Look(1, True)])
    expect("hunters and receiver hand in", hunter.hand_in(hunters, *captured) == [1, 1] and game.leader_hands_in(hunters, phone) == [1, 1]
           and receiver.hand_in(game.master, *delivered) == [1, 1, 1])
    result = game.master.result()
    expect("from new cards to the result: 3 delivered and 2 captured", (result.delivered, result.captured) == (3, 2))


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
                if cut_at(chip, cut, False, lambda: game.prepare(chip)) and chip.settings[2] == core.GAME_SETTINGS and chip.versions[3] == 1:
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
            for test in (test_preparing, test_loading, test_teams, test_cut, test_restore_unfinished, test_other_action,
                         test_used_since, test_mixed):
                test(temporary, kind_of_card)
        for test in (test_whole_chain, test_order, test_example, test_refused_cards):
            test(temporary)
    print(f"ALL PASSED ({t.passed})")
