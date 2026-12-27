#!/usr/bin/env python3
"""Read-only card inventory: card_inventory.py A1 A2 A3 ...

Asks for each card in turn and adds it to inventory/cards.csv. Labels already in that file are
skipped, so an interrupted run can be continued. Never logs in to a card or writes to it.
"""
import csv
import sys
import time
from pathlib import Path

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec, utils
from smartcard.Exceptions import NoCardException, SmartcardException
from smartcard.util import toHexString

from ntag424 import CardError, Ntag424

INVENTORY = Path(__file__).parent / "inventory" / "cards.csv"
COLUMNS = ["label", "uid", "type", "nxp_signature", "produced", "hardware", "software",
           "file3_access", "atr", "read_at"]
WAIT_SECONDS = 600

# NXP's public key for the originality signature of NTAG424 DNA (application note AN12196).
NXP_KEY = bytes.fromhex("048A9B380AF2EE1B98DC417FECC263F8449C7625CECE82D9B916C992DA"
                        "209D68422B81EC20B65A66B5102A61596AF3379200599316A00A1410")
STORAGE_CARDS = {0x0001: "MIFARE Classic 1K", 0x0002: "MIFARE Classic 4K",
                 0x0003: "MIFARE Ultralight or NTAG21x", 0x0026: "MIFARE Mini"}
NTAG21X_SIZES = {0x12: "NTAG213", 0x3E: "NTAG215", 0x6D: "NTAG216"}


def signature_valid(uid, signature):
    """The signature is made over the bare UID, so pad it to the size of a hash."""
    r, s = (int.from_bytes(part) for part in (signature[:28], signature[28:]))
    try:
        ec.EllipticCurvePublicKey.from_encoded_point(ec.SECP224R1(), NXP_KEY).verify(
            utils.encode_dss_signature(r, s), uid.rjust(28, b"\x00"),
            ec.ECDSA(utils.Prehashed(hashes.SHA224())))
        return True
    except InvalidSignature:
        return False


def describe_memory_card(card, atr):
    """Name a simple memory card from the type the reader reports in the ATR."""
    name = STORAGE_CARDS.get(atr[13] << 8 | atr[14], "unknown storage card")
    if name.endswith("NTAG21x"):
        try:
            capability = card._send([0xFF, 0xB0, 0x00, 0x03, 0x04], 0x9000)
            name = NTAG21X_SIZES.get(capability[2], name)
        except CardError:
            pass
    return name


def describe(card):
    atr = card.conn.getATR()
    info = {"uid": card.uid.hex(" ").upper(), "atr": toHexString(atr)}
    if len(atr) >= 15 and atr[5] == 0x4F:
        # These cards don't know the commands below: sending them breaks the connection.
        return info | {"type": describe_memory_card(card, atr)}
    try:
        hardware = card._send([0x90, 0x60, 0x00, 0x00, 0x00], 0x91AF)
        software = card._send([0x90, 0xAF, 0x00, 0x00, 0x00], 0x91AF)
        production = card._send([0x90, 0xAF, 0x00, 0x00, 0x00], 0x9100)
    except CardError:
        return info | {"type": "unknown smart card"}

    vendor, kind, subtype, major, minor = hardware[:5]
    if (vendor, kind, major) == (0x04, 0x04, 0x30):
        name = "NTAG424 DNA TagTamper" if subtype == 0x08 else "NTAG424 DNA"
    else:
        name = f"other NXP-style card (type {kind:02X}, version {major:02X})"
    info |= {
        "type": name,
        "hardware": f"{major:X}.{minor:X}",
        "software": f"{software[3]:X}.{software[4]:X}",
        "produced": f"20{production[13]:02X} week {production[12]:02X}",
    }
    if name.startswith("NTAG424"):
        signature, sw1, sw2 = card.conn.transmit([0x90, 0x3C, 0x00, 0x00, 0x01, 0x00, 0x00])
        if len(signature) != 56:
            info["nxp_signature"] = f"not readable ({sw1:02X}{sw2:02X})"
        else:
            info["nxp_signature"] = "valid" if signature_valid(card.uid, bytes(signature)) else "NOT VALID"
        try:
            card.select()
            s = card.file_settings(3)
            info["file3_access"] = (f"R{s['read_key']:X} W{s['write_key']:X} "
                                    f"RW{s['rw_key']:X} C{s['change_key']:X}")
        except CardError as exc:
            info["file3_access"] = f"not readable ({exc})"
    return info


def read_card():
    """Wait for a card and describe it. Retries while it is still being put down."""
    deadline = time.monotonic() + WAIT_SECONDS
    while True:
        card = None
        try:
            card = Ntag424(wait=WAIT_SECONDS)
            return describe(card)
        except (CardError, SmartcardException) as exc:
            if time.monotonic() > deadline:
                raise SystemExit(f"STOPPED: {exc}")
            print(f"  trying again: {exc}", flush=True)
        finally:
            if card:
                card.close()
        time.sleep(0.3)


def wait_until_empty(message):
    """Two empty checks in a row, so a brief dropout doesn't count as removal."""
    misses, told = 0, False
    while misses < 2:
        card = None
        try:
            card = Ntag424(wait=0)
            misses = 0
        except (CardError, SmartcardException) as exc:
            misses = misses + 1 if "no card" in str(exc) or isinstance(exc, NoCardException) else 0
        finally:
            if card:
                card.close()
        if misses == 0 and not told:
            print(message, flush=True)
            told = True
        time.sleep(0.3)


def load():
    if not INVENTORY.exists():
        return []
    with INVENTORY.open(newline="") as handle:
        return list(csv.DictReader(handle))


def save(rows):
    INVENTORY.parent.mkdir(exist_ok=True)
    with INVENTORY.open("w", newline="") as handle:
        writer = csv.DictWriter(handle, COLUMNS, restval="")
        writer.writeheader()
        writer.writerows(rows)


def main(labels):
    rows = load()
    wait_until_empty("Take the card off the reader first")
    for label in labels:
        if any(row["label"] == label for row in rows):
            print(f"{label}: already in the inventory, skipped")
            continue
        while True:
            print(f"\a\nPut card {label} on the reader", flush=True)
            info = read_card()
            known = next((row["label"] for row in rows if row["uid"] == info["uid"]), None)
            if known is None:
                break
            print(f"  This is the same card as {known}; it was not added as {label}")
            wait_until_empty("  Take it off")
        rows.append({"label": label, **info, "read_at": time.strftime("%Y-%m-%d %H:%M:%S")})
        save(rows)
        print(f"  {label}: {info['uid']}  {info['type']}", flush=True)
        print(f"     NXP signature: {info.get('nxp_signature', 'not checked')}, "
              f"produced: {info.get('produced', 'unknown')}")
        wait_until_empty(f"  Saved. Take {label} off")
    print(f"\nDONE: {len(rows)} cards in {INVENTORY.parent.name}/{INVENTORY.name}")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    try:
        main(sys.argv[1:])
    except KeyboardInterrupt:
        sys.exit("\nStopped; run it again to continue")
