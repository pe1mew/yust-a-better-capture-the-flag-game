"""Minimal NTAG424 DNA access: login plus encrypted (CommMode.Full) file read and write.

Prototype code. It has no command that can change keys or access settings.
"""
import os
import time

from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
from cryptography.hazmat.primitives.cmac import CMAC
from smartcard.Exceptions import CardConnectionException, NoCardException, SmartcardException
from smartcard.System import readers

NDEF_APP = [0xD2, 0x76, 0x00, 0x00, 0x85, 0x01, 0x01]


class CardError(Exception):
    pass


def _aes_cbc(key, iv, data, encrypt):
    cipher = Cipher(algorithms.AES(key), modes.CBC(iv))
    ctx = cipher.encryptor() if encrypt else cipher.decryptor()
    return ctx.update(data) + ctx.finalize()


def _cmac(key, data):
    mac = CMAC(algorithms.AES(key))
    mac.update(data)
    return mac.finalize()


def _short_mac(key, data):
    """The card sends only every second byte of the CMAC."""
    return _cmac(key, data)[1::2]


def _pad(data):
    data += b"\x80"
    return data + bytes(-len(data) % 16)


def _unpad(data):
    body = data.rstrip(b"\x00")
    if not body.endswith(b"\x80"):
        raise CardError("bad padding in card response")
    return body[:-1]


def _u24(n):
    return n.to_bytes(3, "little")


class Ntag424:
    def __init__(self, wait=15):
        picc = next((r for r in readers() if "PICC" in str(r)), None)
        if picc is None:
            raise CardError("no contactless reader found")
        self.conn = picc.createConnection()
        deadline = time.monotonic() + wait
        while True:
            try:
                self.conn.connect()
                break
            except (NoCardException, CardConnectionException):
                if time.monotonic() > deadline:
                    raise CardError("no card on the reader") from None
                time.sleep(0.2)
        try:
            self.uid = self._send([0xFF, 0xCA, 0x00, 0x00, 0x00], 0x9000)
        except Exception:
            self.close()
            raise

    def close(self):
        """Release the card. Do this before reconnecting: closing resets the card, so a late
        close (such as by garbage collection) would break a newer connection."""
        try:
            self.conn.disconnect()
        except SmartcardException:
            pass  # the card is already gone

    def _send(self, apdu, expected):
        data, sw1, sw2 = self.conn.transmit(list(apdu))
        sw = sw1 << 8 | sw2
        if sw != expected:
            raise CardError(f"status {sw:04X}, expected {expected:04X} (command {apdu[1]:02X})")
        return bytes(data)

    def _native(self, cmd, data, expected=0x9100):
        return self._send([0x90, cmd, 0x00, 0x00, len(data), *data, 0x00], expected)

    def select(self):
        self._send([0x00, 0xA4, 0x04, 0x0C, len(NDEF_APP), *NDEF_APP, 0x00], 0x9000)

    def file_settings(self, file_no):
        """Read a file's settings. Call before login: the reply is then plain."""
        raw = self._native(0xF5, [file_no])
        return {
            "comm_mode": raw[1] & 0x03,
            "rw_key": raw[2] >> 4,
            "change_key": raw[2] & 0x0F,
            "read_key": raw[3] >> 4,
            "write_key": raw[3] & 0x0F,
            "size": int.from_bytes(raw[4:7], "little"),
        }

    def login(self, key_no, key):
        """AuthenticateEV2First, a single attempt, then derive the session keys."""
        challenge = self._native(0x71, [key_no, 0x00], 0x91AF)
        b = _aes_cbc(key, bytes(16), challenge, encrypt=False)
        a = os.urandom(16)
        answer = _aes_cbc(key, bytes(16), a + b[1:] + b[:1], encrypt=True)
        plain = _aes_cbc(key, bytes(16), self._native(0xAF, answer), encrypt=False)
        if plain[4:20] != a[1:] + a[:1]:
            raise CardError("card did not prove it knows the key")
        self.ti = plain[:4]
        self.counter = 0
        mix = a[:2] + bytes(x ^ y for x, y in zip(a[2:8], b[:6])) + b[6:] + a[8:]
        self.k_enc = _cmac(key, bytes.fromhex("A55A00010080") + mix)
        self.k_mac = _cmac(key, bytes.fromhex("5AA500010080") + mix)

    def _iv(self, label):
        block = label + self.ti + self.counter.to_bytes(2, "little") + bytes(8)
        return _aes_cbc(self.k_enc, bytes(16), block, encrypt=True)

    def _mac(self, first, body):
        return _short_mac(self.k_mac, first + self.counter.to_bytes(2, "little") + self.ti + body)

    def _secure(self, cmd, header, data=b""):
        """Send a command in CommMode.Full and return the verified, decrypted reply."""
        body = header
        if data:
            body += _aes_cbc(self.k_enc, self._iv(b"\xA5\x5A"), _pad(data), encrypt=True)
        reply = self._native(cmd, body + self._mac(bytes([cmd]), body))
        self.counter += 1
        encrypted, mac = reply[:-8], reply[-8:]
        if mac != self._mac(b"\x00", encrypted):
            raise CardError("card response failed its integrity check")
        if not encrypted:
            return b""
        return _unpad(_aes_cbc(self.k_enc, self._iv(b"\x5A\xA5"), encrypted, encrypt=False))

    def read_public(self, file_no, offset, length):
        """Read from a file that is open to everyone. Needs no login; call select() first."""
        return self._native(0xAD, bytes([file_no]) + _u24(offset) + _u24(length))

    def read(self, file_no, length):
        data = self._secure(0xAD, bytes([file_no]) + _u24(0) + _u24(length))
        if len(data) != length:
            raise CardError(f"read {len(data)} bytes, expected {length}")
        return data

    def write(self, file_no, data, offset=0):
        self._secure(0x8D, bytes([file_no]) + _u24(offset) + _u24(len(data)), data)
