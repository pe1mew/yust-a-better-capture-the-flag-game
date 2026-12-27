"""Hand-in messages between a phone and the Master. No Bluetooth code; see PROTOCOL.md.

The phone encrypts its tokens for the Master's hand-in key, using a new key pair every time. The
receipt is encrypted with a key that only the Master can derive, so nobody else can make one.
"""
import struct

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF
from cryptography.hazmat.primitives.serialization import Encoding, PublicFormat

VERSION = 1
TOKEN_SIZE = 89
PHONE_ID_SIZE = 8
POINT_SIZE = 65
CHUNK = 500  # a Bluetooth value holds at most 512 bytes
MAX_MESSAGE = 64 * 1024
NONCE = bytes(12)  # safe: every key encrypts exactly one message
COUNTED, ALREADY_COUNTED, REFUSED = 1, 2, 3


class HandInError(Exception):
    pass


def public_bytes(key):
    return key.public_key().public_bytes(Encoding.X962, PublicFormat.UncompressedPoint)


def derive_keys(private, peer, phone_public, master_public):
    """Two keys: one for the tokens, one for the receipt."""
    shared = private.exchange(ec.ECDH(), ec.EllipticCurvePublicKey.from_encoded_point(ec.SECP256R1(), peer))
    keys = HKDF(hashes.SHA256(), 64, salt=None,
                info=b"ctfdemo-handin-1" + phone_public + master_public).derive(shared)
    return keys[:32], keys[32:]


def open_message(master_key, message):
    """Decrypt a hand-in. Returns (phone id, tokens, receipt key)."""
    if len(message) < POINT_SIZE + 16 or message[0] != 4:
        raise HandInError("this is not a hand-in message")
    phone_public, sealed = message[:POINT_SIZE], message[POINT_SIZE:]
    try:
        tokens_key, receipt_key = derive_keys(master_key, phone_public, phone_public, public_bytes(master_key))
        plain = AESGCM(tokens_key).decrypt(NONCE, sealed, phone_public)
    except (InvalidTag, ValueError):
        raise HandInError("the hand-in could not be decrypted; is the phone set up with this Master?") from None
    header = 1 + PHONE_ID_SIZE + 2
    if len(plain) < header or plain[0] != VERSION:
        raise HandInError("unknown hand-in version")
    count = int.from_bytes(plain[header - 2:header])
    if len(plain) != header + count * TOKEN_SIZE:
        raise HandInError("the hand-in has the wrong length")
    tokens = [plain[i:i + TOKEN_SIZE] for i in range(header, len(plain), TOKEN_SIZE)]
    return plain[1:1 + PHONE_ID_SIZE], tokens, receipt_key


def make_receipt(receipt_key, results):
    """results: list of (team, counter, status)."""
    plain = struct.pack(">BH", VERSION, len(results)) + b"".join(struct.pack(">BIB", *r) for r in results)
    return AESGCM(receipt_key).encrypt(NONCE, plain, None)


def receive(master, link):
    """Fetch a hand-in over the link, count it, and return the receipt.

    link.read_chunk(n) returns a part of the phone's message; link.write_receipt(data) sends a part
    of the receipt; link.receipt_size is the largest part it can send.
    """
    data = link.read_chunk(0)
    if len(data) < 4:
        raise HandInError("the phone sent no data")
    total = 4 + int.from_bytes(data[:4])
    if total > MAX_MESSAGE:
        raise HandInError("the hand-in is too large")
    index = 1
    while len(data) < total:
        part = link.read_chunk(index)
        if not part:
            raise HandInError("the hand-in is incomplete")
        data += part
        index += 1
    if len(data) != total:
        raise HandInError("the hand-in has the wrong length")

    phone, tokens, receipt_key = open_message(master.handin_key(), data[4:])
    results = master.count_tokens(phone, tokens)  # saved before the phone hears about it
    receipt = make_receipt(receipt_key, results)
    size = link.receipt_size - 4
    parts = [receipt[i:i + size] for i in range(0, len(receipt), size)]
    for number, part in enumerate(parts):
        link.write_receipt(struct.pack(">HH", number, len(parts)) + part)
    return results
