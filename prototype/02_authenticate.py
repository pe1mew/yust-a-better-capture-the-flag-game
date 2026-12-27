#!/usr/bin/env python3
"""Test 2: one AuthenticateEV2First login on an NTAG424 DNA with the all-zero factory key.

Changes no keys or files. Makes a single attempt: a wrong key counts as a failed login on the card.
"""
import os
import sys

from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
from smartcard.System import readers
from smartcard.util import toHexString

FACTORY_KEY = bytes(16)
KEY_NO = 0  # application master key
NDEF_APP = [0xD2, 0x76, 0x00, 0x00, 0x85, 0x01, 0x01]


def aes_cbc(key, data, encrypt):
    """AES-128-CBC with a zero IV, as the login exchange specifies."""
    cipher = Cipher(algorithms.AES(key), modes.CBC(bytes(16)))
    ctx = cipher.encryptor() if encrypt else cipher.decryptor()
    return ctx.update(data) + ctx.finalize()


def rotate_left(data):
    return data[1:] + data[:1]


def send(conn, label, apdu, expected):
    """Send one APDU; stop the test on any unexpected status word."""
    data, sw1, sw2 = conn.transmit(apdu)
    sw = sw1 << 8 | sw2
    print(f"  {label}: [{sw:04X}] {len(data)} bytes")
    if sw != expected:
        hint = " (wrong key: this is not the factory key)" if sw == 0x91AE else ""
        sys.exit(f"FAILED at {label}: status {sw:04X}, expected {expected:04X}{hint}")
    return bytes(data)


def main():
    picc = next((r for r in readers() if "PICC" in str(r)), None)
    if picc is None:
        sys.exit("No contactless reader found")
    conn = picc.createConnection()
    conn.connect()

    uid = send(conn, "UID", [0xFF, 0xCA, 0x00, 0x00, 0x00], 0x9000)
    print("  card:", toHexString(list(uid)))
    send(conn, "Select application", [0x00, 0xA4, 0x04, 0x0C, len(NDEF_APP), *NDEF_APP, 0x00], 0x9000)

    # Step 1: the card sends its random number, encrypted with the key.
    challenge = send(conn, "Login step 1", [0x90, 0x71, 0x00, 0x00, 0x02, KEY_NO, 0x00, 0x00], 0x91AF)
    if len(challenge) != 16:
        sys.exit(f"FAILED: expected a 16-byte challenge, got {len(challenge)}")
    rnd_b = aes_cbc(FACTORY_KEY, challenge, encrypt=False)

    # Step 2: prove we know the key, and challenge the card in return.
    rnd_a = os.urandom(16)
    answer = aes_cbc(FACTORY_KEY, rnd_a + rotate_left(rnd_b), encrypt=True)
    reply = send(conn, "Login step 2", [0x90, 0xAF, 0x00, 0x00, len(answer), *answer, 0x00], 0x9100)

    # Reply is TI(4) + RndA rotated(16) + PDcap2(6) + PCDcap2(6).
    plain = aes_cbc(FACTORY_KEY, reply, encrypt=False)
    if plain[4:20] != rotate_left(rnd_a):
        sys.exit("FAILED: the card did not prove it knows the key")
    print("PASS: card and reader both proved they know the all-zero factory key")
    conn.disconnect()


if __name__ == "__main__":
    main()
