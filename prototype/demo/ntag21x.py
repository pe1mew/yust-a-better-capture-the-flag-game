"""NTAG213, 215 and 216 as game cards. Cheaper than the NTAG424 DNA, and without its protection: anyone with
an NFC app can read, copy or erase what is on it. The token's signature and the Master's count still hold.

These tags work the same and differ only in size, so the game uses pages that all of them have. Layout, see
CONTRACT.md section 7: page 15 says that this is a game card and of which team, page 16 (the marker) holds the
length of the token, and pages 17 to 39 the token. A tag erases a page before it writes it, so a write that breaks
off can leave zeros. That is why length 0 means empty, and why the marker is written last when loading and is the
only page that changes when emptying.
"""
import found
from ntag424 import CardError

GAME, MARKER, BODY, BODY_PAGES = 15, 16, 17, 23
MESSAGE, MESSAGE_PAGES = 4, 11  # the text or link that any phone shows
FIRST, COUNT = MESSAGE, 36  # pages 4 to 39: saved before the game, and put back after it
NO_TOKEN = bytes(4)
NO_MESSAGE = bytes.fromhex("0300FE00")
MARK = b"CF\x02"  # 2: the layout with the token from page 17. The first one had it from page 65
# Size as the tag gives it on page 3: name, page with the locks, page with the settings.
KINDS = {0x12: ("NTAG213", 40, 41), 0x3E: ("NTAG215", 130, 131), 0x6D: ("NTAG216", 226, 227)}
OTHERS = {b"\x00\x01": "MIFARE Classic 1K", b"\x00\x02": "MIFARE Classic 4K", b"\x00\x26": "MIFARE Mini"}


def is_tag(card):
    """True for an NTAG213, 215 or 216. Raises for other simple memory cards; False for smart cards."""
    atr = bytes(card.conn.getATR())
    if len(atr) < 15 or atr[5] != 0x4F:
        return False
    if atr[13:15] == b"\x00\x03" and pages(card, 3, 1)[2] in KINDS:
        return True
    name = OTHERS.get(atr[13:15], "an unknown kind of tag")
    raise CardError(f"this is {name}; the game uses NTAG424 DNA, or NTAG213, 215 and 216")


def kind(card):
    return KINDS[pages(card, 3, 1)[2]]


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
    name, locks, settings = kind(card)
    if pages(card, 2, 1)[2:] != b"\0\0" or pages(card, locks, 1)[:3] != bytes(3):
        raise CardError(f"this {name} is locked, at least in part; it can't be used")
    if pages(card, settings, 1)[3] != 0xFF:
        raise CardError(f"this {name} has a password, or is not a real {name}; it can't be used")


def team_of(card):
    """Team of a game tag, or 0 if the tag was not prepared for the game."""
    page = pages(card, GAME, 1)
    return page[3] if page[:3] == MARK else 0


def read_link(card):
    data = pages(card, MESSAGE, MESSAGE_PAGES)
    return found.read(data[2:2 + data[1]]) if data[0] == 3 else ""


def write_link(card, url):
    """The link for whoever finds the card, or no message at all: an old text may run through our pages."""
    data = found.for_ntag21x(url)
    if pages(card, MESSAGE, MESSAGE_PAGES) == data:
        return
    _write_message(card, data)


def _write_message(card, data):
    _write(card, MESSAGE, NO_MESSAGE)  # so that a write that breaks off never leaves half a link
    _write(card, MESSAGE + 1, data[4:])
    _write(card, MESSAGE, data[:4])


def prepare(card, team, url=""):
    _write(card, MARKER, NO_TOKEN)
    write_link(card, url)
    _write(card, GAME, MARK + bytes([team]))  # last: until then it is not a game card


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
    _write(card, MESSAGE, NO_MESSAGE)  # whatever text was there, the game has written through it
    _write(card, GAME, bytes(4))  # last: until then it can be recognised, so clearing can be repeated


def restore(card, original):
    """Put pages 4 to 39 back as they were. Empties the tag first."""
    part = lambda page, count=1: original[4 * (page - FIRST):4 * (page - FIRST + count)]  # noqa: E731
    _write(card, MARKER, NO_TOKEN)
    _write(card, BODY, part(BODY, BODY_PAGES))
    _write(card, GAME, part(GAME))
    _write(card, MARKER, part(MARKER))
    _write_message(card, part(MESSAGE, MESSAGE_PAGES))
