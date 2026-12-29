#!/usr/bin/env python3
"""Makes examples.json: worked examples of every format, from fixed throwaway keys.

Run this after a change to the protocol or the contract. Signatures are random, so the messages differ
every time; everything else stays the same.
"""
import hashlib
import json
import sys
import tempfile
from pathlib import Path
from unittest import mock

DEMO = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(DEMO))

from cryptography.hazmat.primitives.asymmetric import ec  # noqa: E402
from cryptography.hazmat.primitives.ciphers.aead import AESGCM  # noqa: E402

import master_core as core  # noqa: E402  (first: it makes the other modules findable)
import found  # noqa: E402
import ntag21x  # noqa: E402
import messages as m  # noqa: E402

NOW = 1798372800
LINK = "https://example.org/ctf"
UID = bytes.fromhex("04112233445566")


def secret(name):
    return hashlib.sha256(b"ctfdemo example " + name.encode()).hexdigest()


def key(name):
    return ec.derive_private_key(int(secret(name), 16), ec.SECP256R1())


def sealed(answer_key, plain):
    """An answer in one part. Its nonce is random in real use, and must differ for every answer."""
    nonce = hashlib.sha256(b"nonce" + plain).digest()[:m.NONCE_SIZE]
    return (b"\0\0\0\1" + nonce + AESGCM(answer_key).encrypt(nonce, plain, None)).hex()


def exchange(master, name, phone, content, answer):
    message_key = m.public_bytes(key(name))
    master_public = m.public_bytes(master.master_key())
    first, second = m.derive_keys(key(name), master_public, message_key, master_public)
    signature = m.sign(phone, m.message_text(message_key, master_public, content))
    body = message_key + AESGCM(first).encrypt(m.NONCE, content + signature, message_key)
    return {
        "message_private_key": secret(name), "message_public_key": message_key.hex(),
        "message_aes_key": first.hex(), "answer_aes_key": second.hex(),
        "content": content.hex(), "signature": signature.hex(),
        "message": (len(body).to_bytes(4) + body).hex(),
        "answer_plain": answer.hex(),
        "answer": sealed(second, answer), "refusal": sealed(second, bytes([m.REFUSAL, m.NO_GRANT])),
    }


def tag_pages(record):
    marker = bytes([len(record), 0, 0, 0])
    return (ntag21x.MARK + bytes([core.TEAM]) + marker + record.ljust(4 * ntag21x.BODY_PAGES, b"\0")).hex()


def main():
    state = {"card_master_key": secret("card")[:32], "team_signing_key": secret("team"),
             "hunter_team_key": secret("hunters"), "handin_key": secret("handin"), "counter": 7,
             "cards": {}, "pending": {}}
    with tempfile.TemporaryDirectory() as folder:
        path = Path(folder) / "keys.json"
        path.write_text(json.dumps(state))
        master = core.Master(path, say=lambda text: None)
        with mock.patch.object(core.time, "time", lambda: NOW), \
                mock.patch.object(core.os, "urandom", lambda n: hashlib.sha256(b"invite").digest()[:n]):
            setup = master.setup_text(m.HUNTER)
            invite = bytes.fromhex(json.loads(setup)["inv"])
            token = master._sign_token(UID, 7)
            phone = key("phone")
            public = m.public_bytes(phone)
            grant = master.join(invite, public)
        flag = m.public_bytes(key("flag"))
        fields = core.RECEIPT_FIELDS.pack(0x52, 1, hashlib.sha256(flag).digest()[:8], 1, 7, NOW + 600, UID)
        receipt = fields + m.sign(key("flag"), b"ctfdemo-receipt-1" + fields)
        examples = {
            "note": "Throwaway keys, for testing implementations only. Signatures are random, so a new app "
                    "makes different but equally valid ones.",
            "master": state, "setup_qr": setup, "card_uid": UID.hex(),
            "token_file_key": master.token_file_key().hex(),
            "card_keys": [master.card_key(UID, n).hex() for n in range(5)],
            "token": token.hex(),
            "card_file": (bytes([len(token)]) + token).ljust(core.FILE_SIZE, b"\0").hex(),
            "flag_public_key": flag.hex(), "receipt": receipt.hex(),
            "card_file_with_receipt": (bytes([len(receipt)]) + receipt).ljust(core.FILE_SIZE, b"\0").hex(),
            "ntag21x": {
                "note": "Pages 15 to 39 of an NTAG213, 215 or 216 with the same UID. A broken write can leave "
                        "page 16 all zeros.",
                "empty": tag_pages(b""), "with_token": tag_pages(token), "with_receipt": tag_pages(receipt),
            },
            "lost_and_found": {
                "link": LINK, "ntag21x_pages_4_to_14": found.for_ntag21x(LINK).hex(),
                "ntag424_file_2_start": found.for_ntag424(LINK).hex(),
            },
            "phone_private_key": secret("phone"), "phone_public_key": public.hex(), "grant": grant.hex(),
            "join": exchange(master, "join message", phone, bytes([m.JOIN]) + invite + public,
                             bytes([m.JOIN, m.JOINED]) + grant + master.token_file_key()),
            "hand_in": exchange(master, "hand-in message", phone, bytes([m.HAND_IN]) + grant + b"\0\1" + token,
                                bytes([m.HAND_IN]) + b"\0\1" + bytes([1]) + (7).to_bytes(4) + bytes([m.COUNTED])),
        }
    (DEMO / "tests/examples.json").write_text(json.dumps(examples, indent=2) + "\n")


if __name__ == "__main__":
    main()
