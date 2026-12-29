"""NTAG215 as a fallback card. Cheaper than the NTAG424 DNA, and without its protection: anyone with an NFC
app can read, copy or erase what is on it. The token's signature and the Master's count still hold.

Layout, see CONTRACT.md section 7: page 63 says that this is a game card and of which team, page 64 (the
marker) holds the length of the token, and pages 65 to 87 the token. A tag erases a page before it writes it,
so a write that breaks off can leave zeros. That is why length 0 means empty, and why the marker is written
last when loading and is the only page that changes when emptying.
"""
from ntag424 import CardError

GAME, MARKER, BODY, BODY_PAGES = 63, 64, 65, 23
FIRST, COUNT = GAME, 2 + BODY_PAGES  # all pages that the game uses
CAPABILITY_NTAG215 = 0x3E
NO_TOKEN = bytes(4)


def is_tag(card):
    """True for an NTAG215. Raises for other simple memory cards; False for smart cards."""
    atr = bytes(card.conn.getATR())
    if len(atr) < 15 or atr[5] != 0x4F:
        return False
    if atr[13:15] != b"\x00\x03" or pages(card, 3, 1)[2] != CAPABILITY_NTAG215:
        raise CardError("this kind of card is not suitable for the game")
    return True


def pages(card, first, count):
    data = b""
    while len(data) < 4 * count:
        data += card._send([0xFF, 0xB0, 0x00, first + len(data) // 4, 0x10], 0x9000)
    return data[:4 * count]


def _write(card, first, data):
    for offset in range(0, len(data), 4):
        page = first + offset // 4
        if not FIRST <= page < FIRST + COUNT:
            raise ValueError("the game never writes there: it could lock the tag for good")
        card._send([0xFF, 0xD6, 0x00, page, 0x04, *data[offset:offset + 4]], 0x9000)
    if pages(card, first, len(data) // 4) != data:
        raise CardError("the tag did not store what was written")


def check_usable(card):
    if pages(card, 2, 1)[2:] != b"\0\0" or pages(card, 130, 1)[:3] != bytes(3):
        raise CardError("this tag is locked, at least in part; it can't be used")
    if pages(card, 131, 1)[3] != 0xFF:
        raise CardError("this tag has a password; it can't be used")


def team_of(card):
    """Team of a game tag, or 0 if the tag was not prepared for the game."""
    page = pages(card, GAME, 1)
    return page[3] if page[:3] == b"CF\x01" else 0


def prepare(card, team):
    _write(card, MARKER, NO_TOKEN)
    _write(card, GAME, b"CF\x01" + bytes([team]))  # last: until then it is not a game card


def read_record(card):
    """The length byte and what follows, like the token file of an NTAG424."""
    data = pages(card, MARKER, 1 + BODY_PAGES)
    return data[:1] + data[4:] if data[0] else bytes(1)


def write_token(card, token):
    _write(card, MARKER, NO_TOKEN)
    _write(card, BODY, token.ljust(4 * BODY_PAGES, b"\0"))
    _write(card, MARKER, bytes([len(token), 0, 0, 0]))


def clear(card):
    """Remove everything of the game from a tag whose original contents are not known, such as a copy."""
    _write(card, MARKER, NO_TOKEN)
    _write(card, BODY, bytes(4 * BODY_PAGES))
    _write(card, GAME, bytes(4))  # last: until then it can be recognised, so clearing can be repeated


def restore(card, original):
    """Put the pages of the game back as they were. Empties the tag first."""
    _write(card, MARKER, NO_TOKEN)
    _write(card, BODY, original[8:])
    _write(card, MARKER, original[4:8])
    _write(card, GAME, original[:4])
