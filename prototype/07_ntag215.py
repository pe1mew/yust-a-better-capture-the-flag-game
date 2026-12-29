#!/usr/bin/env python3
"""NTAG213, 215 or 216 as a cheaper game card: check a tag, a token round trip, and a pull-away test.

  check       read-only: NXP signature, locks and contents; saves a full copy in backups/
  roundtrip   write a signed token, verify it, empty the tag, and restore what was there
  pull [n]    the same writing over and over while you pull the tag away n times (default 20). Nearly
              all the time goes into loading, so this says little about emptying
  flip [n]    only switches the marker page between "token" and "empty", so that pulls hit exactly that.
              Uses another page for every pull, to spread the wear; at most 24 pulls

usage: 07_ntag215.py check | roundtrip | pull | flip  [number of pulls]  [label, default E1]

Only the tag with that label in the inventory is used. Only pages 16 to 39 are written, as in the game: the
locks, settings and password can't be reached from this script.
"""
import csv
import sys
import time
from collections import Counter
from pathlib import Path

from cryptography.hazmat.primitives.asymmetric import ec
from smartcard.Exceptions import SmartcardException

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE / "demo"))

from master_core import FIELDS, TOKEN_SIZE  # noqa: E402  (first: it makes the other modules findable)
import ntag21x  # noqa: E402
import messages  # noqa: E402
from ntag424 import CardError, Ntag424  # noqa: E402

LABEL = sys.argv[3] if len(sys.argv) > 3 else "E1"
PAGES, LOCKS, SETTINGS = 135, 130, 131  # of an NTAG215; open_tag() sets them for the tag that is there
# The marker page says whether there is a token. It is written last when loading, and is the only
# thing that changes when emptying, so a half-written token never counts.
MARKER, BODY, BODY_PAGES = 16, 17, 23
FORMAT, TEAM = 1, 1
NO_TOKEN = bytes([0, FORMAT, TEAM, 0])
HAS_TOKEN = bytes([TOKEN_SIZE, FORMAT, TEAM, 0])
MAX_CYCLES = 500  # these tags are made for about 10,000 writes per page
MAX_FLIPS = 1500  # per page

# NXP's public key for NTAG21x signatures, on the curve secp128r1 (application note AN11350).
P = 0xFFFFFFFDFFFFFFFFFFFFFFFFFFFFFFFF
B = 0xE87579C11079F43DD824993C2CEE5ED3
N = 0xFFFFFFFE0000000075A30D1B9038A115
G = (0x161FF7528B899B2D0C28607CA52C5B86, 0xCF5AC8395BAFEB13C02DA292DDED7A83)
NXP = (0x494E1A386D3D3CFE3DC10E5DE68A499B, 0x1C202DB5B132393E89ED19FE5BE8BC61)


def _add(p, q):
    if p is None or q is None:
        return p or q
    if p[0] == q[0] and (p[1] + q[1]) % P == 0:
        return None
    if p == q:
        slope = (3 * p[0] * p[0] - 3) * pow(2 * p[1], -1, P)
    else:
        slope = (q[1] - p[1]) * pow(q[0] - p[0], -1, P)
    x = (slope * slope - p[0] - q[0]) % P
    return x, (slope * (p[0] - x) - p[1]) % P


def _multiply(k, p):
    result = None
    while k:
        if k & 1:
            result = _add(result, p)
        p, k = _add(p, p), k >> 1
    return result


def nxp_signature_valid(uid, signature):
    """The signature is made over the bare UID. cryptography doesn't support this small curve."""
    r, s = int.from_bytes(signature[:16]), int.from_bytes(signature[16:])
    if not (0 < r < N and 0 < s < N):
        return False
    w = pow(s, -1, N)
    point = _add(_multiply(int.from_bytes(uid) * w % N, G), _multiply(r * w % N, NXP))
    return point is not None and point[0] % N == r


class Tag(Ntag424):
    """Only the connection of Ntag424 is used; these tags know nothing of its commands."""

    def pages(self, first, count):
        data = b""
        while len(data) < 4 * count:
            data += self._send([0xFF, 0xB0, 0x00, first + len(data) // 4, 0x10], 0x9000)
        return data[:4 * count]

    def write_page(self, page, data):
        if not MARKER <= page < BODY + BODY_PAGES or len(data) != 4:
            raise ValueError("this script may not write there")
        self._send([0xFF, 0xD6, 0x00, page, 0x04, *data], 0x9000)

    def raw(self, command):
        """Send a command of the tag itself through the reader (PC/SC part 3, transparent exchange)."""
        self._send([0xFF, 0xC2, 0x00, 0x00, 0x02, 0x81, 0x00], 0x9000)
        try:
            reply = self._send([0xFF, 0xC2, 0x00, 0x01, 2 + len(command), 0x95, len(command), *command, 0x00], 0x9000)
        finally:
            self._send([0xFF, 0xC2, 0x00, 0x00, 0x02, 0x82, 0x00], 0x9000)
        while reply:  # a list of tag, length, value; 97 holds the answer
            tag, length, reply = reply[0], reply[1], reply[2:]
            if tag == 0x97:
                return reply[:length]
            reply = reply[length:]
        raise CardError("the tag gave no answer")


def open_tag(wait=8):
    with (HERE / "inventory" / "cards.csv").open(newline="") as handle:
        wanted = next(bytes.fromhex(r["uid"]) for r in csv.DictReader(handle) if r["label"] == LABEL)
    tag = Tag(wait=wait)
    if tag.uid != wanted:
        tag.close()
        raise SystemExit(f"STOPPED: this is not {LABEL}; nothing was written")
    global PAGES, LOCKS, SETTINGS
    if not ntag21x.is_tag(tag):
        raise SystemExit("STOPPED: this is not an NTAG213, 215 or 216")
    _, LOCKS, SETTINGS = ntag21x.kind(tag)
    PAGES = SETTINGS + 4  # the password and its answer are the last two pages
    return tag


def check(tag):
    contents = tag.pages(0, PAGES)
    folder = HERE / "backups"
    folder.mkdir(exist_ok=True)
    path = folder / f"{tag.uid.hex()}-ntag215-{time.strftime('%Y%m%d-%H%M%S')}.bin"
    path.write_bytes(contents)
    page = lambda n: contents[4 * n:4 * n + 4]  # noqa: E731
    print(f"Saved a copy: {path.name}")
    try:
        signature = tag.raw([0x3C, 0x00])
        print("NXP signature:", "valid" if nxp_signature_valid(tag.uid, signature[:32]) else "NOT VALID")
    except (CardError, SmartcardException) as exc:
        print("NXP signature: could not be read:", exc)
    print("Capability page:", page(3).hex(" "))
    print("Locks:", "none" if page(2)[2:] == b"\0\0" and page(LOCKS)[:3] == bytes(3)
          else f"SET ({page(2)[2:].hex()} {page(LOCKS)[:3].hex()})")
    print("Password needed from page:", "never" if page(SETTINGS)[3] == 0xFF else page(SETTINGS)[3])
    print("Settings:", page(SETTINGS).hex(" "), "/", page(SETTINGS + 1).hex(" "))
    used = [n for n in range(4, LOCKS) if any(page(n))]
    print("Pages in use:", used or "none")
    if used:
        text = b"".join(page(n) for n in range(4, min(max(used) + 1, 24)))
        print("  starts with:", text[:48].hex(" "), "|", "".join(chr(b) if 32 <= b < 127 else "." for b in text))
    return contents


def make_token(key, uid, number):
    fields = FIELDS.pack(2, TEAM, number, int(time.time()), uid, 0, 0)
    return fields + messages.sign(key, fields)


def token_state(tag, public):
    """'empty', 'token' (valid and made for this tag) or 'damaged'."""
    data = tag.pages(MARKER, 1 + BODY_PAGES)
    marker, token = data[:4], data[4:4 + TOKEN_SIZE]
    if marker[0] == 0:  # only the length counts: a page that lost power halfway is all zeros
        return "empty", token
    ok = (marker == HAS_TOKEN and token[10:17] == tag.uid
          and messages.signature_valid(public, token[FIELDS.size:], token[:FIELDS.size]))
    return ("token" if ok else "damaged"), token


def load(tag, token):
    tag.write_page(MARKER, NO_TOKEN)
    body = token.ljust(4 * BODY_PAGES, b"\0")
    for n in range(BODY_PAGES):
        tag.write_page(BODY + n, body[4 * n:4 * n + 4])
    tag.write_page(MARKER, HAS_TOKEN)


def restore(tag, contents):
    """Put back what was there; the marker goes first, so nothing is mistaken for a token."""
    for page in range(MARKER, BODY + BODY_PAGES):
        tag.write_page(page, contents[4 * page:4 * page + 4])
    if tag.pages(0, PAGES) != contents:
        raise CardError("the tag is not the same as before; its copy is in backups/")
    print("PASS: the whole tag is exactly as it was before")


def timed(label, func, *args):
    start = time.perf_counter()
    result = func(*args)
    print(f"  {label}: {1000 * (time.perf_counter() - start):.0f} ms")
    return result


def passed(label, ok):
    print(f"  {'PASS' if ok else 'FAIL'}: {label}")
    if not ok:
        raise CardError(f"check failed: {label}")


def roundtrip(tag):
    contents = check(tag)
    key = ec.generate_private_key(ec.SECP256R1())  # throwaway key, never stored
    public = key.public_key()
    token = make_token(key, tag.uid, 1)
    try:
        print("Round trip")
        timed("load", load, tag, token)
        state, stored = timed("read and verify", token_state, tag, public)
        passed("token is valid and made for this tag", state == "token" and stored == token)
        timed("empty", tag.write_page, MARKER, NO_TOKEN)
        passed("tag counts as empty", timed("read back", token_state, tag, public)[0] == "empty")
        print("Broken-off loading, simulated by stopping halfway")
        tag.write_page(MARKER, NO_TOKEN)
        for n in range(10):
            tag.write_page(BODY + n, b"\xAA" * 4)
        passed("a half-written token counts as empty", token_state(tag, public)[0] == "empty")
        tag.write_page(MARKER, HAS_TOKEN)
        passed("a wrong token behind a good marker is noticed", token_state(tag, public)[0] == "damaged")
    finally:
        restore(tag, contents)


def reopen(tag):
    """Wait until the tag is back and gives a stable answer."""
    deadline = time.monotonic() + 120
    while time.monotonic() < deadline:
        if tag:
            tag.close()
        tag = None
        try:
            tag = open_tag(wait=2)
            tag.pages(MARKER, 1)
            return tag
        except (CardError, SmartcardException):
            time.sleep(0.3)
    raise SystemExit(f"STOPPED: {LABEL} did not come back. Run 'flip 0' later to restore it.")


def keep_original(tag):
    """The contents to restore. A run that broke off left its copy behind; that is the real original."""
    path = HERE / "backups" / f"{LABEL}-pull-original.bin"
    contents = path.read_bytes() if path.exists() else check(tag)
    path.write_bytes(contents)
    return path, contents


def finish(tag, path, contents):
    print("Restoring the tag; leave it on the reader", flush=True)
    for _ in range(5):
        tag = reopen(tag)
        try:
            restore(tag, contents)
            path.unlink()
            return
        except SmartcardException:
            print("  the tag moved, trying again")
    raise SystemExit("STOPPED: could not restore the tag. Run 'flip 0' to try again.")


def flip(tag, pulls):
    path, contents = keep_original(tag)
    results, writes = Counter(), 0
    names = {NO_TOKEN: "empty", HAS_TOKEN: "token"}
    try:
        for number in range(1, min(pulls, 1 + BODY_PAGES) + 1):
            page = MARKER + number - 1
            while True:  # the tag may still be settling after it was put back
                try:
                    tag.write_page(page, HAS_TOKEN)
                    break
                except (CardError, SmartcardException):
                    tag = reopen(tag)
            old, new = HAS_TOKEN, HAS_TOKEN
            print(f"\a\n[{number}/{pulls}] Switching page {page}... PULL THE TAG AWAY", flush=True)
            try:
                for _ in range(MAX_FLIPS):
                    new = NO_TOKEN if old == HAS_TOKEN else HAS_TOKEN
                    writes += 1
                    tag.write_page(page, new)
                    old = new
                print("Stopped to limit wear on the tag; pull a little sooner next time")
                break
            except (CardError, SmartcardException):
                print("  PUT THE TAG BACK and let it lie still", flush=True)
            tag = reopen(tag)
            # A page that lost power halfway may give a different value every time, so read it often.
            seen = {tag.pages(page, 1) for _ in range(20)}
            action = "emptying" if new == NO_TOKEN else "setting a token"
            if len(seen) > 1:
                outcome = "UNSTABLE: " + ", ".join(sorted(v.hex() for v in seen))
            else:
                value = seen.pop()
                outcome = ("old value" if value == old else "new value" if value == new
                           else "erased, counts as empty" if value == bytes(4)
                           else "DAMAGED: " + value.hex())
                outcome += f" ({names[value]})" if value in names else ""
            results[action, outcome] += 1
            print(f"  interrupted while {action} -> {outcome}")
    finally:
        print(f"\nResults ({writes} writes, {sum(results.values())} pulls)")
        for (action, outcome), count in sorted(results.items()):
            print(f"  {count:3} x {action}: {outcome}")
        finish(tag, path, contents)


def pull(tag, pulls):
    path, contents = keep_original(tag)
    key = ec.generate_private_key(ec.SECP256R1())
    public = key.public_key()
    results, cycles = Counter(), 0
    try:
        for number in range(1, pulls + 1):
            print(f"\a\n[{number}/{pulls}] Writing... PULL THE TAG AWAY", flush=True)
            action = None
            try:
                while cycles < MAX_CYCLES:
                    cycles += 1
                    action = "loading"
                    load(tag, make_token(key, tag.uid, cycles))
                    action = "emptying"
                    tag.write_page(MARKER, NO_TOKEN)
                print("Stopped to limit wear on the tag")
                break
            except (CardError, SmartcardException):
                print(f"  interrupted while {action}\n  PUT THE TAG BACK and let it lie still", flush=True)
            tag = reopen(tag)
            state, _ = token_state(tag, public)
            results[action, state] += 1
            print(f"  -> {state}")
            if state == "damaged":
                print("    ", tag.pages(MARKER, 1 + BODY_PAGES).hex())
    finally:
        print(f"\nResults ({cycles} times loaded, {sum(results.values())} pulls)")
        for (action, state), count in sorted(results.items()):
            print(f"  {count:3} x {action}: {state}")
        finish(tag, path, contents)


def main(args):
    count = int(args[1]) if args[1:] else 20
    actions = {"check": check, "roundtrip": roundtrip, "pull": lambda t: pull(t, count),
               "flip": lambda t: flip(t, count)}
    if not args or args[0] not in actions:
        sys.exit(__doc__)
    try:
        tag = open_tag()
    except CardError as exc:
        sys.exit(f"STOPPED: {exc}")
    print(f"Tag {LABEL}: {tag.uid.hex(' ').upper()}")
    try:
        actions[args[0]](tag)
    except (CardError, SmartcardException) as exc:
        sys.exit(f"STOPPED: {exc}")
    except KeyboardInterrupt:
        sys.exit("Stopped by user")
    finally:
        tag.close()
    print("DONE")


if __name__ == "__main__":
    main(sys.argv[1:])
