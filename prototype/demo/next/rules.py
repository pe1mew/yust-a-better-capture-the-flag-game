"""Who may do what in the next version: joining, handing in, counting and replacing a leader; see CONTRACT.md, sections 2, 5 and 6.

Two sides receive messages: the Game Master, and the leader of a hunters' team. Both save everything before the sender gets an answer.
No Bluetooth, screens or cards. The time is always given by the caller, in Unix seconds.
"""
import copy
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
    """The state, in one file. A change is saved and read back before it counts; if that fails, nothing has changed."""

    def __init__(self, path):
        self.path = Path(path)
        self.state = json.loads(self.path.read_text()) if self.path.exists() else None
        self._lock = threading.RLock()  # several phones can hand in at once

    @contextmanager
    def change(self):
        with self._lock:
            draft = copy.deepcopy(self.state)
            yield draft
            if draft != self.state:
                self.save(draft)

    def save(self, state):
        temporary = self.path.with_suffix(".tmp")
        with open(os.open(temporary, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as handle:
            json.dump(state, handle)
            handle.flush()
            os.fsync(handle.fileno())
        if json.loads(temporary.read_text()) != state:
            raise OSError("the file could not be read back")
        temporary.replace(self.path)
        self.state = state

    def create(self, state):
        with self._lock:
            if self.state is not None or self.path.exists():
                raise RuleError("there is already a game in this file")
            self.save(state)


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
    missing: list  # teams that have not handed in everything


class GameMaster(_Receiver):
    """Makes the keys, lets leaders join, and counts."""

    @classmethod
    def create(cls, path, animals, start, end, limit=0, link=""):
        """A new game. animals: one for each team, from team 1. limit: tokens per leader, 0 = none."""
        try:
            c.check_teams(1, animals)
            c.check_period(start, end)
            c.link_bytes(link)
        except c.CodeError as exc:
            raise RuleError(str(exc)) from None
        if not 0 <= limit <= MAX_LIMIT:
            raise RuleError("the limit is not possible")
        teams = {str(team): {"key": new_key(), "kind": None, "leaders": [cls._new_leader()], "receivers": {}}
                 for team in range(1, len(animals) + 1)}
        Store(path).create({"card_master_key": os.urandom(16).hex(), "message_key": new_key(), "animals": list(animals), "start": start,
                            "end": end, "limit": limit, "link": link, "teams": teams, "tokens": {}})
        return cls(path)

    @staticmethod
    def _new_leader():
        """The place in the list is the leader number. replaced: when, or None."""
        return {"invite": os.urandom(x.INVITE_SIZE).hex(), "join_key": os.urandom(c.JOIN_KEY_SIZE).hex(), "phone": None, "replaced": None,
                "done": False}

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
        leader = self._team(team)["leaders"][-1]
        if leader["phone"]:
            raise RuleError("this team has a leader; replace that one first")
        return c.LeaderCode(now, team, bytes.fromhex(leader["invite"]), x.public_bytes(self.message_key()))

    def replace_leader(self, team, now):
        """N1, N2. If nobody has joined yet, only the invite is new: that leader number was never given out."""
        with self.store.change() as state:
            leaders = self._team(team, state)["leaders"]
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

    def _team_kind(self, message, request, now):
        with self.store.change() as state:
            self._current_leader(state, message, request)["kind"] = request.kind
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
            state["teams"][str(team)]["receivers"][request.phone.hex()] = not request.more
        return statuses

    def _leader_hands_in(self, message, request, now):
        with self.store.change() as state:
            entry = self._current_leader(state, message, request)
            leader = entry["leaders"][-1]
            others = {int(team) for team in state["teams"]} - {request.team}
            statuses = self._count(state, request.tokens, others, "captured", request.team, leader["phone"])
            leader["done"] = not request.more
        return statuses

    def _count(self, state, tokens, teams, how, by, phone):
        """T5. Per token: the first phone that delivered it and the first that captured it. Captured beats delivered."""
        keys = {team: key for team, key in self.team_keys().items() if team in teams}
        statuses = []
        for data in tokens:
            token = c.Token.read(data, keys)
            if token is None or not self._leader_made(state, token):
                statuses.append(x.REFUSED)
                continue
            seen = state["tokens"].setdefault(_serial(token), {"token": data.hex()})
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
        replaced = leaders[token.leader]["replaced"]
        return replaced is None or token.issued <= replaced + c.CLOCK_DIFFERENCE

    def handed_in(self, team):
        """H6. The current leader has sent everything, or every receiver that was here has."""
        entry = self._team(team)
        return entry["leaders"][-1]["done"] or bool(entry["receivers"]) and all(entry["receivers"].values())

    def result(self):
        teams = [int(team) for team in self.state["teams"]]
        scores = {"delivered": dict.fromkeys(teams, 0), "captured": dict.fromkeys(teams, 0)}
        for seen in self.state["tokens"].values():
            how = "captured" if "captured" in seen else "delivered"
            scores[how][seen[how]["by"]] += 1
        delivered, captured = scores["delivered"], scores["captured"]
        # What a team handed in says more than what its leader's phone told, which can be missing or old.
        kind = {team: self._team(team)["kind"] for team in teams}
        hunted = {team: delivered[team] for team in teams if delivered[team] or kind[team] == x.HUNTED and not captured[team]}
        hunters = {team: captured[team] for team in teams if captured[team] or kind[team] == x.HUNTERS and not delivered[team]}
        return Result(sum(delivered.values()), sum(captured.values()), self._ranking(hunted), self._ranking(hunters),
                      [team for team in teams if not self.handed_in(team)])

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
    def join(cls, path, joined, master_key):
        """Store the Game Master's answer, with a new key for what the hunters hand in, in one step."""
        Store(path).create({"joined": joined.to_bytes().hex(), "master_key": master_key.hex(), "message_key": new_key(), "tokens": {}})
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
        """Tokens of a hunter, or the leader's own (G39). Returns a status for each."""
        keys = {team: key for team, key in enumerate(self.joined.team_keys, 1) if team != self.joined.team}
        statuses = []
        with self.store.change() as state:
            for data in tokens:
                token = c.Token.read(data, keys)
                if token is None:
                    statuses.append(x.REFUSED)
                    continue
                first = state["tokens"].setdefault(_serial(token), {"token": data.hex(), "phone": phone.hex()})
                statuses.append(x.ACCEPTED if first["phone"] == phone.hex() else x.ALREADY_ACCEPTED)
        return statuses

    def score(self):
        return len(self.state["tokens"])

    def hand_in(self):
        """Everything for the Game Master, in messages of at most 500 tokens. Safe to repeat (H5). Without tokens it is one empty message."""
        tokens = [bytes.fromhex(entry["token"]) for entry in self.state["tokens"].values()]
        batches = [tuple(tokens[i:i + x.MAX_TOKENS]) for i in range(0, len(tokens), x.MAX_TOKENS)] or [()]
        return [x.LeaderHandIn(number < len(batches), self.joined.team, self.joined.leader, batch)
                for number, batch in enumerate(batches, 1)]

    handlers = {x.HandIn: _hunter_hands_in}
