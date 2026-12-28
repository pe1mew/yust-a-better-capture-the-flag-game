"""Messages between a phone and the Master: joining the game and handing in tokens.

No Bluetooth code; see PROTOCOL.md. The phone encrypts for the Master's key, using a new key pair for
every message, and signs with its own lasting key. Only the Master can read it and answer it.
"""
import struct

from cryptography.exceptions import InvalidSignature, InvalidTag
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec, utils
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF
from cryptography.hazmat.primitives.serialization import Encoding, PublicFormat

HAND_IN, JOIN = 2, 3  # first byte of the content
TOKEN_SIZE = 89
POINT_SIZE = 65
SIGNATURE_SIZE = 64
INVITE_SIZE = 16
CHUNK = 500  # a Bluetooth value holds at most 512 bytes
MAX_MESSAGE = 64 * 1024
NONCE = bytes(12)  # safe: every key encrypts exactly one message
COUNTED, ALREADY_COUNTED, REFUSED = 1, 2, 3
JOINED, INVITE_NOT_VALID = 1, 2

COLLECTOR, HUNTER = 1, 2
ROLES = {COLLECTOR: "collector", HUNTER: "hunter"}
GRANT_FIELDS = struct.Struct(">BBBI65s")  # version, team, role, issuedAt, phone's public key
GRANT_VERSION = 1
GRANT_SIZE = GRANT_FIELDS.size + SIGNATURE_SIZE


class MessageError(Exception):
    pass


def public_bytes(key):
    return key.public_key().public_bytes(Encoding.X962, PublicFormat.UncompressedPoint)


def decode_point(point):
    return ec.EllipticCurvePublicKey.from_encoded_point(ec.SECP256R1(), point)


def sign(key, data):
    r, s = utils.decode_dss_signature(key.sign(data, ec.ECDSA(hashes.SHA256())))
    return r.to_bytes(32) + s.to_bytes(32)


def signature_valid(public_key, signature, data):
    r, s = int.from_bytes(signature[:32]), int.from_bytes(signature[32:])
    try:
        public_key.verify(utils.encode_dss_signature(r, s), data, ec.ECDSA(hashes.SHA256()))
        return True
    except InvalidSignature:
        return False


def grant_text(fields):
    """What the team key signs. The prefix keeps a grant from ever being mistaken for a token."""
    return b"ctfdemo-grant-1" + fields


def message_text(message_key, master_public, content):
    """What the phone signs. It covers the message key, so it can't be reused in another message."""
    return b"ctfdemo-message-2" + message_key + master_public + content


def derive_keys(private, peer, message_key, master_public):
    """Two keys: one for the phone's message, one for the Master's answer."""
    keys = HKDF(hashes.SHA256(), 64, salt=None, info=b"ctfdemo-keys-2" + message_key + master_public).derive(
        private.exchange(ec.ECDH(), decode_point(peer)))
    return keys[:32], keys[32:]


class Message:
    """A decrypted message. The signature is checked with signed_by()."""

    def __init__(self, master_key, data):
        if len(data) < POINT_SIZE + 16 or data[0] != 4:
            raise MessageError("this is not a message from the demo app")
        self.key, sealed = data[:POINT_SIZE], data[POINT_SIZE:]
        self.master_public = public_bytes(master_key)
        try:
            message_key, self._answer_key = derive_keys(master_key, self.key, self.key, self.master_public)
            plain = AESGCM(message_key).decrypt(NONCE, sealed, self.key)
        except (InvalidTag, ValueError):
            raise MessageError("the message could not be decrypted; is the phone set up with this Master?") from None
        if len(plain) <= SIGNATURE_SIZE:
            raise MessageError("the message is too short")
        self.content, self.signature = plain[:-SIGNATURE_SIZE], plain[-SIGNATURE_SIZE:]

    def signed_by(self, phone_public):
        try:
            key = decode_point(phone_public)
        except ValueError:
            return False
        return signature_valid(key, self.signature, message_text(self.key, self.master_public, self.content))

    def seal_answer(self, plain):
        return AESGCM(self._answer_key).encrypt(NONCE, plain, None)


def _join(master, message):
    content = message.content
    if len(content) != 1 + INVITE_SIZE + POINT_SIZE:
        raise MessageError("the request to join has the wrong length")
    invite, phone = content[1:1 + INVITE_SIZE], content[1 + INVITE_SIZE:]
    if not message.signed_by(phone):
        raise MessageError("the request to join is not signed by that phone")
    grant = master.join(invite, phone)
    # The token file key goes along with the grant, so that only phones that joined can open cards.
    answer = bytes([JOIN, JOINED]) + grant + master.token_file_key() if grant else bytes([JOIN, INVITE_NOT_VALID])
    return answer, ("join", ROLES[grant[2]] if grant else None)


def _hand_in(master, message):
    content = message.content
    header = 1 + GRANT_SIZE + 2
    if len(content) < header or len(content) != header + TOKEN_SIZE * int.from_bytes(content[header - 2:header]):
        raise MessageError("the hand-in has the wrong length")
    grant = content[1:1 + GRANT_SIZE]
    _, team, role, _, phone = GRANT_FIELDS.unpack(grant[:GRANT_FIELDS.size])
    if not master.grant_valid(grant):
        raise MessageError("this phone has no valid grant")
    if not message.signed_by(phone):
        raise MessageError("the hand-in is not signed by the phone that owns the grant")
    tokens = [content[i:i + TOKEN_SIZE] for i in range(header, len(content), TOKEN_SIZE)]
    results = master.count_tokens(team, role, phone, tokens)  # saved before the phone hears about it
    answer = struct.pack(">BH", HAND_IN, len(results)) + b"".join(struct.pack(">BIB", *r) for r in results)
    return answer, ("hand-in", ROLES[role], results)


def receive(master, link):
    """Fetch one message over the link, act on it, and send the answer. Returns what happened.

    link.read_chunk(n) returns a part of the phone's message; link.write_answer(data) sends a part of
    the answer; link.answer_size is the largest part it can send.
    """
    data = link.read_chunk(0)
    if len(data) < 4:
        raise MessageError("the phone sent no data")
    total = 4 + int.from_bytes(data[:4])
    if total > MAX_MESSAGE:
        raise MessageError("the message is too large")
    index = 1
    while len(data) < total:
        part = link.read_chunk(index)
        if not part:
            raise MessageError("the message is incomplete")
        data += part
        index += 1
    if len(data) != total:
        raise MessageError("the message has the wrong length")

    message = Message(master.master_key(), data[4:])
    handlers = {JOIN: _join, HAND_IN: _hand_in}
    if message.content[0] not in handlers:
        raise MessageError("unknown kind of message; is the app up to date?")
    answer, outcome = handlers[message.content[0]](master, message)
    sealed = message.seal_answer(answer)
    size = link.answer_size - 4
    parts = [sealed[i:i + size] for i in range(0, len(sealed), size)]
    for number, part in enumerate(parts):
        link.write_answer(struct.pack(">HH", number, len(parts)) + part)
    return outcome
