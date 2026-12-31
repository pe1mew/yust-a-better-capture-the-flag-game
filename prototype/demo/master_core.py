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

from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.serialization import Encoding, PublicFormat

PROTOTYPE = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(PROTOTYPE))

import found  # noqa: E402
import ntag21x  # noqa: E402
import messages  # noqa: E402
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

# A flag's receipt in the token file (CONTRACT.md, section 5): kind, version, flag id, team, number,
# time of delivery, card UID; then a signature. Flags are not built yet, so it is not checked.
RECEIPT_FIELDS = struct.Struct(">BB8sBII7s")
RECEIPT_SIZE = RECEIPT_FIELDS.size + 64

KEY_SCHEME = 2  # how key 3 is made; cards from before that have no scheme in the key file

# Public card status: three bytes at the end of the file that any phone can read. Only the token file
# decides; this is information for people without a card key.
STATUS_FILE, STATUS_OFFSET, STATUS_FORMAT = 2, 253, 1
CARD_EMPTY, CARD_CARRIES = 1, 2
STATUS_WORDS = {CARD_EMPTY: "empty", CARD_CARRIES: "carries a token"}
# Communication mode and access rights: read/write, change, read, write (E = everyone, 0 to 4 = key).
FACTORY_SETTINGS = bytes.fromhex("00E0EE")  # everyone may read and write
GAME_SETTINGS = bytes.fromhex("0330E3")  # everyone may read, only key 3 may write

TEAM = 1  # the hunted team, whose tokens are on the cards
HUNTER_TEAM = 2


def key_versions(card):
    """Read all key versions. Needs no login, so it can't cause a failed one."""
    card.select()
    return [card._send([0x90, 0x64, 0x00, 0x00, 0x01, n, 0x00], 0x9100)[0] for n in range(5)]


def describe_token(token):
    _, team, counter, issued, _, _, _ = FIELDS.unpack(token[:FIELDS.size])
    return f"team {team}, number {counter}, issued {time.strftime('%H:%M:%S', time.localtime(issued))}"


def describe_receipt(receipt):
    _, _, flag, team, number, at, _ = RECEIPT_FIELDS.unpack(receipt[:RECEIPT_FIELDS.size])
    return (f"token {number} of team {team} delivered to flag {flag.hex()[:4]} at "
            f"{time.strftime('%H:%M:%S', time.localtime(at))}")


def status_settings(card):
    card.select()
    return card._native(0xF5, [STATUS_FILE])[1:4]


def read_status(card):
    """The public status as (format, team, status). Needs no login."""
    card.select()
    return tuple(card.read_public(STATUS_FILE, STATUS_OFFSET, 3))


def read_link(card):
    """The link for whoever finds an NTAG424, or an empty text. Needs no login."""
    card.select()
    data = card.read_public(STATUS_FILE, 0, found.SIZE + 1)
    return found.read(data[2:2 + int.from_bytes(data[:2])])


def describe_status(status):
    form, team, value = status
    if form != STATUS_FORMAT or value not in STATUS_WORDS:
        return "not set or unknown"
    return f"team {chr(64 + team)}, {STATUS_WORDS[value]}"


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

    def _key(self, name):
        """A P-256 key pair from the key file, made when first needed: older files lack some."""
        self._need_keys()
        if name not in self.state:
            key = ec.generate_private_key(ec.SECP256R1())
            self.state[name] = f"{key.private_numbers().private_value:064x}"
            self._save()
        return ec.derive_private_key(int(self.state[name], 16), ec.SECP256R1())

    def master_key(self):
        """Phones encrypt their messages for this key."""
        return self._key("handin_key")

    def _grant_key(self, team):
        """A team's own key signs the grants of its members. In the real game its leader has it."""
        return self._key("team_signing_key" if team == TEAM else "hunter_team_key")

    def token_file_key(self):
        """The only card secret that phones get. It opens key 3, so not the card's other keys."""
        self._need_keys()
        return _cmac(bytes.fromhex(self.state["card_master_key"]), b"ctfdemo-token-file")

    def _old_card(self, uid):
        """True for a card that was onboarded when key 3 still came from the card master key."""
        entry = self.state["cards"].get(uid.hex())
        return entry is not None and entry.get("scheme") != KEY_SCHEME

    def card_key(self, uid, key_no):
        base = bytes.fromhex(self.state["card_master_key"])
        if key_no == 3 and not self._old_card(uid):
            base = self.token_file_key()
        return _cmac(base, b"\x01" + uid + bytes([key_no]))

    def setup_text(self, role):
        """Contents of a setup QR for one new phone, with a new one-time invite. Holds no card key.

        Only the newest unused invite of each role is valid, so an older photographed QR is worthless.
        """
        self._need_keys()
        invites = self.state.setdefault("invites", {})
        for code in [c for c, i in invites.items() if i["phone"] is None and i["role"] == role]:
            del invites[code]
        code = os.urandom(messages.INVITE_SIZE).hex()
        invites[code] = {"role": role, "phone": None}
        self._save()
        return json.dumps({"ctfdemo": 5, "role": role, "team": TEAM, "pub": self.public_key().hex(),
                           "mk": messages.public_bytes(self.master_key()).hex(), "inv": code}, separators=(",", ":"))

    # --- grants -------------------------------------------------------------------------------

    def join(self, invite, phone):
        """Use an invite and return the phone's signed grant, or None if the invite is not valid.

        The same phone may ask again with the same invite: it may have missed the answer.
        """
        self._need_keys()
        entry = self.state.get("invites", {}).get(invite.hex())
        if entry is None or entry["phone"] not in (None, phone.hex()):
            return None
        if entry["phone"] is None:
            role = entry["role"]
            team = TEAM if role == messages.COLLECTOR else HUNTER_TEAM
            fields = messages.GRANT_FIELDS.pack(messages.GRANT_VERSION, team, role, int(time.time()), phone)
            entry["grant"] = (fields + messages.sign(self._grant_key(team), messages.grant_text(fields))).hex()
            entry["phone"] = phone.hex()
            self._save()
        return bytes.fromhex(entry["grant"])

    def grant_valid(self, grant):
        """Checks the signature only, not a list of phones: a Master that never saw it could do this."""
        fields = grant[:messages.GRANT_FIELDS.size]
        version, team, role, _, _ = messages.GRANT_FIELDS.unpack(fields)
        return ((version, team, role) in ((1, TEAM, messages.COLLECTOR), (1, HUNTER_TEAM, messages.HUNTER))
                and messages.signature_valid(self._grant_key(team).public_key(),
                                             grant[messages.GRANT_FIELDS.size:], messages.grant_text(fields)))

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

    def _change_status_settings(self, card, wanted):
        """Set who may write the status file, unless that is already right. Uses the main key."""
        current = status_settings(card)
        if current == wanted:
            return
        if current not in (FACTORY_SETTINGS, GAME_SETTINGS):
            raise CardError(f"the public file has unexpected settings ({current.hex()}); left alone")
        self._login(card, 0, key_versions(card)[0])
        card._secure(0x5F, bytes([STATUS_FILE]), wanted)
        if status_settings(card) != wanted:
            raise CardError("the settings of the public file were not changed")

    def found_url(self):
        return (self.state or {}).get("found_url", "")

    def set_found_url(self, url):
        """The web address for whoever finds a card. Raises if it is not one, or too long."""
        self._need_keys()
        self.state["found_url"] = found.check(url)
        self._save()
        self.say(f"Lost and found: {self.found_url() or 'no link'}. It is written on every card you onboard. "
                 "Onboard a card again to change its link")

    def _write_message(self, card, data):
        """Write the start of the public file of an NTAG424, the length last."""
        card.select()
        if card.read_public(STATUS_FILE, 0, len(data)) == data:
            return
        self._login(card, 3, key_versions(card)[3])
        card.write(STATUS_FILE, bytes(2))
        card.write(STATUS_FILE, data[2:], 2)
        card.write(STATUS_FILE, data[:2])
        card.select()
        if card.read_public(STATUS_FILE, 0, len(data)) != data:
            raise CardError("the link could not be read back")

    def _write_status(self, card, data):
        self._login(card, 3, key_versions(card)[3])
        card.write(STATUS_FILE, data, STATUS_OFFSET)
        if read_status(card) != tuple(data):
            raise CardError("the public status could not be read back")

    def _set_status(self, card, value):
        self._change_status_settings(card, GAME_SETTINGS)
        self._write_status(card, bytes([STATUS_FORMAT, TEAM, value]))

    def onboard(self, card):
        """Give the card its own keys. Safe to repeat: it continues where it was interrupted.

        All five keys are replaced, because key 2 can also read the token file. The main key goes
        last, so the known factory key gives access until everything else is done.
        """
        self._need_keys()
        uid = card.uid.hex()
        if ntag21x.is_tag(card):
            self._onboard_tag(card)
            return
        versions = key_versions(card)
        if versions == [ONBOARDED] * 5:
            self._refuse_old_card(card)
            carries = bool(self._read_token(card)[0])  # also checks that it is one of ours
            self._set_status(card, CARD_CARRIES if carries else CARD_EMPTY)
            if "factory_message" in self.state["cards"].get(uid, {}):  # otherwise it could not be put back
                self._write_message(card, found.for_ntag424(self.found_url()))
            self.say("This card is already onboarded; its public status and link are up to date")
            return
        if uid not in self.state["cards"]:
            if ONBOARDED in versions:
                raise CardError("this card has replaced keys that this Master doesn't know")
            self.state["cards"][uid] = {"factory_versions": versions, "scheme": KEY_SCHEME,
                                        "factory_status": bytes(read_status(card)).hex(),
                                        "factory_message": card.read_public(STATUS_FILE, 0, found.SIZE + 1).hex()}
            self._save()

        self._login(card, 3, versions[3])
        contents = card.read(FILE_NO, FILE_SIZE)
        if contents[0] != 0:
            raise CardError("the token file is not empty; card not onboarded")
        if contents != EMPTY:  # factory contents: 00 7E, then zeros
            card.write(FILE_NO, EMPTY)
            self.say("Cleared the token file")
        self._set_status(card, CARD_EMPTY)
        self._write_message(card, found.for_ntag424(self.found_url()))
        self.say("Public status set: any phone can read it, only game apps can change it")

        for key_no in (1, 2, 3, 4, 0):
            if versions[key_no] != ONBOARDED:
                self._change(card, key_no, FACTORY_KEY, self.card_key(card.uid, key_no), ONBOARDED)
                self.say(f"Key {key_no} replaced")
        self._login(card, 3, ONBOARDED)
        if card.read(FILE_NO, FILE_SIZE) != EMPTY:
            raise CardError("the token file is not empty after onboarding")
        self.say("Card onboarded: it now has its own keys")

    def _onboard_tag(self, card):
        """Prepare an NTAG213, 215 or 216. Safe to repeat; a token that is on it stays."""
        uid = card.uid.hex()
        ntag21x.check_usable(card)
        if uid not in self.state["cards"]:
            if ntag21x.team_of(card):
                raise CardError("this tag is a copy, or from another Master; restore it first to clear it")
            original = ntag21x.pages(card, ntag21x.FIRST, ntag21x.COUNT)
            self.state["cards"][uid] = {"kind": "ntag21x", "scheme": KEY_SCHEME, "original": original.hex()}
            self._save()
        if ntag21x.team_of(card) == TEAM:
            ntag21x.write_link(card, self.found_url())
            self.say(f"This {ntag21x.kind(card)[0]} is already onboarded; its link is up to date")
            return
        ntag21x.prepare(card, TEAM, self.found_url())
        self.say(f"{ntag21x.kind(card)[0]} onboarded")

    def _reset_tag(self, card):
        uid = card.uid.hex()
        saved = self.state["cards"].get(uid)
        if saved is None:
            if ntag21x.team_of(card):
                # Without a key anyone can write such a tag, so there is nothing to protect by refusing.
                ntag21x.check_usable(card)
                ntag21x.clear(card)
                self.say("This tag was a copy, or from another Master. It has been cleared and can be onboarded")
            else:
                self.say("This tag has nothing of the game on it")
            return
        ntag21x.restore(card, bytes.fromhex(saved["original"]))
        self.state["pending"].pop(uid, None)
        del self.state["cards"][uid]
        self._save()
        self.say(f"{ntag21x.kind(card)[0]} restored: its contents are as they were before")

    def reset(self, card):
        """Restore factory contents, keys and key versions. Safe to repeat. Removes any token.

        The main key goes first: the other keys can then still be found from their versions."""
        self._need_keys()
        uid = card.uid.hex()
        if ntag21x.is_tag(card):
            self._reset_tag(card)
            return
        versions = key_versions(card)
        if uid not in self.state["cards"]:
            if ONBOARDED in versions:
                raise CardError("this card was not onboarded by this Master")
            self.say("This card already has its factory keys")
            return
        # A known card with only factory keys: onboarding or restoring broke off, and the public file may still be changed.
        self._login(card, 3, versions[3])
        if ONBOARDED in versions or card.read(FILE_NO, 1) == b"\0":  # otherwise it holds something of another app
            card.write(FILE_NO, FACTORY_CONTENTS)
        self.state["pending"].pop(uid, None)
        self._save()
        saved = self.state["cards"][uid]
        if status_settings(card) != FACTORY_SETTINGS:
            if "factory_message" in saved:
                self._write_message(card, bytes.fromhex(saved["factory_message"]))
            self._write_status(card, bytes.fromhex(saved.get("factory_status", "000000")))
            self._change_status_settings(card, FACTORY_SETTINGS)
        original = saved["factory_versions"]
        for key_no in (0, 4, 3, 2, 1):
            if versions[key_no] == ONBOARDED:
                self._change(card, key_no, self.card_key(card.uid, key_no), FACTORY_KEY, original[key_no])
        for key_no in range(5):
            self._login(card, key_no, original[key_no])
        del self.state["cards"][uid]
        self._save()
        self.say("Card restored: factory contents, and all five factory keys work")

    def _refuse_old_card(self, card):
        if self._old_card(card.uid):
            raise CardError("this card was onboarded by an older version; restore it to factory first")

    def _read_token(self, card):
        """What the token file holds, as (token, receipt); empty bytes for what is not there."""
        if ntag21x.is_tag(card):
            if card.uid.hex() not in self.state["cards"] or ntag21x.team_of(card) != TEAM:
                raise CardError("this tag is not onboarded yet")
            contents = ntag21x.read_record(card)
        else:
            self._refuse_old_card(card)
            versions = key_versions(card)
            if versions != [ONBOARDED] * 5:
                raise CardError("this card is not onboarded yet")
            self._login(card, 3, ONBOARDED)
            contents = card.read(FILE_NO, FILE_SIZE)
        record = contents[1:1 + contents[0]]
        if len(record) not in (0, TOKEN_SIZE, RECEIPT_SIZE):
            raise CardError("the token file holds something unknown; left alone")
        return (b"", record) if len(record) == RECEIPT_SIZE else (record, b"")

    def load_token(self, card):
        """Issue one token. After an error the same token is retried, never a second one."""
        self._need_keys()
        uid = card.uid.hex()
        on_card, receipt = self._read_token(card)
        if receipt:  # keep it before the new token replaces it
            self.state.setdefault("receipts", {})[receipt.hex()] = int(time.time())
            self._save()
            self.say(f"Receipt on the card: {describe_receipt(receipt)} (signature not checked yet)")
        pending = bytes.fromhex(self.state["pending"].get(uid, ""))
        if on_card and on_card != pending:
            raise CardError(f"this card already carries a token ({describe_token(on_card)})")
        if not on_card:
            if not pending:
                self.state["counter"] += 1
                pending = self._sign_token(card.uid, self.state["counter"])
                self.state["pending"][uid] = pending.hex()
                self._save()  # before writing, so the number is never used twice
            if ntag21x.is_tag(card):
                ntag21x.write_token(card, pending)
            else:
                record = (bytes([len(pending)]) + pending).ljust(FILE_SIZE, b"\x00")
                card.write(FILE_NO, record)
                if card.read(FILE_NO, FILE_SIZE) != record:
                    raise CardError("the token could not be read back")
        if not ntag21x.is_tag(card):  # on a tag, the length itself is public
            self._set_status(card, CARD_CARRIES)
        del self.state["pending"][uid]
        self._save()
        self.say(f"Token loaded: {describe_token(pending)}")

    # --- hand-in ------------------------------------------------------------------------------

    def score(self):
        """Number of tokens (delivered, captured)."""
        roles = [t.get("role") for t in (self.state or {}).get("received", {}).values()]
        return roles.count(messages.COLLECTOR), roles.count(messages.HUNTER)

    def count_tokens(self, team, role, phone, tokens):
        """Count handed-in tokens, each number once. Returns a (team, counter, status) per token.

        Capture beats collect: a hunter's hand-in replaces an earlier one by a collector.
        """
        self._need_keys()
        received = self.state.setdefault("received", {})
        results = []
        for token in tokens:
            _, token_team, counter = struct.unpack(">BBI", token[:6])
            serial = f"{token_team}-{counter}"
            earlier = received.get(serial)
            own_token = token_team == team
            if not self._token_valid(token) or own_token != (role == messages.COLLECTOR):
                status = messages.REFUSED
            elif earlier is None or (role == messages.HUNTER and earlier.get("role") != messages.HUNTER):
                received[serial] = {"token": token.hex(), "phone": phone.hex(), "role": role,
                                    "at": int(time.time())}
                status = messages.COUNTED
            elif earlier["phone"] == phone.hex():
                status = messages.COUNTED  # the phone repeats itself because it missed the answer
            else:
                status = messages.ALREADY_COUNTED
            results.append((token_team, counter, status))
        self._save()
        return results

    def _token_valid(self, token):
        version, team, counter, *_ = FIELDS.unpack(token[:FIELDS.size])
        if not messages.signature_valid(self._signing_key().public_key(), token[FIELDS.size:], token[:FIELDS.size]):
            return False
        return version == TOKEN_VERSION and team == TEAM and 0 < counter <= self.state["counter"]

    def _sign_token(self, uid, counter):
        fields = FIELDS.pack(TOKEN_VERSION, TEAM, counter, int(time.time()), uid, 0, 0)
        return fields + messages.sign(self._signing_key(), fields)

    def show(self, card):
        if ntag21x.is_tag(card):
            if card.uid.hex() not in (self.state or {}).get("cards", {}):
                self.say(f"{ntag21x.kind(card)[0]}, not onboarded by this Master")
                return
            token, receipt = self._read_token(card)
            self.say(f"{ntag21x.kind(card)[0]}, onboarded, " + (f"carries a token: {describe_token(token)}" if token else
                                          f"carries a receipt: {describe_receipt(receipt)}" if receipt else "empty"))
            self.say(f"Lost and found: {ntag21x.read_link(card) or 'no link'}")
            return
        versions = key_versions(card)
        replaced = versions.count(ONBOARDED)
        if replaced == 0:
            self.say("Not onboarded: factory keys")
        elif replaced < 5:
            self.say(f"Onboarding was interrupted ({replaced} of 5 keys replaced); onboard it again to finish")
        else:
            self._need_keys()
            token, receipt = self._read_token(card)
            self.say(f"Onboarded, carries a token: {describe_token(token)}" if token
                     else f"Onboarded, carries a receipt: {describe_receipt(receipt)}" if receipt
                     else "Onboarded, empty")
            self.say(f"Public status, for any phone: {describe_status(read_status(card))}")
            self.say(f"Lost and found: {read_link(card) or 'no link'}")
