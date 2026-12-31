"""Messages between phones, or a phone and the Game Master, in the next version; see PROTOCOL.md, sections 3 to 5.

Only formats: no storage or Bluetooth, and no decision on who may do what. The sender encrypts for the key of the receiver, with a new
key pair for every message, and signs with its own lasting key.
"""
import os
import re
import struct
from dataclasses import dataclass

import codes  # first: it makes the demo's modules findable
from codes import POINT_SIZE, Pass, full_point

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF

from messages import (INVITE_SIZE, NONCE, NONCE_SIZE, SIGNATURE_SIZE, TOKEN_SIZE, MessageError, decode_point, public_bytes, sign,
                      signature_valid)

JOIN, HAND_IN, LEADER_HAND_IN, TEAM_KIND = 4, 5, 6, 7  # first byte of the content and of the answer
REFUSAL = 0  # first byte of an answer that refuses the whole message
NOT_UNDERSTOOD, NOT_SIGNED, NOT_ALLOWED, NOT_READABLE, RECEIVER_PROBLEM = 1, 2, 3, 4, 5
JOINED, INVITE_NOT_VALID = 1, 2
ACCEPTED, ALREADY_ACCEPTED, REFUSED = 1, 2, 3
HUNTED, HUNTERS = 1, 2
MAX_TOKENS = 500

PASS_SIZE = codes.PASS_FIELDS.size
SEQUENCE_SIZE = 4
RESULT = struct.Struct(">BIB")  # team, number, status
# kind, status, team, leader number, limit, start, end, token file key, join key, team private key, N
JOINED_FIELDS = struct.Struct(">BBBBHII16s32s32sB")


# --- announcement -------------------------------------------------------------------------------

MASTER_JOIN, MASTER_RECEIVES, LEADER_RECEIVES, RECEIVER_SCORE, LEADER_SHOWS_CODE = 1, 2, 3, 4, 5
NOT_TOLD = 0xFFFF
ANNOUNCED = re.compile(r"7c9e0010-5a1d-4c3b-([0-9a-f]{2})([0-9a-f]{2})-([0-9a-f]{8})([0-9a-f]{4})", re.IGNORECASE)


@dataclass(frozen=True)
class Announcement:
    """All that a phone tells everyone nearby. Not signed: it only helps to find the right phone."""
    kind: int
    team: int  # 0 for the Game Master
    game: bytes
    score: int | None = None  # of kinds 3 and 4

    def uuid(self):
        score = NOT_TOLD if self.score is None else min(self.score, NOT_TOLD - 1)
        return f"7c9e0010-5a1d-4c3b-{self.kind:02x}{self.team:02x}-{self.game.hex()}{score:04x}"

    @classmethod
    def read(cls, uuid):
        """None for a UUID that is not of the game, and for a kind that this version doesn't know."""
        match = ANNOUNCED.fullmatch(uuid)
        if not match:
            return None
        kind, team, score = int(match[1], 16), int(match[2], 16), int(match[4], 16)
        if kind in (MASTER_JOIN, MASTER_RECEIVES):
            known = team == 0
        else:
            known = kind in (LEADER_RECEIVES, RECEIVER_SCORE, LEADER_SHOWS_CODE) and 1 <= team <= codes.MAX_TEAMS
        told = kind in (LEADER_RECEIVES, RECEIVER_SCORE) and score != NOT_TOLD
        return cls(kind, team, bytes.fromhex(match[3]), score if told else None) if known else None


# --- parts --------------------------------------------------------------------------------------

PART_HEADER = struct.Struct(">HH")  # part number, number of parts
MAX_PART, MAX_MESSAGE = 500, 64 * 1024
UNREADABLE = PART_HEADER.pack(0xFFFF, 0) + bytes([NOT_READABLE])  # the only answer that is not encrypted


def parts(data, size=MAX_PART):
    """size is the most that the connection can write at once."""
    room = min(size, MAX_PART) - PART_HEADER.size
    pieces = [data[i:i + room] for i in range(0, len(data), room)]
    return [PART_HEADER.pack(number, len(pieces)) + piece for number, piece in enumerate(pieces)]


class Joiner:
    """Puts the parts of one message together. Part 0 always starts again."""

    def __init__(self):
        self._data, self._next, self._count = b"", 0, None

    def add(self, part):
        """The whole message once the last part is in, and None before that. After an error, only part 0 is accepted."""
        try:
            return self._add(part)
        except MessageError:
            self.__init__()
            raise

    def _add(self, part):
        if part == UNREADABLE:
            raise MessageError("the receiver could not read the message", NOT_READABLE)
        if not PART_HEADER.size < len(part) <= MAX_PART:
            raise MessageError("a part has the wrong length")
        number, count = PART_HEADER.unpack_from(part)
        if number == 0:
            self._data, self._next, self._count = b"", 0, count
        if number != self._next or count != self._count or number >= count:
            raise MessageError("a part is missing or out of order")
        self._data += part[PART_HEADER.size:]
        self._next += 1
        if len(self._data) > MAX_MESSAGE:
            raise MessageError("the message is too large")
        return self._data if self._next == count else None


# --- encryption ---------------------------------------------------------------------------------

def message_text(message_public, receiver_public, content):
    """What the phone signs. It covers the message key and the receiver, so it can't be used in another message."""
    return b"ctf-message-3" + message_public + receiver_public + content


def derive_keys(private, peer, message_public, receiver_public):
    """Two keys: one for the message, one for the answer."""
    keys = HKDF(hashes.SHA256(), 64, salt=None, info=b"ctf-keys-3" + message_public + receiver_public).derive(
        private.exchange(ec.ECDH(), decode_point(peer)))
    return keys[:32], keys[32:]


class Outgoing:
    """The sender's side of one message. message_key is only given for worked examples."""

    def __init__(self, receiver_public, phone_key, content, message_key=None):
        message_key = message_key or ec.generate_private_key(ec.SECP256R1())
        public = public_bytes(message_key)
        first, self._answer_key = derive_keys(message_key, receiver_public, public, receiver_public)
        signature = sign(phone_key, message_text(public, receiver_public, content))
        self.message = public + AESGCM(first).encrypt(NONCE, content + signature, public)

    def open_answer(self, data):
        """The plain answer. Raises if it is a refusal, or not from the receiver."""
        try:
            plain = AESGCM(self._answer_key).decrypt(data[:NONCE_SIZE], data[NONCE_SIZE:], None)
        except (InvalidTag, ValueError):
            raise MessageError("the answer could not be decrypted", NOT_READABLE) from None
        if not plain or plain[0] == REFUSAL:
            raise MessageError("the message was refused", plain[1] if len(plain) == 2 else NOT_UNDERSTOOD)
        return plain


class Incoming:
    """The receiver's side: a decrypted message. The signature is checked with signed_by()."""

    def __init__(self, receiver_key, data):
        if len(data) < POINT_SIZE or data[0] != 4:
            raise MessageError("this is not a message of the game", NOT_READABLE)
        self._public, sealed = data[:POINT_SIZE], data[POINT_SIZE:]
        self._receiver = public_bytes(receiver_key)
        try:
            first, self._answer_key = derive_keys(receiver_key, self._public, self._public, self._receiver)
            plain = AESGCM(first).decrypt(NONCE, sealed, self._public)
        except (InvalidTag, ValueError):
            raise MessageError("the message could not be decrypted; is it for another game or leader?", NOT_READABLE) from None
        self.content, self._signature = plain[:-SIGNATURE_SIZE], plain[-SIGNATURE_SIZE:]

    def signed_by(self, phone_public):
        try:
            key = decode_point(phone_public)
        except ValueError:
            return False
        return len(self._signature) == SIGNATURE_SIZE and signature_valid(
            key, self._signature, message_text(self._public, self._receiver, self.content))

    def seal_answer(self, plain, nonce=None):
        """nonce is only given for worked examples: it must differ for every answer."""
        nonce = nonce or os.urandom(NONCE_SIZE)
        return nonce + AESGCM(self._answer_key).encrypt(nonce, plain, None)

    def seal_refusal(self, reason):
        return self.seal_answer(bytes([REFUSAL, reason]))


# --- contents -----------------------------------------------------------------------------------
#
# sequence: counts up for every message that a phone makes, also when it tries again. The phone stores it before sending. It keeps an
# old message, sent again by someone else, from changing what a team has handed in or what kind of team it is.

@dataclass(frozen=True)
class JoinRequest:
    """A new leader to the Game Master."""
    invite: bytes
    phone: bytes

    def to_bytes(self):
        return bytes([JOIN]) + self.invite + self.phone


@dataclass(frozen=True)
class TeamKind:
    """A leader tells the Game Master whether the team is hunted or hunts."""
    sequence: int
    team: int
    leader: int
    kind: int

    def to_bytes(self):
        return bytes([TEAM_KIND]) + self.sequence.to_bytes(4) + bytes([self.team, self.leader, self.kind])


@dataclass(frozen=True)
class HandIn:
    """A hunter to the leader, or a receiver to the Game Master."""
    more: bool
    sequence: int
    entry: Pass
    phone: bytes
    tokens: tuple

    def to_bytes(self):
        return bytes([HAND_IN, self.more]) + self.sequence.to_bytes(4) + self.entry.to_bytes() + self.phone + _pack_tokens(self.tokens)


@dataclass(frozen=True)
class LeaderHandIn:
    """A leader to the Game Master. It holds no phone key: the Game Master knows the one of each leader."""
    more: bool
    sequence: int
    team: int
    leader: int
    tokens: tuple

    def to_bytes(self):
        return bytes([LEADER_HAND_IN, self.more]) + self.sequence.to_bytes(4) + bytes([self.team, self.leader]) + _pack_tokens(self.tokens)


def _pack_tokens(tokens):
    if len(tokens) > MAX_TOKENS or any(len(token) != TOKEN_SIZE for token in tokens):
        raise ValueError("too many tokens, or one of the wrong size")
    return struct.pack(">H", len(tokens)) + b"".join(tokens)


def _read_tokens(data):
    count = int.from_bytes(data[:2])
    if len(data) < 2 or count > MAX_TOKENS or len(data) != 2 + count * TOKEN_SIZE:
        raise MessageError("the hand-in has the wrong length")
    return tuple(data[i:i + TOKEN_SIZE] for i in range(2, len(data), TOKEN_SIZE))


def _read_more(value):
    if value not in (0, 1):
        raise MessageError("the hand-in is not valid")
    return value == 1


def read_content(content):
    """One of the four above. Only the form is checked, not the pass, the signature, the tokens or the team."""
    kind, size = content[0] if content else None, len(content)
    if kind == JOIN and size == 1 + INVITE_SIZE + POINT_SIZE:
        return JoinRequest(content[1:1 + INVITE_SIZE], content[1 + INVITE_SIZE:])
    if kind == TEAM_KIND and size == 1 + SEQUENCE_SIZE + 3 and content[-1] in (HUNTED, HUNTERS):
        return TeamKind(int.from_bytes(content[1:5]), *content[5:])
    start = 2 + SEQUENCE_SIZE
    sequence, header = int.from_bytes(content[2:start]), start + PASS_SIZE + POINT_SIZE
    if kind == HAND_IN and size > header:
        return HandIn(_read_more(content[1]), sequence, Pass.read(content[start:start + PASS_SIZE]), content[start + PASS_SIZE:header],
                      _read_tokens(content[header:]))
    if kind == LEADER_HAND_IN and size > start + 2:
        return LeaderHandIn(_read_more(content[1]), sequence, content[start], content[start + 1], _read_tokens(content[start + 2:]))
    raise MessageError("unknown kind of message or wrong length; is the app up to date?")


# --- answers ------------------------------------------------------------------------------------

@dataclass(frozen=True)
class Joined:
    """All that a new leader needs. The phone stores it in one step."""
    team: int
    leader: int
    limit: int  # 0 = none
    start: int
    end: int
    file_key: bytes
    join_key: bytes
    team_key: bytes  # private
    animals: tuple
    team_keys: tuple  # public, of all teams from team 1
    link: str = ""

    def to_bytes(self):
        self._check()
        return JOINED_FIELDS.pack(JOIN, JOINED, self.team, self.leader, self.limit, self.start, self.end, self.file_key, self.join_key,
                                  self.team_key, len(self.animals)
                                  ) + codes.pack_teams(self.animals, map(codes.small_point, self.team_keys), self.link)

    def private_key(self):
        try:
            return ec.derive_private_key(int.from_bytes(self.team_key), ec.SECP256R1())
        except ValueError:
            raise codes.CodeError("the team key is not valid") from None

    def _check(self):
        codes.check_teams(self.team, self.animals)
        codes.check_period(self.start, self.end)
        if len(self.team_keys) != len(self.animals) or public_bytes(self.private_key()) != self.team_keys[self.team - 1]:
            raise codes.CodeError("the team keys do not belong together")


NOT_JOINED = bytes([JOIN, INVITE_NOT_VALID])


def read_joined(plain):
    """A Joined, or None if the invite was not valid."""
    if plain == NOT_JOINED:
        return None
    if len(plain) < JOINED_FIELDS.size or plain[:2] != bytes([JOIN, JOINED]):
        raise MessageError("the answer is not one to a request to join")
    _, _, *fields, count = JOINED_FIELDS.unpack_from(plain)
    try:
        animals, keys, link = codes.split_teams(plain[JOINED_FIELDS.size:], count, count, codes.SMALL_POINT_SIZE)
        joined = Joined(*fields, animals, tuple(map(full_point, keys)), link)
        joined._check()
    except codes.CodeError as exc:
        raise MessageError(f"the answer is not valid: {exc}") from None
    return joined


KIND_STORED = bytes([TEAM_KIND, 1])


def results_answer(kind, tokens, statuses):
    """The answer to a hand-in of that kind: the tokens that were sent, in the same order, each with a status."""
    if len(tokens) != len(statuses):
        raise ValueError("every token needs one status")
    return struct.pack(">BH", kind, len(tokens)) + b"".join(
        token[1:6] + bytes([status]) for token, status in zip(tokens, statuses))


def read_results(plain, kind, tokens):
    """The statuses, in the order of the tokens. Raises if the answer is not about exactly these tokens."""
    statuses = list(plain[3 + RESULT.size - 1::RESULT.size])
    if (any(status not in (ACCEPTED, ALREADY_ACCEPTED, REFUSED) for status in statuses) or len(statuses) != len(tokens)
            or plain != results_answer(kind, tokens, statuses)):
        raise MessageError("the answer is not about these tokens")
    return statuses
