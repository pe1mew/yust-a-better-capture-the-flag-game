#!/usr/bin/env python3
"""Runs the card code of the next version on a REAL card on the reader. It writes to the card, and restores it at the end.

usage: real_card.py look                    only reads
       real_card.py chain                   prepare, add, load and take by everyone, hand in, count, restore
       real_card.py cut ACTION ...          prepare | add | load | take | restore: with the connection broken off around every command
                                            that changes the card
       real_card.py pull [SECONDS]          loads and takes while you pull the card away and put it back
       real_card.py restore                 after a test that stopped
       ... --simulate NTAG424 | NTAG213     the same on a simulated card, to test this script; pull then breaks off at random

The key of the card and what was on it are in prototype/keys/next-test/ (never in git). Without that file the card can't be restored.
It refuses a card that something else uses, and stops at the first refused login (C10).
"""
import json
import sys
import tempfile
import time
from random import Random
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import test_cards as t  # noqa: E402
from test_cards import END, LINK, NOW, START, c, cards, core, ntag21x  # noqa: E402
from ntag424 import CardError  # noqa: E402
from smartcard.Exceptions import CardConnectionException, SmartcardException  # noqa: E402

KEYS = HERE.parents[2] / "keys"
CHANGES = {0x8D, 0xC4, 0x5F, 0xD6}  # write, change key, change settings, write a page
unplanned = []  # connections that broke off by themselves
ACTIONS = ("prepare", "add", "load", "take", "restore")


class Cut:
    """A connection that breaks off before or after the nth command that changes the card. n = 0: never."""

    def __init__(self, conn, n=0, after=False):
        self.conn, self.n, self.after, self.count, self.gone = conn, n, after, 0, False

    def transmit(self, apdu, *rest):
        changes = apdu[1] in CHANGES
        self.count += changes
        if self.gone or self.n and changes and self.count == self.n and not self.after:
            self.gone = True
            raise CardConnectionException("cut before")
        answer = self.conn.transmit(apdu, *rest)
        if self.n and changes and self.count == self.n:
            self.gone = True
            raise CardConnectionException("cut after")
        return answer

    def getATR(self):
        return self.conn.getATR()

    def disconnect(self):
        self.conn.disconnect()


class Reader:
    """Takes the place of tap() in the tests. Every tap is a new connection, and always to the same card."""

    def __init__(self, simulate=None):
        self.chip = t.new_chip(simulate) if simulate else None
        if simulate == "NTAG424":
            self.chip.versions[:] = [0] * 5  # as on a new card
        self.card = self.uid = None
        self.next_cut = (0, False)
        self.random = Random(1)
        self.flaky = False  # only for a simulated card

    def tap(self, _=None):
        if self.card:
            self.card.close()
        self.card = None
        card = self.sim() if self.chip else core.KeyCard(20)
        if self.uid not in (None, card.uid):
            card.close()
            sys.exit("STOP: this is another card. Nothing was written to it.")
        if self.flaky and self.chip and self.random.random() < .5:
            self.next_cut = (self.random.randrange(1, 4), self.random.random() < .5)
        card.conn = Cut(card.conn, *self.next_cut)
        self.next_cut = (0, False)
        self.card, self.uid = card, card.uid
        return card

    def sim(self):
        card = core.KeyCard.__new__(core.KeyCard)
        card.conn, card.uid, self.chip.auth = self.chip, self.chip.uid, None
        return card

    def cut(self, n, after, action):
        """Returns whether the connection really broke off."""
        self.next_cut = (n, after)
        try:
            action()
        except cards.CardRefused:
            raise
        except (CardError, SmartcardException) as exc:
            if not self.card.conn.gone:  # a real one: as good as a planned one, but we want to know
                unplanned.append(str(exc))
                return True
        return self.card.conn.gone


def ok(what, right, detail=""):
    if not right:
        sys.exit(f"FAIL: {what} {detail}\nStopped. The card may still be prepared: run 'restore'.")
    print(f"PASS: {what}", flush=True)


def steady(action, *args, **options):
    """Until it works: the card may still be moving. A refusal is never repeated (C10)."""
    for _ in range(40):
        try:
            return action(*args, **options)
        except cards.CardRefused:
            raise
        except (CardError, SmartcardException) as exc:
            last = exc
            unplanned.append(str(exc))
            time.sleep(.3)
    sys.exit(f"STOP: no steady connection with the card: {last}\nThe card may still be prepared: run 'restore'.")


def snapshot(card):
    """Everything the game can change, on a card with factory keys. As text."""
    if ntag21x.is_tag(card):
        return ntag21x.pages(card, 0, 40).hex()
    versions = core.key_versions(card)
    card.select()
    settings = [card._native(0xF5, [n]).hex() for n in (2, 3)]
    public = (card.read_public(2, 0, 128) + card.read_public(2, 128, 128)).hex()
    card.login(3, core.FACTORY_KEY)
    return json.dumps([versions, settings, public, card.read(3, 128).hex()])


def need_free(card, stock):
    """Without a login. Stops unless this card is new, or was prepared by this script."""
    if card.uid.hex() in stock.store.state["cards"]:
        return
    demo = KEYS / "demo-master.json"
    if demo.exists() and card.uid.hex() in json.loads(demo.read_text()).get("cards", {}) or (KEYS / f"{card.uid.hex()}.json").exists():
        sys.exit("STOP: the demo or a card test still has keys for this card. Restore it there first.")
    if ntag21x.is_tag(card):
        ntag21x.check_usable(card)
        if ntag21x.pages(card, 15, 1)[:2] == b"CF":
            sys.exit("STOP: this tag is a game card already.")
    elif core.key_versions(card) not in ([0] * 5, [1] * 5) or core.status_settings(card) != core.FACTORY_SETTINGS:
        sys.exit("STOP: this card doesn't have factory keys and settings.")


class Test:
    def __init__(self, reader, stock, folder):
        self.reader, self.stock, self.folder = reader, stock, folder
        self.new_game()

    def new_game(self):
        self.game = t.Game(self.folder, stock=self.stock, link=LINK)
        self.hunters, self.phone = self.game.join(2)
        self.hunter = t.Taking(self.game, self.hunters, c.HUNTER)
        self.receiver = t.Taking(self.game, self.game.leader, c.RECEIVER)
        self.boss = t.Taking(self.game, self.hunters, phone=self.phone)

    def look(self):
        return cards.look(self.reader.tap())

    def prepare(self):
        self.game.prepare(None)

    def add(self):
        self.game.team.add(self.reader.tap(), NOW)

    def load(self):
        return self.game.team.load(self.reader.tap(), START)

    def take(self):
        return self.hunter.take(None)

    def restore(self):
        self.game.restore(None)

    def link(self):
        card = self.reader.tap()
        return (ntag21x if ntag21x.is_tag(card) else core).read_link(card)

    def restored(self, before):
        return snapshot(self.reader.tap()) == before and not self.stock.count()

    def chain(self, before):
        self.prepare()
        ok("a prepared card is empty, has no team, and has the link", self.look() == cards.Look(0, False)
           and self.link() == LINK, self.look())
        self.add()
        ok("the leader adds it to the team", self.look() == cards.Look(1, False))
        for name, who in (("hunter", self.hunter), ("receiver", self.receiver), ("leader who hunts", self.boss)):
            token = self.load()
            ok(f"the leader loads a token for the {name}", self.look() == cards.Look(1, True))
            ok(f"the {name} takes it", who.take(None).team == 1 and token in who.tokens() and self.look() == cards.Look(1, False))
            ok("the card is empty for everyone after that", {t.refused(one.take, None) for one in (self.hunter, self.receiver, self.boss)}
               == {cards.EMPTY})
        self.load()
        ok("a card of the own team is refused, and keeps its token", t.refused(
            t.Taking(self.game, self.game.join(3)[0], c.RECEIVER).take, None) == cards.OTHER_TEAM and self.look() == cards.Look(1, True))
        ok("nothing is taken after the end", t.refused(self.hunter.take, None, END) == cards.OVER)
        self.prepare()
        ok("preparing a card with a real token keeps it", self.look() == cards.Look(1, True))
        ok("restoring a card with a real token asks first", t.refused(self.restore) == cards.REAL_TOKEN)
        self.receiver.take(None)
        ok("the receiver takes that one", len(self.receiver.tokens()) == 2)
        ok("hunter, receiver and leader hand in", self.hunter.hand_in() == [1] and self.receiver.hand_in() == [1, 1]
           and self.game.leader_hands_in(self.hunters, self.phone) == [1, 1])
        result = self.game.master.result()
        ok("the result is 2 delivered and 2 captured", (result.delivered, result.captured) == (2, 2), result)
        self.restore()
        ok("the card is exactly as it was before", self.restored(before))

    def cuts(self, action, before):
        runs = 0
        for after in (False, True):
            for n in range(1, 60):
                self.new_game()
                if action != "prepare":
                    steady(self.prepare)
                if action in ("load", "take"):
                    steady(self.add)
                token = steady(self.load) if action == "take" else None
                if not self.reader.cut(n, after, getattr(self, action)):
                    break
                runs += 1
                where = f"{action}, cut {'after' if after else 'before'} change {n}"
                if action == "take":
                    self.hunter.reload()
                    why = steady(t.refused, self.take)
                    right = why in ("", cards.EMPTY) and self.hunter.tokens() == [token] and steady(self.look) == cards.Look(1, False)
                elif action == "restore":
                    why = steady(t.refused, self.restore)
                    right = why in ("", cards.NOT_GAME) and steady(self.restored, before)
                else:
                    why = steady(t.refused, getattr(self, action))
                    right = steady(self.look) == cards.Look(int(action != "prepare"), action == "load")
                    if action == "load":
                        why = steady(t.refused, self.load) and ""
                        right = right and steady(self.take).team == 1
                    right = right and not why and steady(self.link) == LINK
                if not right:
                    ok(where, False, why)
                if action == "prepare":
                    steady(self.restore)
                    if not steady(self.restored, before):
                        ok(f"{where}, then restored", False)
            else:
                ok(f"{action}: it ends", False)
        ok(f"{action}: recovers from {runs} cuts, before and after every change", runs)
        if self.stock.count():
            steady(self.game.restore, None, confirmed=True)
        ok("the card is exactly as it was before", steady(self.restored, before))

    def pull(self, seconds, before):
        steady(self.prepare)
        steady(self.add)
        self.reader.flaky = True
        end, loaded, broken, people = time.monotonic() + seconds, [], 0, (self.hunter, self.receiver)
        print(f"Now pull the card away and put it back, again and again, for {seconds} seconds.", flush=True)
        turn = 0
        while time.monotonic() < end:
            turn += 1
            try:
                if turn % 2:
                    loaded.append(self.load())
                else:
                    people[turn // 2 % 2].take(None)
            except cards.CardRefused as exc:
                if exc.reason not in (cards.EMPTY, cards.HAS_TOKEN):
                    ok("only expected refusals", False, exc)
            except (CardError, SmartcardException):
                broken += 1
        print("Leave the card on the reader now.", flush=True)
        time.sleep(3)
        self.reader.flaky = False
        for _ in range(2):
            for who in people:
                steady(t.refused, who.take, None)
        taken = [token for who in people for token in who.tokens()]
        ok(f"{len(loaded)} tokens loaded, {broken} broken connections, none lost", set(loaded) <= set(taken))
        self.hunter.hand_in()
        self.receiver.hand_in()
        self.game.leader_hands_in(self.hunters, self.phone)
        result = self.game.master.result()
        ok(f"each counts once, also the {len(taken) - len(set(taken))} that two phones have (C18)",
           result.delivered + result.captured == len(set(taken)), result)
        ok("the card is empty, and no phone still waits for it", steady(self.look) == cards.Look(1, False)
           and not any(who.taker.half_taken() for who in people))
        steady(self.restore)
        ok("the card is exactly as it was before", steady(self.restored, before))


def main(arguments):
    simulate = None
    if "--simulate" in arguments:
        at = arguments.index("--simulate")
        simulate = arguments[at + 1]
        del arguments[at:at + 2]
    command, *rest = arguments or ["help"]
    if command not in ("look", "chain", "cut", "pull", "restore") or command == "cut" and not (rest and set(rest) <= set(ACTIONS)):
        sys.exit(__doc__)
    with tempfile.TemporaryDirectory() as temporary:
        own = Path(temporary) if simulate else KEYS / "next-test"
        own.mkdir(mode=0o700, parents=True, exist_ok=True)
        path = own / "cards.json"
        stock = cards.CardStock(path) if path.exists() else cards.CardStock.create(path)
        reader = Reader(simulate)
        t.tap = reader.tap
        steady(lambda: need_free(reader.tap(), stock))
        card = steady(reader.tap)
        known = stock.count() and card.uid.hex() in stock.store.state["cards"]
        kind = ntag21x.kind(card)[0] if ntag21x.is_tag(card) else "NTAG424"
        print(f"{kind}, {'prepared by this test' if known else 'free'}: {cards.look(card)}", flush=True)
        if command == "look":
            return
        saved = own / f"before-{card.uid.hex()}.json"  # what the card must be like at the end
        if command == "restore":
            steady(lambda: stock.restore(reader.tap(), {}, confirmed=True))
            ok("the card is exactly as it was before", steady(lambda: snapshot(reader.tap())) == json.loads(saved.read_text()))
            return
        if known:
            sys.exit("STOP: a test stopped halfway on this card. Run 'restore' first.")
        before = steady(lambda: snapshot(reader.tap()))
        saved.write_text(json.dumps(before))
        test = Test(reader, stock, temporary)
        if command == "chain":
            test.chain(before)
        elif command == "pull":
            test.pull(int(rest[0]) if rest else 60, before)
        else:
            for action in rest:
                test.cuts(action, before)
        if reader.card:
            reader.card.close()
    if unplanned:
        print(f"{len(unplanned)} connections broke off by themselves; the action was repeated: {sorted(set(unplanned))}")
    print("ALL PASSED")


if __name__ == "__main__":
    main(sys.argv[1:])
