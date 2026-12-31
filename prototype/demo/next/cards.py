"""Cards of the next version: preparing and restoring them (Game Master), adding them to a team and loading tokens (leader of a hunted
team), and taking tokens (hunter, receiver, and a leader who hunts).

Works with the NTAG424 DNA and the NTAG213, 215 and 216. The rules are in CONTRACT.md, sections 2 and 3. Every function handles one card
that is held against the reader. If the connection breaks there is a SmartcardException, and holding the same card against it again
finishes the job: what must be remembered is stored before the card changes. In between, anything can have happened to the card, so every
function first looks at what is on it now.

The keys and the backups of all cards are in a file of their own (CardStock), because they last longer than one game.
"""
import os
from dataclasses import dataclass

import codes as c  # first: it makes the demo's modules findable
import found
import master_core as core
import ntag21x
from ntag424 import CardError, _cmac
from rules import RuleError, Store
from smartcard.Exceptions import SmartcardException

MARK = b"CF\x03"  # page 15 of a tag, with the team after it (F6)
FILE_KEY_LABEL = b"ctfdemo-token-file"
RECEIPT, COPY, INVALID, TOKEN = "receipt", "copy", "invalid", "token"  # what a card can carry; "" = nothing
KEY_NOT_ACCEPTED = "91AE"

# Why a card is refused. The app has a message for each. REAL_TOKEN, OTHER_TEAM and CHANGED are questions: call again
# with confirmed=True.
NOT_GAME, OTHER_GAME, NOT_EMPTY, UNKNOWN = "not a game card", "other game", "not empty", "unknown contents"
IS_COPY, NOT_VALID, HAS_TOKEN = "copied token", "token not valid", "has a token"
REAL_TOKEN, OTHER_TEAM, NO_TEAM = "real token", "other team", "no team"
LIMIT, NOT_STARTED, OVER = "limit reached", "not started", "over"
CHANGED = "used for something else"
EMPTY, OWN_TEAM, TAKEN_BEFORE = "empty", "own team", "taken before"

ADD_AGAIN = 120  # seconds in which a leader can finish adding a tag that was pulled away (F7)


class CardRefused(CardError):
    """Nothing on the card has changed."""

    def __init__(self, reason, text):
        super().__init__(text)
        self.reason = reason


# --- reading ------------------------------------------------------------------------------------


@dataclass(frozen=True)
class Look:
    """What anyone can see, without a key. It is information, not proof (C2)."""
    team: int  # 0 = no team yet (C13)
    carries: bool


def look(card):
    """None if it is not a game card."""
    if ntag21x.is_tag(card):
        team = _tag_team(card)
        return None if team is None else Look(team, ntag21x.pages(card, ntag21x.MARKER, 1)[0] == core.TOKEN_SIZE)
    if core.key_versions(card) != [core.ONBOARDED] * 5:
        return None
    form, team, status = core.read_status(card)
    if form != core.STATUS_FORMAT or status not in core.STATUS_WORDS:
        return None
    return Look(team, status == core.CARD_CARRIES)


def _tag_team(card):
    """The team, 0 for a game card without one, or None if it is not a game card."""
    page = ntag21x.pages(card, ntag21x.GAME, 1)
    return page[3] if page[:3] == MARK else None


def _made_by_game(card):
    """Also a tag of another version, and a copy."""
    return ntag21x.pages(card, ntag21x.GAME, 1)[:2] == MARK[:2]


def _record(contents):
    record = contents[1:1 + contents[0]]
    if len(record) not in (0, core.TOKEN_SIZE, core.RECEIPT_SIZE):
        raise CardRefused(UNKNOWN, "the card holds something unknown; it is left alone")
    return record


def _what(record, uid, team_keys):
    """team_keys: public keys by team. A token of an earlier game is INVALID, because every game has new keys."""
    if not record:
        return ""
    if len(record) == core.RECEIPT_SIZE:
        return RECEIPT
    token = c.Token.read(record, team_keys)
    return INVALID if token is None else TOKEN if token.uid == uid else COPY


def _need_game_card(card, tag):
    if _tag_team(card) is None if tag else core.key_versions(card) != [core.ONBOARDED] * 5:
        raise CardRefused(NOT_GAME, "this is not a game card")


def _is_receipt_for(record, token):
    """Same team, number and card. Not whether the receipt is real: only the Game Master has the keys of the flags."""
    if len(record) != core.RECEIPT_SIZE:
        return False
    _, _, _, team, number, _, uid = core.RECEIPT_FIELDS.unpack(record[:core.RECEIPT_FIELDS.size])
    return bytes([team]) + number.to_bytes(4) + uid == token[1:6] + token[10:17]


def _restored(card, tag, token):
    """This is no game card any more, and the token is certainly not on it."""
    if not tag:
        return core.ONBOARDED not in core.key_versions(card)
    marker, *_ = ntag21x.pages(card, ntag21x.MARKER, 1)
    return marker != len(token) or ntag21x.pages(card, ntag21x.MARKER + 1, 23)[:len(token)] != token


def _open(card, tag, token_file_key):
    """(what is on the card, key 3 or None)"""
    if tag:
        return _record(ntag21x.read_record(card)), None
    key = card_key(token_file_key, card.uid, 3)
    return _record(_read_file(card, key)), key


def _read_file(card, key):
    _login(card, 3, key)
    return card.read(core.FILE_NO, core.FILE_SIZE)


def _login(card, key_no, key):
    card.select()
    try:
        card.login(key_no, key)
    except CardError as exc:
        if KEY_NOT_ACCEPTED not in str(exc):
            raise
        raise CardRefused(OTHER_GAME, "the card refused our key; it belongs to another game") from None  # never repeated (C10)


def _write_file(card, contents):
    """Only when logged in with key 3."""
    card.write(core.FILE_NO, contents)
    if card.read(core.FILE_NO, core.FILE_SIZE) != contents:
        raise CardError("the card did not store what was written")


def _write_status(card, key, status):
    if core.read_status(card) == tuple(status):
        return
    _login(card, 3, key)
    card.write(core.STATUS_FILE, bytes(status), core.STATUS_OFFSET)
    if core.read_status(card) != tuple(status):
        raise CardError("the public status could not be read back")


def file_key(card_master_key):
    return _cmac(card_master_key, FILE_KEY_LABEL)


def card_key(base, uid, key_no):
    """base: the token file key for key 3, and the card master key for the others."""
    return _cmac(base, b"\x01" + uid + bytes([key_no]))


# --- Game Master --------------------------------------------------------------------------------


class CardStock:
    """The card master key, and what was on every card before the game. Without this file no card can be changed or restored.
    (Of the token file of an NTAG424 only that it was empty: it gets its factory contents back.)

    team_keys: public keys of the teams in the game that is being played or set up; {} says that there is no game. They
    show whether a token on a card is worth something.
    """

    @classmethod
    def create(cls, path):
        Store(path).create({"card_master_key": os.urandom(16).hex(), "cards": {}})
        return cls(path)

    def __init__(self, path):
        self.store = Store(path)
        if self.store.state is None:
            raise RuleError("there are no cards in this file")

    @property
    def key(self):
        """For GameMaster.create: the game must have the key of its cards."""
        return bytes.fromhex(self.store.state["card_master_key"])

    def count(self):
        """Cards that still have to be restored before this file may go."""
        return len(self.store.state["cards"])

    def lost(self, uid):
        """The Game Master decides that this card never comes back. If it does, only an NTAG21x can still be cleared."""
        with self.store.change() as state:
            if state["cards"].pop(uid.hex(), None) is None:
                raise RuleError("this card is not in the list")

    def _saved(self, card):
        return self.store.state["cards"].get(card.uid.hex())

    def _save(self, card, original):
        with self.store.change() as state:
            state["cards"][card.uid.hex()] = original

    def _forget(self, card):
        with self.store.change() as state:
            state["cards"].pop(card.uid.hex(), None)

    def _key(self, card, key_no, version):
        """The key that is active according to the card's own version number."""
        if version != core.ONBOARDED:
            return core.FACTORY_KEY
        return card_key(file_key(self.key) if key_no == 3 else self.key, card.uid, key_no)

    # --- preparing

    def prepare(self, card, link, team_keys, confirmed=False):
        """C13. Afterwards the card is empty, without a team, and has this link. Safe to repeat.

        A card with a real token only gets the link: its token and team stay (L1). Returns whether that was so.
        confirmed: go on with a tag that was used for something else (CHANGED). What is on it now becomes the backup.
        """
        link = found.check(link)
        return self._prepare_tag(card, link, team_keys, confirmed) if ntag21x.is_tag(card) else self._prepare_card(card, link, team_keys)

    @staticmethod
    def _used_since(card, saved):
        """Whether a tag that we know holds something that is not ours and not from the backup. Then it was used for something else, after
        its preparing broke off, or after it was restored and only the last step failed.
        """
        now, before = ntag21x.pages(card, ntag21x.FIRST, ntag21x.COUNT), bytes.fromhex(saved["pages"])
        page = lambda data, number: data[4 * (number - ntag21x.FIRST):][:4]  # noqa: E731
        game = page(now, ntag21x.GAME)
        if game[:3] == MARK:
            return False
        links = [found.for_ntag21x(link) for link in saved["links"]]
        for number in range(ntag21x.FIRST, ntag21x.FIRST + ntag21x.COUNT):
            if number >= ntag21x.BODY and game == bytes(4):
                break  # a leader was adding the tag: an old token can still be there
            ours = [page(before, number), bytes(4)]
            if number < ntag21x.GAME:
                ours += [ntag21x.NO_MESSAGE] * (number == ntag21x.MESSAGE) + [page(link, number) for link in links]
            if page(now, number) not in ours:
                return True
        return False

    def _prepare_tag(self, card, link, team_keys, confirmed):
        ntag21x.check_usable(card)
        saved = self._saved(card)
        if saved and self._used_since(card, saved):
            if not confirmed:
                raise CardRefused(CHANGED, "this tag was used for something else since we last saw it")
            self._forget(card)
        if self._saved(card) is None:
            if _made_by_game(card):
                raise CardRefused(IS_COPY, "this tag is a copy, or from another Game Master; restore it first")
            self._save(card, {"pages": ntag21x.pages(card, ntag21x.FIRST, ntag21x.COUNT).hex(), "links": [link]})
        elif link not in saved["links"]:
            self._save(card, {**saved, "links": [*saved["links"], link]})
        if _tag_team(card) is not None:
            record = _record(ntag21x.read_record(card))
            if self._keeps_token(record, card.uid, team_keys):
                ntag21x.write_link(card, link)
                return True
        ntag21x._write(card, ntag21x.MARKER, ntag21x.NO_TOKEN)
        ntag21x.write_link(card, link)
        ntag21x._write(card, ntag21x.GAME, MARK + b"\0")  # last: until then a new tag is not a game card
        return False

    def _prepare_card(self, card, link, team_keys):
        """All five keys are replaced, because key 2 can read the token file too. The main key goes last (C11)."""
        versions = core.key_versions(card)
        # The settings change first and are put back last. So with factory keys and settings, all that is on the card is from its owner,
        # maybe newer than our backup.
        untouched = core.ONBOARDED not in versions and core.status_settings(card) == core.FACTORY_SETTINGS
        if self._saved(card) is None or untouched:
            if core.ONBOARDED in versions:
                raise CardRefused(OTHER_GAME, "this card has keys that we don't know; it belongs to another Game Master")
            if core.status_settings(card) != core.FACTORY_SETTINGS:
                raise CardRefused(UNKNOWN, "the public file of this card has unexpected settings; it is left alone")
            if _read_file(card, core.FACTORY_KEY)[0]:
                raise CardRefused(NOT_EMPTY, "the token file of this card is not empty; it is left alone")
            status = bytes(core.read_status(card))
            message = card.read_public(core.STATUS_FILE, 0, found.SIZE + 1)
            self._save(card, {"versions": versions, "status": status.hex(), "message": message.hex()})
        key_3 = self._key(card, 3, versions[3])
        contents = _read_file(card, key_3)
        if versions != [core.ONBOARDED] * 5:
            if contents[0]:
                raise CardRefused(NOT_EMPTY, "the token file of this card is not empty; it is left alone")
        elif self._keeps_token(_record(contents), card.uid, team_keys):
            _write_status(card, key_3, (core.STATUS_FORMAT, core.read_status(card)[1], core.CARD_CARRIES))  # C9
            self._write_message(card, key_3, found.for_ntag424(link))
            return True
        if contents != core.EMPTY:
            _write_file(card, core.EMPTY)
        self._change_settings(card, core.GAME_SETTINGS)
        _write_status(card, key_3, (core.STATUS_FORMAT, 0, core.CARD_EMPTY))
        self._write_message(card, key_3, found.for_ntag424(link))
        for key_no in (1, 2, 3, 4, 0):
            if versions[key_no] != core.ONBOARDED:
                self._change_key(card, key_no, core.FACTORY_KEY, self._key(card, key_no, core.ONBOARDED), core.ONBOARDED)
        if _read_file(card, self._key(card, 3, core.ONBOARDED)) != core.EMPTY:
            raise CardError("the token file is not empty after preparing")
        return False

    @staticmethod
    def _keeps_token(record, uid, team_keys):
        what = _what(record, uid, team_keys)
        if what == COPY:
            raise CardRefused(IS_COPY, "this card is a copy; restore it first")
        return what == TOKEN

    def _change_key(self, card, key_no, old, new, version):
        _login(card, 0, self._key(card, 0, core.key_versions(card)[0]))
        card.change_key(key_no, old, new, version)
        if core.key_versions(card)[key_no] != version:
            raise CardError(f"key {key_no} was not changed")

    def _change_settings(self, card, wanted):
        """Who may write the public file."""
        if core.status_settings(card) == wanted:
            return
        _login(card, 0, self._key(card, 0, core.key_versions(card)[0]))
        card._secure(0x5F, bytes([core.STATUS_FILE]), wanted)
        if core.status_settings(card) != wanted:
            raise CardError("the settings of the public file were not changed")

    @staticmethod
    def _write_message(card, key_3, data):
        """The length goes last, so that a card that is pulled away has no link rather than half a link (L1)."""
        card.select()
        if card.read_public(core.STATUS_FILE, 0, len(data)) == data:
            return
        _login(card, 3, key_3)
        card.write(core.STATUS_FILE, bytes(2))
        card.write(core.STATUS_FILE, data[2:], 2)
        card.write(core.STATUS_FILE, data[:2])
        card.select()
        if card.read_public(core.STATUS_FILE, 0, len(data)) != data:
            raise CardError("the link could not be read back")

    # --- restoring

    def restore(self, card, team_keys, confirmed=False):
        """C5, G60. Puts back what was on the card before the game. Safe to repeat. A real token asks first, and so does
        a tag that was used for something else.

        Returns whether the card carried a copied token, or is a tag that we never prepared.
        """
        return (self._restore_tag if ntag21x.is_tag(card) else self._restore_card)(card, team_keys, confirmed)

    @staticmethod
    def _ask(contents, uid, team_keys, confirmed):
        """Unknown contents are no reason to refuse: restoring is how to get rid of them. Returns whether it is a copy."""
        what = _what(contents[1:1 + contents[0]], uid, team_keys) if contents[0] == core.TOKEN_SIZE else ""
        if what == TOKEN and not confirmed:
            raise CardRefused(REAL_TOKEN, "this card has a real token")
        return what == COPY

    def _restore_tag(self, card, team_keys, confirmed):
        saved = self._saved(card)
        if saved is None and not _made_by_game(card):
            raise CardRefused(NOT_GAME, "this tag has nothing of the game on it")
        if saved and not confirmed and self._used_since(card, saved):
            raise CardRefused(CHANGED, "this tag was used for something else since we last saw it")
        copied = saved is None
        if _tag_team(card) is not None:
            copied |= self._ask(ntag21x.read_record(card), card.uid, team_keys, confirmed)
        if saved is None:
            ntag21x.check_usable(card)
            ntag21x.clear(card)
        else:
            ntag21x.restore(card, bytes.fromhex(saved["pages"]))
            self._forget(card)
        return copied

    def _restore_card(self, card, team_keys, confirmed):
        """The main key goes first (C11): the other keys can then still be found from their versions."""
        saved, versions = self._saved(card), core.key_versions(card)
        if saved is None:
            if core.ONBOARDED in versions:
                raise CardRefused(OTHER_GAME, "this card was not prepared by this Game Master")
            raise CardRefused(NOT_GAME, "this card has nothing of the game on it")
        key_3 = self._key(card, 3, versions[3])
        contents = _read_file(card, key_3)
        copied = self._ask(contents, card.uid, team_keys, confirmed)
        if contents != core.FACTORY_CONTENTS and (core.ONBOARDED in versions or not contents[0]):  # else it is from its owner
            _write_file(card, core.FACTORY_CONTENTS)
        if core.status_settings(card) != core.FACTORY_SETTINGS:
            self._write_message(card, key_3, bytes.fromhex(saved["message"]))
            _write_status(card, key_3, bytes.fromhex(saved["status"]))
            self._change_settings(card, core.FACTORY_SETTINGS)
        for key_no in (0, 4, 3, 2, 1):
            if versions[key_no] == core.ONBOARDED:
                self._change_key(card, key_no, self._key(card, key_no, core.ONBOARDED), core.FACTORY_KEY, saved["versions"][key_no])
        for key_no in range(5):
            _login(card, key_no, core.FACTORY_KEY)
        self._forget(card)
        return copied


# --- leader of a hunted team ----------------------------------------------------------------------


class TeamCards:
    """Adds cards to the leader's team, and loads tokens onto them. Everything is stored in the leader's own file."""

    def __init__(self, leader):
        self.store, self.joined = leader.store, leader.joined
        self.team_keys = dict(enumerate(self.joined.team_keys, 1))

    def count(self):
        return len(self.store.state["cards"])

    def issued(self):
        """Tokens made, also one that is still waiting for its card to come back."""
        return self.store.state["issued"]

    def left(self):
        """None without a limit."""
        return self.joined.limit - self.issued() if self.joined.limit else None

    def add(self, card, now, confirmed=False):
        """C14, F7. Returns False if the card had been counted before."""
        self._not_over(now)
        uid, tag = card.uid.hex(), ntag21x.is_tag(card)
        adding = self.store.state["adding"].get(uid)
        if adding and not 0 <= now - adding["at"] <= ADD_AGAIN:
            adding = None  # since then it can have been restored, and a blank tag has zeros on page 15 too
        message = ntag21x.pages(card, ntag21x.MESSAGE, ntag21x.MESSAGE_PAGES).hex() if tag else ""
        broken_off = tag and adding and ntag21x.pages(card, ntag21x.GAME, 1) == bytes(4) and message == adding["message"]
        team = adding["team"] if broken_off else self._team_of(card, tag)
        record, key = self._contents(card, tag)
        if record and _what(record, card.uid, self.team_keys) != RECEIPT:
            self._refuse_token(record, card.uid)
        if team != self.joined.team or broken_off:
            if team and not broken_off and not confirmed:
                raise CardRefused(OTHER_TEAM, f"this card is of team {team}")
            with self.store.change() as state:
                state["adding"][uid] = {"team": team, "at": now, "message": message}
            if tag:
                ntag21x._write(card, ntag21x.GAME, MARK + bytes([self.joined.team]))
        if not tag:  # also when only the status is out of date (C9)
            _write_status(card, key, (core.STATUS_FORMAT, self.joined.team, core.CARD_EMPTY))
        with self.store.change() as state:
            return self._count_card(state, uid)

    def load(self, card, now, early=False):
        """C6, C8, C15 and G51. Makes one token and writes it.

        T6: after an error, a token that did reach the card is finished. If the card is empty it gets a new one: the first may have been
        on it and taken since, and would be worth nothing the second time.
        """
        self._not_over(now)
        if now < self.joined.start and not early:
            raise CardRefused(NOT_STARTED, "the game hasn't started yet")
        uid, tag = card.uid.hex(), ntag21x.is_tag(card)
        team = self._team_of(card, tag)
        if team != self.joined.team:
            raise CardRefused(OTHER_TEAM if team else NO_TEAM, "this card is not from your team")
        record, key = self._contents(card, tag)
        token = bytes.fromhex(self.store.state["loading"].get(uid, ""))
        if record and record != token:
            if _what(record, card.uid, self.team_keys) != RECEIPT:
                self._refuse_token(record, card.uid)
            with self.store.change() as state:  # R2: before the token replaces it
                state["receipts"][record.hex()] = now
        if record != token or not token:
            token = self._new_token(card.uid, now)
            if tag:
                ntag21x.write_token(card, token)
            else:
                _login(card, 3, key)
                _write_file(card, (bytes([len(token)]) + token).ljust(core.FILE_SIZE, b"\0"))
        if not tag:  # on a tag the length is the public status too
            _write_status(card, key, (core.STATUS_FORMAT, team, core.CARD_CARRIES))
        with self.store.change() as state:
            del state["loading"][uid]
            self._count_card(state, uid)  # a card that an earlier leader of this team added
        return token

    def _new_token(self, uid, now):
        """Its number is stored before the card changes, so it is never used twice."""
        with self.store.change() as state:
            if self.joined.limit and state["issued"] >= self.joined.limit:
                raise CardRefused(LIMIT, "all tokens have been handed out")
            state["issued"] += 1
            token = c.make_token(self.joined.private_key(), self.joined.join_key, self.joined.team, self.joined.leader, state["issued"],
                                 now, uid)
            state["loading"][uid.hex()] = token.hex()
        return token

    def _not_over(self, now):
        if now >= self.joined.end:
            raise CardRefused(OVER, "the game is over")

    @staticmethod
    def _team_of(card, tag):
        _need_game_card(card, tag)
        if tag:
            return _tag_team(card)
        form, team, _ = core.read_status(card)
        if form != core.STATUS_FORMAT:
            raise CardRefused(UNKNOWN, "the public status of this card is unknown")
        return team

    def _contents(self, card, tag):
        return _open(card, tag, self.joined.file_key)

    def _refuse_token(self, record, uid):
        what = _what(record, uid, self.team_keys)
        if what == COPY:
            raise CardRefused(IS_COPY, "this token was copied from another card; take the card to the Game Master")
        if what == INVALID:
            raise CardRefused(NOT_VALID, "the token on this card is not valid")
        raise CardRefused(HAS_TOKEN, "this card already has a token")

    @staticmethod
    def _count_card(state, uid):
        new = uid not in state["cards"]
        if new:
            state["cards"].append(uid)
        state["adding"].pop(uid, None)
        return new


# --- hunters and receivers ------------------------------------------------------------------------


@dataclass(frozen=True)
class Taken:
    token: c.Token
    again: bool  # the card carries another token now: tap it once more (C18)


class Taker:
    """Takes tokens off cards. A hunter takes those of all other teams, and a receiver those of the own team (G54)."""

    def __init__(self, store, team, start, end, file_key, team_keys, keep, limit=0):
        """team_keys: public keys of the teams whose tokens this phone may take. keep(state, token): add a token to the state.
        limit: on the number of a token (T12); 0 if there is none, or if this phone doesn't know it."""
        self.store, self.team, self.start, self.end = store, team, start, end
        self.file_key, self.team_keys, self.keep, self.limit = file_key, team_keys, keep, limit

    @classmethod
    def for_player(cls, player):
        code = player.code
        return cls(player.store, code.team, code.start, code.end, code.file_key, code.team_keys,
                   lambda state, token: state["tokens"].setdefault(token.hex(), False))

    @classmethod
    def for_leader(cls, leader, phone):
        """G39: a leader of hunters who also hunts. phone: the leader's own public phone key."""
        joined = leader.joined
        keys = {team: key for team, key in enumerate(joined.team_keys, 1) if team != joined.team}
        return cls(leader.store, joined.team, joined.start, joined.end, joined.file_key, keys,
                   lambda state, token: leader.keep(state, token, phone), joined.limit)

    def half_taken(self):
        """UIDs of cards that must come back (G58)."""
        return [bytes.fromhex(uid) for uid in self.store.state["taking"]]

    def take(self, card, now):
        """C7. Returns what was Taken; .token.team is whose it was. If the connection breaks, the same card must come back.

        If a token was half taken and is no longer on the card, it counts as taken by this phone (C18). That is all that this tap does.
        """
        tag, uid = ntag21x.is_tag(card), card.uid.hex()
        half = bytes.fromhex(self.store.state["taking"].get(uid, ""))
        try:
            _need_game_card(card, tag)
            status = None if tag else core.read_status(card)  # before the login
            record, key = _open(card, tag, self.file_key)
        except CardRefused as exc:
            if half and (exc.reason == UNKNOWN or exc.reason == NOT_GAME and _restored(card, tag, half)):
                return self._finish(uid, half)
            raise
        carries = len(record) == core.TOKEN_SIZE
        if half and record != half:
            if _is_receipt_for(record, half):  # a flag took it, and will hand it in
                self._drop(uid)
            else:
                taken = self._finish(uid, half, again=carries)
                if not carries:
                    self._correct_status(card, key, status)
                return taken
        if not carries:
            self._correct_status(card, key, status)
            raise CardRefused(EMPTY, "this card is empty")
        if now < self.start:
            raise CardRefused(NOT_STARTED, "the game hasn't started yet")
        if now >= self.end:
            if half:  # it is still on the card, so there is nothing left to finish
                self._drop(uid)
            raise CardRefused(OVER, "the game is over")
        token = self._check(record, card.uid)
        with self.store.change() as state:  # before the card changes
            state["taking"][uid] = record.hex()
        if tag:
            ntag21x._write(card, ntag21x.MARKER, ntag21x.NO_TOKEN)  # F3: only this page
        else:
            _login(card, 3, key)
            _write_file(card, core.EMPTY)
        self._store(uid, record)
        self._correct_status(card, key, status)
        return Taken(token, False)

    def _check(self, record, uid):
        """T7."""
        what = _what(record, uid, self.team_keys)
        if what == COPY:
            raise CardRefused(IS_COPY, "this token was copied from another card; take the card to the Game Master")
        if what == INVALID:
            version, team = record[:2]
            own, receiver = team == self.team, self.team in self.team_keys
            if version == c.TOKEN_VERSION and team not in self.team_keys and (own or receiver and 1 <= team <= c.MAX_TEAMS):
                raise CardRefused(OWN_TEAM if own else OTHER_TEAM, "this card is from your own team" if own else
                                  "this card is not from your team")
            raise CardRefused(NOT_VALID, "the token on this card is not valid")
        if record.hex() in self.store.state["tokens"]:  # T13: all bytes, not only the number
            raise CardRefused(TAKEN_BEFORE, "this token was taken before")
        token = c.Token.read(record, self.team_keys)
        if self.limit and token.counter > self.limit:
            raise CardRefused(NOT_VALID, "the number of this token is above the limit")
        return token

    def _finish(self, uid, half, again=False):
        """C18."""
        self._store(uid, half)
        return Taken(c.Token.read(half, self.team_keys), again)

    def _drop(self, uid):
        with self.store.change() as state:
            del state["taking"][uid]

    def _store(self, uid, record):
        """In one step, so that the token is never in neither place."""
        with self.store.change() as state:
            self.keep(state, record)
            del state["taking"][uid]

    @staticmethod
    def _correct_status(card, key, status):
        """C9: if this fails nothing is wrong, because the token is in already."""
        if status is None or status[0] != core.STATUS_FORMAT:
            return
        try:
            _write_status(card, key, (core.STATUS_FORMAT, status[1], core.CARD_EMPTY))
        except (CardError, SmartcardException):
            pass
