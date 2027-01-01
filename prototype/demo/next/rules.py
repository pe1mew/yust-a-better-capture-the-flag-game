"""Who may do what in the next version: joining, handing in, counting and replacing a leader; see CONTRACT.md, sections 2, 5 and 6.

Two sides receive messages: the Game Master, and the leader of a hunters' team. Both save everything before the sender gets an answer.
No Bluetooth, screens or cards. The time is always given by the caller, in Unix seconds.
"""
import copy
import fcntl
import json
import os
import threading
from contextlib import contextmanager
from dataclasses import dataclass
from pathlib import Path

import codes as c  # first: it makes the demo's modules findable
import exchange as x

from cryptography.hazmat.primitives.asymmetric import ec

from ntag424 import _cmac

LAST_LEADER = 0xFF
MAX_LIMIT = 0xFFFF


class RuleError(Exception):
    """Something that the game does not allow, for the person who asked for it."""


def new_key():
    return f"{ec.generate_private_key(ec.SECP256R1()).private_numbers().private_value:064x}"


def load_key(text):
    return ec.derive_private_key(int(text, 16), ec.SECP256R1())


class Store:
    """The state, in one file. A change is saved and read back before it counts; if that fails, nothing has changed.

    Only the very last step is different: if the folder can't be written to the disk, there is an error but the change stands. Repeating is
    safe. After create() or Leader.join() that means: open the file.

    A game is open once. If something else changed the file, saving is refused, so that no change of the other is lost.
    """

    def __init__(self, path):
        self.path = Path(path)
        self._text = self._on_disk()
        self.state = None if self._text is None else json.loads(self._text)
        self._lock = threading.RLock()  # several phones can hand in at once

    def _on_disk(self):
        return self.path.read_text() if self.path.exists() else None

    @contextmanager
    def change(self):
        with self._lock:
            draft = copy.deepcopy(self.state)
            yield draft
            if draft != self.state:
                self.save(draft)

    @contextmanager
    def _alone(self):
        """No other program or Store replaces the file meanwhile."""
        handle = os.open(self.path.with_suffix(".lock"), os.O_WRONLY | os.O_CREAT, 0o600)
        try:
            fcntl.flock(handle, fcntl.LOCK_EX)
            yield
        finally:
            os.close(handle)

    def save(self, state):
        with self._alone():
            self._replace(state)

    def _replace(self, state):
        if self._on_disk() != self._text:
            raise OSError("the game is open somewhere else too; close it there and open it here again")
        text, temporary = json.dumps(state), self.path.with_suffix(".tmp")
        with open(os.open(temporary, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as handle:
            handle.write(text)
            handle.flush()
            os.fsync(handle.fileno())
        if json.loads(temporary.read_text()) != state:
            raise OSError("the file could not be read back")
        temporary.replace(self.path)
        self.state, self._text = state, text
        folder = os.open(self.path.parent, os.O_RDONLY)  # otherwise a power cut could still bring the old file back
        try:
            os.fsync(folder)
        finally:
            os.close(folder)

    def give_way(self, new, kept):
        """Another game, that is complete in the file new, comes in place of this one, in one step. This one is kept in the file kept, and
        can't save any more."""
        with self._lock, self._alone():
            if self._on_disk() != self._text:
                raise OSError("the game is open somewhere else too; close it there and open it here again")
            os.link(self.path, kept)
            os.replace(new, self.path)

    def create(self, state):
        with self._lock:
            if self.state is not None or self.path.exists():
                raise RuleError("there is already a game in this file")
            self.save(state)


def next_sequence(store):
    """The number of a new message. Stored before it is used."""
    with store.change() as state:
        state["sequence"] += 1
    return store.state["sequence"]


def in_batches(tokens):
    """For messages of at most 500 tokens. Without tokens there is one empty message."""
    return [tuple(tokens[i:i + x.MAX_TOKENS]) for i in range(0, len(tokens), x.MAX_TOKENS)] or [()]


@dataclass(frozen=True)
class Reply:
    parts: list  # to send back
    request: object = None  # what was asked, if it could be read
    problem: Exception | None = None  # why the message was refused
    statuses: tuple = ()  # of the tokens of a hand-in


class _Receiver:
    """What the Game Master and a leader have in common."""
    handlers = {}

    def __init__(self, path):
        self.store = Store(path)
        if self.store.state is None:
            raise RuleError("there is no game in this file")

    @property
    def state(self):
        return self.store.state

    def message_key(self):
        """Others encrypt for this key."""
        return load_key(self.state["message_key"])

    def receive(self, data, now):
        """Act on a whole message. Never raises because of what a phone sent."""
        try:
            message = x.Incoming(self.message_key(), data)
        except x.MessageError as exc:
            return Reply([x.UNREADABLE], problem=exc)
        request, statuses = None, ()
        try:
            request = x.read_content(message.content)
            handler = self.handlers.get(type(request))
            if handler is None:
                raise x.MessageError("this message is not for this phone")
            answer = handler(self, message, request, now)
            if isinstance(request, (x.HandIn, x.LeaderHandIn)):
                statuses, answer = tuple(answer), x.results_answer(message.content[0], request.tokens, answer)
        except Exception as exc:  # also a full disk: the phone must hear that nothing was accepted
            reason = exc.reason if isinstance(exc, x.MessageError) else x.RECEIVER_PROBLEM
            return Reply(x.parts(message.seal_refusal(reason)), request, exc)
        return Reply(x.parts(message.seal_answer(answer)), request, None, statuses)


def _need_signature(message, phone):
    if not message.signed_by(phone):
        raise x.MessageError("the message is not signed by that phone", x.NOT_SIGNED)


def _refuse_sender(text):
    raise x.MessageError(text, x.NOT_ALLOWED)


def _serial(token):
    return f"{token.team}-{token.leader}-{token.counter}"


# --- Game Master --------------------------------------------------------------------------------

@dataclass(frozen=True)
class Place:
    place: int  # teams with the same number share a place
    team: int
    tokens: int


@dataclass(frozen=True)
class Result:
    delivered: int
    captured: int
    hunted: list  # of Place, the best team first
    hunters: list
    unplaced: list  # teams without tokens whose kind is unknown
    missing: list  # teams that have not handed in everything


class GameMaster(_Receiver):
    """Makes the keys, lets leaders join, and counts."""

    @classmethod
    def create(cls, path, animals, start, end, limit=0, link="", *, card_master_key, kinds=()):
        """A new game. animals: one for each team, from team 1. limit: tokens per leader, 0 = none.
        kinds: for each team x.HUNTED, x.HUNTERS, or None if its leader decides; empty is None for all (D4).

        card_master_key: that of the cards (CardStock.key in cards.py). All other keys are new for every game."""
        try:
            c.check_teams(1, animals)
            c.check_period(start, end)
            c.link_bytes(link)
        except c.CodeError as exc:
            raise RuleError(str(exc)) from None
        if not 0 <= limit <= MAX_LIMIT:
            raise RuleError("the limit is not possible")
        kinds = list(kinds) or [None] * len(animals)
        if len(kinds) != len(animals) or not set(kinds) <= {None, x.HUNTED, x.HUNTERS}:
            raise RuleError("the kinds of team are not possible")
        teams = {str(team): {"key": new_key(), "kind": kind, "set": kind, "told": False, "leaders": [cls._new_leader()], "receivers": {}, "ever": [],
                             "told_after_captured": False, "closed": False}
                 for team, kind in enumerate(kinds, 1)}
        Store(path).create({"card_master_key": card_master_key.hex(), "message_key": new_key(),
                            "animals": list(animals), "start": start, "end": end, "limit": limit, "link": link,
                            "teams": teams, "tokens": {}})
        return cls(path)

    @staticmethod
    def _new_leader():
        """The place in the list is the leader number. replaced: when, or None. done: None = nothing handed in, False = not everything."""
        return {"invite": os.urandom(x.INVITE_SIZE).hex(), "join_key": os.urandom(c.JOIN_KEY_SIZE).hex(), "phone": None, "replaced": None,
                "done": None, "sequence": -1}

    def token_file_key(self):
        """Made from the card master key in the same way as in the demo."""
        return _cmac(bytes.fromhex(self.state["card_master_key"]), b"ctfdemo-token-file")

    def team_keys(self):
        return {int(team): x.public_bytes(load_key(entry["key"])) for team, entry in self.state["teams"].items()}

    def _team(self, team, state=None):
        entry = (state or self.state)["teams"].get(str(team))
        if entry is None:
            raise RuleError("this team does not take part")
        return entry

    # --- leaders

    def leader_code(self, team, now):
        """For the leader who has not joined yet. The invite stays the same while the time in the code is refreshed."""
        entry = self._team(team)
        leader = entry["leaders"][-1]
        if leader["phone"]:
            raise RuleError("this team has a leader; replace that one first")
        return c.LeaderCode(now, team, bytes.fromhex(leader["invite"]), x.public_bytes(self.message_key()), entry["kind"] or 0)

    def set_kind(self, team):
        """What the Game Master chose for this team, if its leader told something else; otherwise None."""
        entry = self._team(team)
        chosen = entry.get("set")  # a game of before 1 January 2027 doesn't have it
        return chosen if chosen and chosen != entry["kind"] else None

    @staticmethod
    def _told(entry):
        """Whether a leader's phone told the kind, and not only the Game Master chose it. Games of before 1 January 2027 have no choice."""
        return entry.get("told", "set" not in entry)

    def not_confirmed(self, team):
        """There is a leader, but only the Game Master's choice is known."""
        entry = self._team(team)
        return bool(entry["kind"] and entry["leaders"][-1]["phone"] and not self._told(entry))

    def replace_leader(self, team, now):
        """N1, N2. If nobody has joined yet, only the invite is new: that leader number was never given out."""
        with self.store.change() as state:
            entry = self._team(team, state)
            leaders, entry["closed"] = entry["leaders"], False
            if leaders[-1]["phone"] is None:
                leaders[-1] = self._new_leader()
            elif len(leaders) > LAST_LEADER:
                raise RuleError("this team has had too many leaders")
            else:
                leaders[-1]["replaced"] = now
                leaders.append(self._new_leader())

    def _join(self, message, request, now):
        _need_signature(message, request.phone)
        with self.store.change() as state:
            for team, entry in state["teams"].items():
                leader = entry["leaders"][-1]  # the invite of a replaced leader is not valid any more
                if leader["invite"] == request.invite.hex() and leader["phone"] in (None, request.phone.hex()):
                    leader["phone"] = request.phone.hex()
                    joined = self._joined(int(team), entry)
                    break
            else:
                return x.NOT_JOINED
        return joined.to_bytes()

    def _joined(self, team, entry):
        state = self.state
        return x.Joined(team, len(entry["leaders"]) - 1, state["limit"], state["start"], state["end"], self.token_file_key(),
                        bytes.fromhex(entry["leaders"][-1]["join_key"]), bytes.fromhex(entry["key"]), tuple(state["animals"]),
                        tuple(self.team_keys().values()), state["link"])

    def _current_leader(self, state, message, request):
        """The entry of the team, if the message is from its leader of this moment."""
        entry = state["teams"].get(str(request.team))
        if entry is None or request.leader != len(entry["leaders"]) - 1 or entry["leaders"][-1]["phone"] is None:
            _refuse_sender("this is not the leader of the team")
        _need_signature(message, bytes.fromhex(entry["leaders"][-1]["phone"]))
        return entry

    @staticmethod
    def _is_new(phone, request):
        """False for an old message that someone sends again. Its tokens are still counted, which changes nothing."""
        new = request.sequence > phone["sequence"]
        phone["sequence"] = max(phone["sequence"], request.sequence)
        return new

    def _progress(self, entry, phone, request):
        """Whether this phone has now handed in everything."""
        if self._is_new(phone, request):
            phone["done"] = not request.more
            entry["closed"] = entry["closed"] and not request.more

    def _team_kind(self, message, request, now):
        with self.store.change() as state:
            entry = self._current_leader(state, message, request)
            if self._is_new(entry["leaders"][-1], request):
                entry["kind"], entry["told"], entry["told_after_captured"] = request.kind, True, "captured" in entry["ever"]
        return x.KIND_STORED

    # --- counting

    def _need_pass(self, state, entry):
        """N4: a pass that a replaced leader made before being replaced stays valid. Clocks may differ."""
        leaders = state["teams"].get(str(entry.team), {"leaders": []})["leaders"]
        if entry.role != c.RECEIVER or entry.leader >= len(leaders):
            _refuse_sender("this pass is not valid here")
        leader = leaders[entry.leader]
        if leader["phone"] is None or not entry.valid(bytes.fromhex(leader["join_key"])):
            _refuse_sender("this pass is not valid here")
        if leader["replaced"] is not None and entry.made > leader["replaced"] + c.CLOCK_DIFFERENCE:
            _refuse_sender("the leader had been replaced when this pass was made")

    def _receiver_hands_in(self, message, request, now):
        _need_signature(message, request.phone)
        with self.store.change() as state:
            self._need_pass(state, request.entry)
            team = request.entry.team
            statuses = self._count(state, request.tokens, {team}, "delivered", team, request.phone.hex())
            entry = state["teams"][str(team)]
            self._progress(entry, entry["receivers"].setdefault(request.phone.hex(), {"done": None, "sequence": -1}), request)
        return statuses

    def _leader_hands_in(self, message, request, now):
        with self.store.change() as state:
            entry = self._current_leader(state, message, request)
            leader = entry["leaders"][-1]
            others = {int(team) for team in state["teams"]} - {request.team}
            statuses = self._count(state, request.tokens, others, "captured", request.team, leader["phone"])
            self._progress(entry, leader, request)
        return statuses

    def _count(self, state, tokens, teams, how, by, phone):
        """T5. Per token: the first phone that delivered it and the first that captured it. Captured beats delivered."""
        keys = {team: key for team, key in self.team_keys().items() if team in teams}
        statuses = []
        for data in tokens:
            token = c.Token.read(data, keys)
            known = token and state["tokens"].get(_serial(token), {}).get("token") == data.hex()  # accepted before: so it stays (H5)
            if token is None or not known and not self._leader_made(state, token):
                statuses.append(x.REFUSED)
                continue
            seen = state["tokens"].setdefault(_serial(token), {"token": data.hex()})
            ever = state["teams"][str(by)]["ever"]
            if how not in ever:
                ever.append(how)
            if how not in seen and not (how == "delivered" and "captured" in seen):
                seen[how] = {"by": by, "phone": phone}
            statuses.append(x.ACCEPTED if seen.get(how, {}).get("phone") == phone else x.ALREADY_ACCEPTED)
        return statuses

    @staticmethod
    def _leader_made(state, token):
        """T11 and T12."""
        if state["limit"] and token.counter > state["limit"]:
            return False
        leaders = state["teams"][str(token.team)]["leaders"]
        if token.leader >= len(leaders) or leaders[token.leader]["phone"] is None:
            return False
        if not token.made_with(bytes.fromhex(leaders[token.leader]["join_key"])):
            return False
        replaced = leaders[token.leader]["replaced"]
        return replaced is None or token.issued <= replaced + c.CLOCK_DIFFERENCE

    def handed_in(self, team):
        """H6. When in doubt it is False: the Game Master can close the team by hand."""
        entry = self._team(team)
        if entry["closed"]:
            return True
        leader, receivers = entry["leaders"][-1]["done"], [phone["done"] for phone in entry["receivers"].values()]
        if leader is False or False in receivers:
            return False  # a phone has started and not finished
        # Captured tokens say more than an older message that the team was hunted. The other way round, the leader must still come.
        # Only the Game Master's choice of hunted is not enough: the leader can have chosen otherwise, and still have tokens.
        hunted = "delivered" in entry["ever"] or entry["kind"] == x.HUNTED and self._told(entry) and (
            "captured" not in entry["ever"] or entry["told_after_captured"])
        hunts = entry["kind"] == x.HUNTERS or "captured" in entry["ever"] or leader is True and not hunted
        return (hunts or hunted) and (not hunts or leader is True) and (not hunted or True in receivers)

    def unfinished(self, team):
        """How many phones have started handing in for the team, and not finished."""
        entry = self._team(team)
        return [phone["done"] for phone in [entry["leaders"][-1], *entry["receivers"].values()]].count(False)

    def close(self, team):
        """H9. The Game Master decides that nothing more comes from this team, for example because a phone broke."""
        with self.store.change() as state:
            entry = self._team(team, state)
            entry["closed"] = True
            for phone in [entry["leaders"][-1], *entry["receivers"].values()]:
                phone["done"] = phone["done"] if phone["done"] is None else True

    def result(self):
        teams = [int(team) for team in self.state["teams"]]
        scores = {"delivered": dict.fromkeys(teams, 0), "captured": dict.fromkeys(teams, 0)}
        for seen in self.state["tokens"].values():
            how = "captured" if "captured" in seen else "delivered"
            scores[how][seen[how]["by"]] += 1
        delivered, captured = scores["delivered"], scores["captured"]
        # H8. What a team handed in says more than what its leader's phone told, or the Game Master chose; that can be missing or old. That includes tokens that
        # count for another team in the end.
        sides = {team: self._team(team)["ever"] or {x.HUNTED: ["delivered"], x.HUNTERS: ["captured"], None: []}[self._team(team)["kind"]]
                 for team in teams}
        hunted, hunters = ({team: scores[how][team] for team in teams if how in sides[team]} for how in ("delivered", "captured"))
        return Result(sum(delivered.values()), sum(captured.values()), self._ranking(hunted), self._ranking(hunters),
                      [team for team in teams if not sides[team]], [team for team in teams if not self.handed_in(team)])

    @staticmethod
    def _ranking(scores):
        """G48. After a shared place, the next numbers are skipped: 1, 1, 3."""
        return [Place(1 + sum(other > tokens for other in scores.values()), team, tokens)
                for team, tokens in sorted(scores.items(), key=lambda item: (-item[1], item[0]))]

    handlers = {x.JoinRequest: _join, x.TeamKind: _team_kind, x.HandIn: _receiver_hands_in, x.LeaderHandIn: _leader_hands_in}


# --- leader -------------------------------------------------------------------------------------

class Leader(_Receiver):
    """Shows the code for players. In a hunters' team, also collects the tokens of the hunters."""

    @classmethod
    def join(cls, path, joined, master_key, sequence=0, issued=0):
        """Store the Game Master's answer, with a new key for what the hunters hand in, in one step.

        If this phone was the same leader before: sequence is the last message number that it used, and issued the number of tokens
        that it made. Starting again from 0 would give out numbers twice (T1)."""
        Store(path).create({"joined": joined.to_bytes().hex(), "master_key": master_key.hex(), "message_key": new_key(),
                            "sequence": sequence, "tokens": {},
                            "issued": issued, "cards": [], "adding": {}, "loading": {}, "receipts": {}, "taking": {}})
        return cls(path)

    def __init__(self, path):
        super().__init__(path)
        self.joined = x.read_joined(bytes.fromhex(self.state["joined"]))
        self.master_key = bytes.fromhex(self.state["master_key"])

    def player_code(self, role, now):
        """J4: make a new one every 30 seconds."""
        joined = self.joined
        receiver = self.master_key if role == c.RECEIVER else x.public_bytes(self.message_key())
        taken = c.PlayerCode.teams_taken(role, joined.team, len(joined.animals))
        return c.PlayerCode(c.game_id(self.master_key), joined.start, joined.end,
                            c.Pass.make(joined.join_key, role, joined.team, joined.leader, now), joined.file_key, receiver,
                            joined.animals, {team: joined.team_keys[team - 1] for team in taken}, joined.link)

    def _hunter_hands_in(self, message, request, now):
        """H3."""
        _need_signature(message, request.phone)
        entry, joined = request.entry, self.joined
        if (entry.role, entry.team, entry.leader) != (c.HUNTER, joined.team, joined.leader) or not entry.valid(joined.join_key):
            _refuse_sender("this pass is not valid here")
        return self.add(request.tokens, request.phone)

    def add(self, tokens, phone):
        """Tokens of a hunter, or the leader's own (G39). Returns a status for each.

        A leader can't check the mark of a token (T11). So a false token must not take the place of the real one with the same number:
        here two tokens are the same only if all their bytes are.
        """
        keys = {team: key for team, key in enumerate(self.joined.team_keys, 1) if team != self.joined.team}
        limit, statuses = self.joined.limit, []
        with self.store.change() as state:
            for data in tokens:
                token = c.Token.read(data, keys)
                if token is None or limit and token.counter > limit:  # T12
                    statuses.append(x.REFUSED)
                    continue
                statuses.append(x.ACCEPTED if self.keep(state, data, phone)["phone"] == phone.hex() else x.ALREADY_ACCEPTED)
        return statuses

    @staticmethod
    def keep(state, data, phone):
        """Only for a token that was checked. Returns who brought it first."""
        _, team, leader = data[:3]
        serial = f"{team}-{leader}-{int.from_bytes(data[3:6])}"
        return state["tokens"].setdefault(data.hex(), {"serial": serial, "phone": phone.hex()})

    def score(self):
        return len({entry["serial"] for entry in self.state["tokens"].values()})

    def team_kind(self, kind):
        """D4. The message that tells the Game Master what kind of team this is."""
        return x.TeamKind(next_sequence(self.store), self.joined.team, self.joined.leader, kind)

    def hand_in(self):
        """Everything for the Game Master, in messages of at most 500 tokens. To try again, make them again (H5).

        Without tokens it is one empty message. Each is made, with its number, after the answer to the one before."""
        tokens = [bytes.fromhex(token) for token in self.state["tokens"]]
        batches = in_batches(tokens)
        for number, batch in enumerate(batches, 1):
            yield x.LeaderHandIn(number < len(batches), next_sequence(self.store), self.joined.team, self.joined.leader, batch)

    handlers = {x.HandIn: _hunter_hands_in}


class Player:
    """The phone of a hunter or a receiver: the code that it scanned, and the tokens that it took. cards.Taker takes them off cards.

    The app removes the file when T8 allows it, and not when a token was handed in.
    """

    @classmethod
    def join(cls, path, code, sequence=0):
        """code: a PlayerCode from read_code. sequence: the last number that this phone key used, if it was in this game before."""
        if not isinstance(code, c.PlayerCode):
            raise RuleError("this is the code for a leader")
        Store(path).create({"code": code.to_bytes().hex(), "sequence": sequence, "tokens": {}, "taking": {}})
        return cls(path)

    def __init__(self, path):
        self.store = Store(path)
        if self.store.state is None:
            raise RuleError("this phone has not joined")

    @property
    def code(self):
        return c.PlayerCode.read(bytes.fromhex(self.store.state["code"]))

    def scan(self, code, confirmed=False):
        """J8, H5: scan a code when already in a game. Keeps all tokens. confirmed: also if the leader seems to be replaced."""
        meaning = c.compare(self.code, code) if isinstance(code, c.PlayerCode) else c.OTHER
        if meaning == c.OTHER or meaning == c.OLD_LEADER and not confirmed:
            raise RuleError("this code is of another game, team or role" if meaning == c.OTHER else "this leader seems to be replaced")
        with self.store.change() as state:
            if code.hand_in_key != self.code.hand_in_key:  # a hunter with another leader; a receiver keeps the Game Master
                state["tokens"] = dict.fromkeys(state["tokens"], False)
            state["code"] = code.to_bytes().hex()
        return meaning

    def to_hand_in(self):
        return [bytes.fromhex(token) for token, handed_in in self.store.state["tokens"].items() if not handed_in]

    def hand_in(self, phone):
        """The messages for what has not been handed in. phone: the public phone key. Each is made after the answer to the one before."""
        code, batches = self.code, in_batches(self.to_hand_in())
        for number, batch in enumerate(batches, 1):
            if self.code.hand_in_key != code.hand_in_key:
                return  # another leader meanwhile: start again
            yield x.HandIn(number < len(batches), next_sequence(self.store), code.entry, phone, batch)

    def handed_in(self, tokens, hand_in_key):
        """After the answer, whatever the status. The tokens stay on the phone (T8).

        hand_in_key: of the code with which they were sent. An answer from a leader who was replaced meanwhile doesn't count (H5)."""
        with self.store.change() as state:
            if c.PlayerCode.read(bytes.fromhex(state["code"])).hand_in_key != hand_in_key:
                return
            for token in tokens:
                state["tokens"][token.hex()] = True
