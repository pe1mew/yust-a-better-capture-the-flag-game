#!/usr/bin/env python3
"""Test 1 (read-only): identify the reader and the card on it. Never writes to the card."""
import sys

from smartcard.scard import SCARD_CTL_CODE, SCARD_LEAVE_CARD, SCARD_SHARE_DIRECT
from smartcard.System import readers
from smartcard.util import toHexString


def send(conn, label, apdu):
    """Send one APDU, print the exchange, return (data, status word)."""
    try:
        data, sw1, sw2 = conn.transmit(apdu)
    except Exception as exc:
        print(f"  {label}: error: {exc}")
        return [], 0
    print(f"  {label}: [{sw1:02X}{sw2:02X}] {toHexString(data)}")
    return data, sw1 << 8 | sw2


def show_firmware(reader):
    """Ask the reader for its firmware version. Needs CCID escape commands to be allowed."""
    conn = reader.createConnection()
    try:
        conn.connect(mode=SCARD_SHARE_DIRECT, disposition=SCARD_LEAVE_CARD)
        reply = conn.control(SCARD_CTL_CODE(1), [0xE0, 0x00, 0x00, 0x18, 0x00])
        print("  firmware:", bytes(reply[5:]).decode("ascii", "replace"))
    except Exception as exc:
        print("  firmware: not available:", exc)
    finally:
        conn.disconnect()


def main():
    found = readers()
    print("Readers:", [str(r) for r in found])
    picc = next((r for r in found if "PICC" in str(r)), found[0] if found else None)
    if picc is None:
        sys.exit("No reader found (is pcscd running?)")

    print("Reader:", picc)
    show_firmware(picc)

    conn = picc.createConnection()
    try:
        conn.connect()
    except Exception as exc:
        sys.exit(f"No card: {exc}")

    print("Card:")
    print("  ATR:", toHexString(conn.getATR()))
    send(conn, "UID", [0xFF, 0xCA, 0x00, 0x00, 0x00])
    send(conn, "ATS", [0xFF, 0xCA, 0x01, 0x00, 0x00])

    # DESFire-style GetVersion: answered by NTAG424 DNA and DESFire in three parts.
    version = []
    part, sw = send(conn, "GetVersion 1", [0x90, 0x60, 0x00, 0x00, 0x00])
    version += part
    for n in (2, 3):
        if sw != 0x91AF:
            break
        part, sw = send(conn, f"GetVersion {n}", [0x90, 0xAF, 0x00, 0x00, 0x00])
        version += part

    if not version:
        # Type 2 tags (NTAG21x, Ultralight): the first pages hold UID, lock bytes and CC.
        send(conn, "Pages 0-3", [0xFF, 0xB0, 0x00, 0x00, 0x10])
    conn.disconnect()


if __name__ == "__main__":
    main()
