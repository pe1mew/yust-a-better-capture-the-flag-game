"""Software NTAG424 DNA for tests. It decrypts and checks every command itself, and can cut the
connection before or after any command. Run as a program, it serves APDUs in hex over a pipe."""
import os
import sys
import zlib
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from smartcard.Exceptions import CardConnectionException  # noqa: E402

from ntag424 import _aes_cbc, _cmac, _pad, _unpad  # noqa: E402

FACTORY_FILE = b"\x00\x7E" + bytes(126)


class SimCard:
    def __init__(self, uid="04112233445566"):
        self.uid = bytes.fromhex(uid)
        self.keys, self.versions = [bytes(16)] * 5, [1] * 5
        # Something that another app left on the card, as was found on a real one.
        old = b"\x00\x0B\xD1\x01\x07T\x02nlTest" + b"and more"
        self.files = {2: old.ljust(256, b"\0"), 3: FACTORY_FILE}
        self.settings = {2: bytes.fromhex("00E0EE"), 3: bytes.fromhex("033023")}
        self.auth = None
        self.count, self.cut, self.cut_after, self.failed_logins = 0, None, False, 0

    @property
    def file(self):
        return self.files[3]

    @file.setter
    def file(self, data):
        self.files[3] = data

    def _may(self, n, write):
        """True if the current login may read or write file n; None stands for no login."""
        _, first, second = self.settings[n]
        return (self.auth if self.auth is not None else 0xE) in (first >> 4, second & 15 if write else second >> 4)

    def _access(self, write, header, data=b""):
        """Read or write part of a file. Returns (data, status word)."""
        n, offset = header[0], int.from_bytes(header[1:4], "little")
        end = offset + int.from_bytes(header[4:7], "little")
        if not self._may(n, write):
            return b"", 0x919D
        if end > len(self.files[n]) or (write and len(data) != end - offset):
            return b"", 0x91BE
        if write:
            self.files[n] = self.files[n][:offset] + data + self.files[n][end:]
        return (b"" if write else self.files[n][offset:end]), 0x9100

    def connect(self, **_):
        self.auth = None

    def disconnect(self):
        self.auth = None

    def getATR(self):
        return [0x3B, 0x81, 0x80, 0x01, 0x80, 0x80]

    def transmit(self, apdu):
        self.count += 1
        if self.cut == self.count and not self.cut_after:
            self.auth = None
            raise CardConnectionException("cut before")
        data, sw = self._handle(bytes(apdu))
        if self.cut == self.count:
            self.auth = None
            raise CardConnectionException("cut after")
        return list(data), sw >> 8, sw & 255

    def _mac(self, data):
        return _cmac(self.k_mac, data)[1::2]

    def _count(self):
        return self.ctr.to_bytes(2, "little")

    def _iv(self, label):
        return _aes_cbc(self.k_enc, bytes(16), label + self.ti + self._count() + bytes(8), True)

    def _handle(self, a):
        if a[0] == 0xFF:
            return self.uid, 0x9000
        if a[0] == 0x00:
            self.auth = None
            return b"", 0x9000
        cmd, data = a[1], a[5:5 + a[4]]
        if len(a) != 5 + a[4] + 1:
            return b"", 0x917E
        if cmd == 0x71:
            self.auth, self.login_key, self.b = None, data[0], os.urandom(16)
            return _aes_cbc(self.keys[data[0]], bytes(16), self.b, True), 0x91AF
        if cmd == 0xAF:
            return self._finish_login(data)
        if cmd == 0x64 and self.auth is None:
            return bytes([self.versions[data[0]]]), 0x9100
        if cmd == 0xF5 and self.auth is None:
            n = data[0]
            return b"\0" + self.settings[n] + len(self.files[n]).to_bytes(3, "little"), 0x9100
        if cmd in (0xAD, 0x8D) and self.auth is None:
            return self._access(cmd == 0x8D, data[:7], data[7:])
        if self.auth is None:
            return b"", 0x91AE
        body, mac = data[:-8], data[-8:]
        if mac != self._mac(bytes([cmd]) + self._count() + self.ti + body):
            self.auth = None
            return b"", 0x911E
        out = b""
        if cmd == 0x64:
            out = bytes([self.versions[body[0]]])
            self.ctr += 1
        elif cmd == 0xC4:
            if self.auth != 0:
                return b"", 0x919D
            plain, n = _unpad(_aes_cbc(self.k_enc, self._iv(b"\xA5\x5A"), body[1:], False)), body[0]
            if n == 0:
                self.keys[0], self.versions[0], self.auth = plain[:16], plain[16], None
                return b"", 0x9100
            new = bytes(x ^ y for x, y in zip(plain[:16], self.keys[n]))
            if (~zlib.crc32(new) & 0xFFFFFFFF).to_bytes(4, "little") != plain[17:]:
                return b"", 0x911E
            self.keys[n], self.versions[n] = new, plain[16]
            self.ctr += 1
        elif cmd == 0x5F:
            n = body[0]
            if self.auth != self.settings[n][1] & 15:
                return b"", 0x919D
            self.settings[n] = _unpad(_aes_cbc(self.k_enc, self._iv(b"\xA5\x5A"), body[1:], False))
            self.ctr += 1
        elif cmd in (0xAD, 0x8D):
            if self.settings[body[0]][0] != 3:
                return b"", 0x919D  # not in encrypted mode; the demo never does this
            plain = b""
            if cmd == 0x8D:
                plain = _unpad(_aes_cbc(self.k_enc, self._iv(b"\xA5\x5A"), body[7:], False))
            data, sw = self._access(cmd == 0x8D, body[:7], plain)
            if sw != 0x9100:
                return b"", sw
            self.ctr += 1
            if cmd == 0xAD:
                out = _aes_cbc(self.k_enc, self._iv(b"\x5A\xA5"), _pad(data), True)
        else:
            return b"", 0x911C
        return out + self._mac(b"\x00" + self._count() + self.ti + out), 0x9100

    def _finish_login(self, data):
        key = self.keys[self.login_key]
        plain = _aes_cbc(key, bytes(16), data, False)
        a, b = plain[:16], self.b
        if plain[16:] != b[1:] + b[:1]:
            self.failed_logins += 1
            return b"", 0x91AE
        self.ti, self.ctr, self.auth = os.urandom(4), 0, self.login_key
        mix = a[:2] + bytes(x ^ y for x, y in zip(a[2:8], b[:6])) + b[6:] + a[8:]
        self.k_enc = _cmac(key, bytes.fromhex("A55A00010080") + mix)
        self.k_mac = _cmac(key, bytes.fromhex("5AA500010080") + mix)
        return _aes_cbc(key, bytes(16), self.ti + a[1:] + a[:1] + bytes(12), True), 0x9100


class SimTag:
    """Software NTAG213, 215 or 216, for the reader and for a phone. Like the real tag it erases a page before it
    writes it, so a connection can also break off with the page all zeros (cut_after="erased")."""

    SIZES = {213: (45, 0x12, 41), 215: (135, 0x3E, 131), 216: (231, 0x6D, 227)}

    def __init__(self, uid="04AA11BB22CC33", kind=215):
        self.uid = bytes.fromhex(uid)
        count, size, settings = self.SIZES[kind]
        self.memory = bytearray(4 * count)
        self.memory[12:16] = bytes([0xE1, 0x10, size, 0])
        text = b"\x03\x60\xD1\x01\x5CT\x02en" + b"something from before the game, right through its pages"
        self.memory[16:16 + 4 * 35] = text.ljust(4 * 35, b".")
        self.memory[4 * settings:4 * settings + 8] = bytes.fromhex("040000FF00050000")
        self.count, self.cut, self.cut_after, self.auth, self.written = 0, None, False, None, set()

    def connect(self, **_):
        pass

    def disconnect(self):
        pass

    def getATR(self):
        return list(bytes.fromhex("3B8F8001804F0CA000000306030003000000006A")[:20])

    def _write(self, page, data):
        self.written.add(page)
        if self.cut == self.count and self.cut_after == "erased":
            data = bytes(4)
        self.memory[4 * page:4 * page + 4] = data

    def _begin(self):
        self.count += 1
        if self.cut == self.count and not self.cut_after:
            raise CardConnectionException("cut before")

    def _end(self):
        if self.cut == self.count:
            raise CardConnectionException("cut after")

    def transmit(self, apdu):
        """Commands of the reader."""
        a = bytes(apdu)
        self._begin()
        data, sw = b"", 0x9000
        if a[1] == 0xCA:
            data = self.uid
        elif a[1] == 0xB0:
            data = bytes((self.memory + self.memory)[4 * a[3]:4 * a[3] + a[4]])
        elif a[1] == 0xD6:
            self._write(a[3], a[5:9])
        else:
            raise CardConnectionException("a tag doesn't know this command")
        self._end()
        return list(data), sw >> 8, sw & 255

    def phone(self, command):
        """Commands as a phone sends them, straight to the tag."""
        self._begin()
        if command[0] == 0x30:
            reply = bytes((self.memory + self.memory)[4 * command[1]:4 * command[1] + 16])
        elif command[0] == 0xA2:
            self._write(command[1], command[2:6])
            reply = b"\x0A"
        else:
            raise CardConnectionException("unknown command")
        self._end()
        return reply
