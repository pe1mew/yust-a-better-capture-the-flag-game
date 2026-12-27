"""Master logic for the end-to-end demo: keys, card onboarding and token loading. No GUI code.

All secrets live in one file, keys/demo-master.json (ignored by git). While cards are onboarded,
that file is the only way to change them or put them back to factory keys.
"""
import importlib
import json
import os
import struct
import sys
import time
from pathlib import Path

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec, utils
from cryptography.hazmat.primitives.serialization import Encoding, PublicFormat

PROTOTYPE = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(PROTOTYPE))

import handin  # noqa: E402
from ntag424 import CardError, _cmac  # noqa: E402

KeyCard = importlib.import_module("06_replace_keys").KeyCard

STATE_FILE = PROTOTYPE / "keys" / "demo-master.json"
FACTORY_KEY = bytes(16)
ONBOARDED = 0x42  # key version that marks a replaced key
FILE_NO, FILE_SIZE = 3, 128
EMPTY = bytes(FILE_SIZE)
FACTORY_CONTENTS = b"\x00\x7E" + bytes(126)  # as found on new cards

# version, team, counter, issuedAt, cardUID, latitude, longitude; then a 64-byte P-256 signature.
# P-256 because every Android version supports it; Ed25519 only came with recent ones.
FIELDS = struct.Struct(">BBII7sii")
TOKEN_VERSION = 2
TOKEN_SIZE = FIELDS.size + 64
TEAM = 1


def key_versions(card):
    """Read all key versions. Needs no login, so it can't cause a failed one."""
    card.select()
    return [card._send([0x90, 0x64, 0x00, 0x00, 0x01, n, 0x00], 0x9100)[0] for n in range(5)]


def describe_token(token):
    _, team, counter, issued, _, _, _ = FIELDS.unpack(token[:FIELDS.size])
    return f"team {team}, number {counter}, issued {time.strftime('%H:%M:%S', time.localtime(issued))}"


class Master:
    def __init__(self, path=STATE_FILE, say=print):
        self.path = Path(path)
        self.say = say
        self.state = json.loads(self.path.read_text()) if self.path.exists() else None

    # --- keys ---------------------------------------------------------------------------------

    def _save(self):
        """Write to disk and read back, so nothing on a card depends on unsaved data."""
        self.path.parent.mkdir(mode=0o700, exist_ok=True)
        temporary = self.path.with_suffix(".tmp")
        with open(os.open(temporary, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as handle:
            json.dump(self.state, handle, indent=2)
            handle.flush()
            os.fsync(handle.fileno())
        temporary.replace(self.path)
        if json.loads(self.path.read_text()) != self.state:
            raise CardError("the key file could not be read back; stopped")

    def create_keys(self):
        if self.state:
            raise CardError("keys already exist; onboarded cards depend on them, so they are kept")
        signing = ec.generate_private_key(ec.SECP256R1())
        self.state = {
            "card_master_key": os.urandom(16).hex(),
            "team_signing_key": f"{signing.private_numbers().private_value:064x}",
            "counter": 0,
            "cards": {},
            "pending": {},
        }
        self._save()
        self.say("Created a card master key and a team signing key")

    def _need_keys(self):
        if not self.state:
            raise CardError("create the keys first")

    def _signing_key(self):
        return ec.derive_private_key(int(self.state["team_signing_key"], 16), ec.SECP256R1())

    def public_key(self):
        return self._signing_key().public_key().public_bytes(Encoding.X962, PublicFormat.UncompressedPoint)

    def handin_key(self):
        """Key pair that phones encrypt their hand-in for. Added later, so older key files lack it."""
        self._need_keys()
        if "handin_key" not in self.state:
            key = ec.generate_private_key(ec.SECP256R1())
            self.state["handin_key"] = f"{key.private_numbers().private_value:064x}"
            self._save()
        return ec.derive_private_key(int(self.state["handin_key"], 16), ec.SECP256R1())

    def card_key(self, uid, key_no):
        return _cmac(bytes.fromhex(self.state["card_master_key"]), b"\x01" + uid + bytes([key_no]))

    def setup_text(self):
        """Contents of the setup QR: what the phone needs for cards, tokens and handing in."""
        self._need_keys()
        return json.dumps({"ctfdemo": 2, "team": TEAM, "pub": self.public_key().hex(),
                           "hik": handin.public_bytes(self.handin_key()).hex(),
                           "cmk": self.state["card_master_key"]}, separators=(",", ":"))

    # --- cards --------------------------------------------------------------------------------

    def _login(self, card, key_no, version):
        """Log in with the key that the card's own version number says is active."""
        card.select()
        key = self.card_key(card.uid, key_no) if version == ONBOARDED else FACTORY_KEY
        try:
            card.login(key_no, key)
        except CardError as exc:
            if "91AE" in str(exc):
                raise CardError("the card refused our key; it may belong to another Master") from None
            raise

    def _change(self, card, key_no, old, new, version):
        self._login(card, 0, key_versions(card)[0])
        card.change_key(key_no, old, new, version)
        if key_versions(card)[key_no] != version:
            raise CardError(f"key {key_no} was not changed")

    def onboard(self, card):
        """Give the card its own keys. Safe to repeat: it continues where it was interrupted.

        All five keys are replaced, because key 2 can also read the token file. The main key goes
        last, so the known factory key gives access until everything else is done.
        """
        self._need_keys()
        uid = card.uid.hex()
        versions = key_versions(card)
        if versions == [ONBOARDED] * 5:
            self._login(card, 0, ONBOARDED)  # check that it is one of ours
            self.say("This card is already onboarded")
            return
        if uid not in self.state["cards"]:
            if ONBOARDED in versions:
                raise CardError("this card has replaced keys that this Master doesn't know")
            self.state["cards"][uid] = {"factory_versions": versions}
            self._save()

        self._login(card, 3, versions[3])
        contents = card.read(FILE_NO, FILE_SIZE)
        if contents[0] != 0:
            raise CardError("the token file is not empty; card not onboarded")
        if contents != EMPTY:  # factory contents: 00 7E, then zeros
            card.write(FILE_NO, EMPTY)
            self.say("Cleared the token file")

        for key_no in (1, 2, 3, 4, 0):
            if versions[key_no] != ONBOARDED:
                self._change(card, key_no, FACTORY_KEY, self.card_key(card.uid, key_no), ONBOARDED)
                self.say(f"Key {key_no} replaced")
        self._login(card, 3, ONBOARDED)
        if card.read(FILE_NO, FILE_SIZE) != EMPTY:
            raise CardError("the token file is not empty after onboarding")
        self.say("Card onboarded: it now has its own keys")

    def reset(self, card):
        """Restore factory contents, keys and key versions. Safe to repeat. Removes any token.

        The main key goes first: the other keys can then still be found from their versions."""
        self._need_keys()
        uid = card.uid.hex()
        versions = key_versions(card)
        if ONBOARDED not in versions:
            if self.state["cards"].pop(uid, None):
                self._save()
            self.say("This card already has its factory keys")
            return
        if uid not in self.state["cards"]:
            raise CardError("this card was not onboarded by this Master")
        self._login(card, 3, versions[3])
        card.write(FILE_NO, FACTORY_CONTENTS)
        self.state["pending"].pop(uid, None)
        self._save()
        original = self.state["cards"][uid]["factory_versions"]
        for key_no in (0, 4, 3, 2, 1):
            if versions[key_no] == ONBOARDED:
                self._change(card, key_no, self.card_key(card.uid, key_no), FACTORY_KEY, original[key_no])
        for key_no in range(5):
            self._login(card, key_no, original[key_no])
        del self.state["cards"][uid]
        self._save()
        self.say("Card restored: factory contents, and all five factory keys work")

    def _read_token(self, card):
        versions = key_versions(card)
        if versions != [ONBOARDED] * 5:
            raise CardError("this card is not onboarded yet")
        self._login(card, 3, ONBOARDED)
        contents = card.read(FILE_NO, FILE_SIZE)
        return contents[1:1 + contents[0]]

    def load_token(self, card):
        """Issue one token. After an error the same token is retried, never a second one."""
        self._need_keys()
        uid = card.uid.hex()
        on_card = self._read_token(card)
        pending = bytes.fromhex(self.state["pending"].get(uid, ""))
        if on_card and on_card != pending:
            raise CardError(f"this card already carries a token ({describe_token(on_card)})")
        if not on_card:
            if not pending:
                self.state["counter"] += 1
                pending = self._sign_token(card.uid, self.state["counter"])
                self.state["pending"][uid] = pending.hex()
                self._save()  # before writing, so the number is never used twice
            record = (bytes([len(pending)]) + pending).ljust(FILE_SIZE, b"\x00")
            card.write(FILE_NO, record)
            if card.read(FILE_NO, FILE_SIZE) != record:
                raise CardError("the token could not be read back")
        del self.state["pending"][uid]
        self._save()
        self.say(f"Token loaded: {describe_token(pending)}")

    # --- hand-in ------------------------------------------------------------------------------

    def received(self):
        return self.state.get("received", {}) if self.state else {}

    def count_tokens(self, phone, tokens):
        """Count handed-in tokens, each number once. Returns a (team, counter, status) per token."""
        self._need_keys()
        received = self.state.setdefault("received", {})
        results = []
        for token in tokens:
            _, team, counter = struct.unpack(">BBI", token[:6])
            serial = f"{team}-{counter}"
            if not self._token_valid(token):
                status = handin.REFUSED
            elif serial not in received:
                received[serial] = {"token": token.hex(), "phone": phone.hex(), "at": int(time.time())}
                status = handin.COUNTED
            elif received[serial]["phone"] == phone.hex():
                status = handin.COUNTED  # the phone repeats itself because it missed the receipt
            else:
                status = handin.ALREADY_COUNTED
            results.append((team, counter, status))
        self._save()
        return results

    def _token_valid(self, token):
        version, team, counter, *_ = FIELDS.unpack(token[:FIELDS.size])
        r, s = int.from_bytes(token[FIELDS.size:-32]), int.from_bytes(token[-32:])
        try:
            self._signing_key().public_key().verify(utils.encode_dss_signature(r, s), token[:FIELDS.size],
                                                    ec.ECDSA(hashes.SHA256()))
        except InvalidSignature:
            return False
        return version == TOKEN_VERSION and team == TEAM and 0 < counter <= self.state["counter"]

    def _sign_token(self, uid, counter):
        fields = FIELDS.pack(TOKEN_VERSION, TEAM, counter, int(time.time()), uid, 0, 0)
        r, s = utils.decode_dss_signature(self._signing_key().sign(fields, ec.ECDSA(hashes.SHA256())))
        return fields + r.to_bytes(32) + s.to_bytes(32)

    def show(self, card):
        versions = key_versions(card)
        replaced = versions.count(ONBOARDED)
        if replaced == 0:
            self.say("Not onboarded: factory keys")
        elif replaced < 5:
            self.say(f"Onboarding was interrupted ({replaced} of 5 keys replaced); onboard it again to finish")
        else:
            self._need_keys()
            token = self._read_token(card)
            self.say(f"Onboarded, carries a token: {describe_token(token)}" if token else "Onboarded, empty")
