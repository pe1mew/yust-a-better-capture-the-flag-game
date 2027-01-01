"""Join codes, passes and token numbers of the next version; see PROTOCOL.md, sections 1 and 2, and CONTRACT.md.

Only formats: no storage, screens or Bluetooth. Public keys are always 65 bytes here; only in a code they are compressed.
"""
import hashlib
import hmac
import struct
import sys
from dataclasses import dataclass
from pathlib import Path

DEMO = Path(__file__).resolve().parents[1]
sys.path[:0] = [path for path in (str(DEMO.parent), str(DEMO)) if path not in sys.path]

from cryptography.hazmat.primitives.serialization import Encoding, PublicFormat  # noqa: E402

import found  # noqa: E402
from messages import INVITE_SIZE, TOKEN_SIZE, decode_point, sign, signature_valid  # noqa: E402,F401
from ntag424 import CardError  # noqa: E402

PREFIX, VERSION = "CTF", 7
LEADER, HUNTER, RECEIVER = 1, 2, 3  # kinds of code; the last two are also the roles in a pass
MIN_TEAMS, MAX_TEAMS = 2, 7
ANIMALS = ("fox", "owl", "frog", "tiger", "bear", "wolf", "bee", "rabbit", "eagle", "hedgehog", "squirrel", "turtle")  # from 1
CLOCK_DIFFERENCE = 120  # seconds (J5)
KEY_SIZE, SECRET_SIZE = 16, 16  # token file key, secret of a pass
JOIN_KEY_SIZE = 32
POINT_SIZE, SMALL_POINT_SIZE = 65, 33

LEADER_FIELDS = struct.Struct(">B4sIB16s33sB")  # kind, game ID, made, team, invite, Game Master's key, kind of team
# kind, game ID, made, team, leader number, start, end, secret of the pass, token file key, key to hand in to, N
PLAYER_FIELDS = struct.Struct(">B4sIBBII16s16s33sB")
PASS_FIELDS = struct.Struct(">BBBI16s")  # role, team, leader number, made, secret

# Why a code is refused. The app has another message for each.
NOT_A_CODE, OTHER_VERSION, DAMAGED, WRONG_TIME = "not a code", "other version", "damaged", "wrong time"


class CodeError(Exception):
    def __init__(self, text, reason=DAMAGED):
        super().__init__(text)
        self.reason = reason


# --- base45 (RFC 9285) --------------------------------------------------------------------------

BASE45 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"


def to_base45(data):
    out = []
    for i in range(0, len(data), 2):
        pair = data[i:i + 2]
        number = int.from_bytes(pair)
        for _ in range(len(pair) + 1):
            number, digit = divmod(number, 45)
            out.append(BASE45[digit])
    return "".join(out)


def from_base45(text):
    out = bytearray()
    for i in range(0, len(text), 3):
        digits = [BASE45.find(char) for char in text[i:i + 3]]
        number = sum(digit * 45 ** place for place, digit in enumerate(digits))
        size = len(digits) - 1
        if -1 in digits or size == 0 or number >= 256 ** size:
            raise CodeError("the code has a wrong character")
        out += number.to_bytes(size)
    return bytes(out)


# --- parts that codes and messages share --------------------------------------------------------

def game_id(master_public):
    return hashlib.sha256(master_public).digest()[:4]


def small_point(point):
    return decode_point(point).public_bytes(Encoding.X962, PublicFormat.CompressedPoint)


def full_point(point):
    try:
        return decode_point(point).public_bytes(Encoding.X962, PublicFormat.UncompressedPoint)
    except ValueError:
        raise CodeError("a key is not valid") from None


def link_bytes(url):
    """The web address for whoever finds a card: its length, a byte for the first part, and the rest."""
    try:
        url = found.check(url)
    except CardError as exc:
        raise CodeError(str(exc)) from None
    if not url:
        return b"\0"
    code, prefix = next((c, p) for c, p in found.PREFIXES if url.lower().startswith(p))
    rest = url[len(prefix):].encode("ascii")
    return bytes([1 + len(rest), code]) + rest


def read_link(data):
    """Everything that is left must be the address."""
    if not data or len(data) != 1 + data[0]:
        raise CodeError("the web address has the wrong length")
    if len(data) == 1:
        return ""
    prefix = dict(found.PREFIXES).get(data[1])
    if prefix is None:
        raise CodeError("the web address is not valid")
    url = prefix + data[2:].decode("latin-1")
    if link_bytes(url) != data:  # the same rules as for whoever enters it
        raise CodeError("the web address is not valid")
    return url


def check_teams(team, animals):
    if not MIN_TEAMS <= len(animals) <= MAX_TEAMS or not 1 <= team <= len(animals):
        raise CodeError("the team or the number of teams is not valid")
    if any(not 1 <= animal <= len(ANIMALS) for animal in animals):
        raise CodeError("a team has an unknown animal")
    if len(set(animals)) != len(animals):
        raise CodeError("two teams have the same animal")


def check_period(start, end):
    if start >= end:
        raise CodeError("the game ends before it starts")


def pack_teams(animals, keys, link):
    """The end of a player's code and of the answer to a leader: animals, public team keys, web address."""
    return bytes(animals) + b"".join(keys) + link_bytes(link)


def split_teams(data, count, keys, size):
    """The reverse: (animals, keys as they are, address)."""
    end = count + keys * size
    if len(data) <= end:
        raise CodeError("the code is not complete")
    return tuple(data[:count]), [data[i:i + size] for i in range(count, end, size)], read_link(data[end:])


# --- passes -------------------------------------------------------------------------------------

@dataclass(frozen=True)
class Pass:
    """Shows that a phone scanned the code of a leader. Not bound to one phone."""
    role: int
    team: int
    leader: int
    made: int
    secret: bytes

    @classmethod
    def make(cls, join_key, role, team, leader, made):
        text = b"ctf-pass-1" + struct.pack(">BBBI", role, team, leader, made)
        return cls(role, team, leader, made, hmac.new(join_key, text, hashlib.sha256).digest()[:SECRET_SIZE])

    @classmethod
    def read(cls, data):
        return cls(*PASS_FIELDS.unpack(data))

    def to_bytes(self):
        return PASS_FIELDS.pack(self.role, self.team, self.leader, self.made, self.secret)

    def valid(self, join_key):
        """With the join key of that team and leader number. Whether that leader was replaced is not checked here."""
        real = Pass.make(join_key, self.role, self.team, self.leader, self.made)
        return self.role in (HUNTER, RECEIVER) and hmac.compare_digest(real.secret, self.secret)


# --- codes --------------------------------------------------------------------------------------

@dataclass(frozen=True)
class LeaderCode:
    """For one new leader. Shown by the Game Master."""
    made: int
    team: int
    invite: bytes
    master_key: bytes
    team_kind: int = 0  # 1 = hunted, 2 = hunters: what the Game Master chose, or an earlier leader told; 0 = the leader decides

    kind = LEADER

    @property
    def game(self):
        return game_id(self.master_key)

    def to_bytes(self):
        return LEADER_FIELDS.pack(LEADER, self.game, self.made, self.team, self.invite, small_point(self.master_key), self.team_kind)

    @classmethod
    def read(cls, data):
        if len(data) != LEADER_FIELDS.size:
            raise CodeError("the code has the wrong length")
        _, game, made, team, invite, key, team_kind = LEADER_FIELDS.unpack(data)
        code = cls(made, team, invite, full_point(key), team_kind)
        if code.game != game:
            raise CodeError("the game does not belong to the key")
        if not 1 <= team <= MAX_TEAMS:
            raise CodeError("the team is not valid")
        if team_kind > 2:
            raise CodeError("the kind of team is not valid")
        return code


@dataclass(frozen=True)
class PlayerCode:
    """For all hunters, or all receivers, of a team. Shown by its leader."""
    game: bytes
    start: int
    end: int
    entry: Pass
    file_key: bytes
    hand_in_key: bytes  # of the leader for a hunter, of the Game Master for a receiver
    animals: tuple
    team_keys: dict  # team: public key, of the teams whose tokens this player takes
    link: str = ""

    @property
    def kind(self):
        return self.entry.role

    @property
    def made(self):
        return self.entry.made

    @property
    def team(self):
        return self.entry.team

    @staticmethod
    def teams_taken(role, team, count):
        return [team] if role == RECEIVER else [other for other in range(1, count + 1) if other != team]

    def _check(self):
        check_teams(self.team, self.animals)
        check_period(self.start, self.end)
        if self.kind == RECEIVER and game_id(self.hand_in_key) != self.game:
            raise CodeError("the game does not belong to the key")

    def to_bytes(self):
        self._check()
        entry = self.entry
        keys = [small_point(self.team_keys[t]) for t in self.teams_taken(self.kind, self.team, len(self.animals))]
        return PLAYER_FIELDS.pack(entry.role, self.game, entry.made, entry.team, entry.leader, self.start, self.end, entry.secret,
                                  self.file_key, small_point(self.hand_in_key), len(self.animals)
                                  ) + pack_teams(self.animals, keys, self.link)

    @classmethod
    def read(cls, data):
        if len(data) < PLAYER_FIELDS.size:
            raise CodeError("the code is not complete")
        role, game, made, team, leader, start, end, secret, file_key, key, count = PLAYER_FIELDS.unpack_from(data)
        if not MIN_TEAMS <= count <= MAX_TEAMS or not 1 <= team <= count:
            raise CodeError("the team or the number of teams is not valid")
        taken = cls.teams_taken(role, team, count)
        animals, keys, link = split_teams(data[PLAYER_FIELDS.size:], count, len(taken), SMALL_POINT_SIZE)
        code = cls(game, start, end, Pass(role, team, leader, made, secret), file_key, full_point(key), animals,
                   dict(zip(taken, map(full_point, keys))), link)
        code._check()
        return code


def code_text(code):
    """What goes in the QR code, with error correction level L."""
    return f"{PREFIX}{VERSION}:{to_base45(code.to_bytes())}"


def read_code(text, now):
    """A LeaderCode or PlayerCode, or a CodeError with the reason. Changes nothing."""
    head, colon, body = text.partition(":")
    if not colon or not head.startswith(PREFIX) or not (head[len(PREFIX):].isascii() and head[len(PREFIX):].isdigit()):
        raise CodeError("this is not a code of the game", NOT_A_CODE)
    if head != f"{PREFIX}{VERSION}":
        raise CodeError("this code is of another version of the app", OTHER_VERSION)
    data = from_base45(body)
    kind = data[0] if data else None
    if kind not in (LEADER, HUNTER, RECEIVER):
        raise CodeError("this kind of code is unknown; is the app up to date?", OTHER_VERSION)
    code = (LeaderCode if kind == LEADER else PlayerCode).read(data)
    if abs(now - code.made) > CLOCK_DIFFERENCE:
        raise CodeError("the code is too old, or a clock is wrong", WRONG_TIME)
    return code


# What scanning another code means for a player who is in a game already (J8).
SAME, NEW_LEADER, OLD_LEADER, OTHER = "same", "new leader", "old leader", "other"


def compare(current, scanned):
    """SAME: only refresh. NEW_LEADER: keep all tokens, and hand them in again. OLD_LEADER: first warn that this leader seems
    to be replaced. Not refused: a false code with a high number would otherwise keep a hunter away from the real leader.
    OTHER: first ask to leave this game."""
    if (current.game, current.team, current.kind) != (scanned.game, scanned.team, scanned.kind):
        return OTHER
    if scanned.entry.leader < current.entry.leader:
        return OLD_LEADER
    return SAME if scanned.entry.leader == current.entry.leader and scanned.hand_in_key == current.hand_in_key else NEW_LEADER


# --- tokens -------------------------------------------------------------------------------------

TOKEN_FIELDS = struct.Struct(">BBII7s8s")  # version, team, number, issued, card UID, mark; then the signature
TOKEN_VERSION = 3
MARK_SIZE = 8
MAX_COUNTER = 0xFFFFFF


def token_number(leader, counter):
    """The leader number is the first byte of the number, so a new leader never repeats one of the old leader."""
    if not 0 <= leader <= 0xFF or not 1 <= counter <= MAX_COUNTER:
        raise ValueError("no such token number")
    return leader << 24 | counter


def token_mark(join_key, start):
    """Shows which leader made a token: a new leader has the same team key, but another join key. start: bytes 0 to 16."""
    return hmac.new(join_key, b"ctf-token-3" + start, hashlib.sha256).digest()[:MARK_SIZE]


def make_token(team_key, join_key, team, leader, counter, issued, uid):
    start = TOKEN_FIELDS.pack(TOKEN_VERSION, team, token_number(leader, counter), issued, uid, b"")[:-MARK_SIZE]
    fields = start + token_mark(join_key, start)
    return fields + sign(team_key, fields)


@dataclass(frozen=True)
class Token:
    team: int
    leader: int
    counter: int
    issued: int
    uid: bytes
    mark: bytes

    def made_with(self, join_key):
        """Only the Game Master can check this: nobody else has the join key of every leader."""
        start = TOKEN_FIELDS.pack(TOKEN_VERSION, self.team, token_number(self.leader, self.counter), self.issued, self.uid, b"")
        return hmac.compare_digest(token_mark(join_key, start[:-MARK_SIZE]), self.mark)

    @classmethod
    def read(cls, data, team_keys):
        """The token, or None if it is not valid. The mark is not checked. team_keys: {team: public key} of the teams that are allowed."""
        if len(data) != TOKEN_SIZE:
            return None
        fields = data[:TOKEN_FIELDS.size]
        version, team, number, issued, uid, mark = TOKEN_FIELDS.unpack(fields)
        if version != TOKEN_VERSION or team not in team_keys or not number & MAX_COUNTER:
            return None
        if not signature_valid(decode_point(team_keys[team]), data[TOKEN_FIELDS.size:], fields):
            return None
        return cls(team, number >> 24, number & MAX_COUNTER, issued, uid, mark)
