"""Lost and found: a link on the card for whoever finds it, which any phone shows without the app.

A standard NFC message (NDEF) with one web address; see CONTRACT.md section 9.
"""
from ntag424 import CardError

PREFIXES = ((0x02, "https://www."), (0x04, "https://"))  # these take one byte on the card
ROOM = 36  # characters after the prefix: what fits in pages 4 to 14 of an NTAG213
SIZE = 44  # bytes on an NTAG21x, and on an NTAG424 after the length


def check(url):
    """Returns the address as it goes on the card, or raises with what is wrong. Empty means no link."""
    url = url.strip()
    if not url:
        return ""
    if url.lower().startswith("http://"):
        raise CardError("the address must start with https://")
    if not url.lower().startswith("https://"):
        url = "https://" + url
    host = url[8:].split("/")[0]
    if "." not in host.strip(".") or any(not 33 <= ord(char) <= 126 for char in url):
        raise CardError("this is not a web address, for example https://example.org/ctf")
    _, rest = _split(url)
    if len(rest) > ROOM:
        raise CardError(f"the address is {len(rest) - ROOM} characters too long for the card")
    return url


def _split(url):
    return next((code, url[len(prefix):]) for code, prefix in PREFIXES if url.lower().startswith(prefix))


def _message(url):
    code, rest = _split(url)
    payload = bytes([code]) + rest.encode("ascii")
    return bytes([0xD1, 0x01, len(payload), 0x55]) + payload


def for_ntag21x(url):
    """Pages 4 to 14."""
    message = _message(url) if url else b""
    return (b"\x03" + bytes([len(message)]) + message + b"\xFE").ljust(SIZE, b"\0")


def for_ntag424(url):
    """Start of file 2."""
    message = _message(url) if url else b""
    return (len(message).to_bytes(2) + message).ljust(SIZE + 1, b"\0")


def read(message):
    """The address in an NFC message, or an empty text if there is none that the game wrote."""
    if len(message) < 5 or message[:2] != b"\xD1\x01" or message[3] != 0x55 or len(message) < 4 + message[2]:
        return ""
    prefix = dict(PREFIXES).get(message[4])
    return prefix + message[5:4 + message[2]].decode("ascii", "replace") if prefix else ""
