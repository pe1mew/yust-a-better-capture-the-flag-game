#!/usr/bin/env python3
"""Tests the codes, passes and messages of the next version, without a reader, card or phone. Takes a few seconds.

The bytes are also read at the positions in PROTOCOL.md, without the code under test, so that a mistake can't cancel itself out.
"""
import dataclasses
import hashlib
import hmac
import json
import random
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path[:0] = [str(HERE.parent), str(HERE)]

import codes as c  # noqa: E402  (first: it makes the demo's modules findable)
import exchange as x  # noqa: E402
import make_examples as e  # noqa: E402
import messages as current  # noqa: E402  (of the demo)
from cryptography.hazmat.primitives import hashes  # noqa: E402
from cryptography.hazmat.primitives.asymmetric import ec, utils  # noqa: E402
from cryptography.hazmat.primitives.ciphers.aead import AESGCM  # noqa: E402
from cryptography.hazmat.primitives.kdf.hkdf import HKDF  # noqa: E402

NOW = e.NOW
LONGEST = "https://" + "example.org/".ljust(36, "x")
random.seed(1)
passed = 0


def expect(label, ok, detail=""):
    global passed
    print(f"{'PASS' if ok else 'FAIL'}: {label}" + (f"  [{detail}]" if detail else ""))
    if not ok:
        sys.exit(1)
    passed += 1


def reason(action, *args):
    """Why something is refused, or None if it is accepted. Any other error is a crash, and stops the tests."""
    try:
        action(*args)
    except (c.CodeError, x.MessageError) as exc:
        return exc.reason
    return None


def text_of(data):
    return "CTF7:" + c.to_base45(data)


def small(point):
    return bytes([2 + point[64] % 2]) + point[1:33]


def with_byte(data, position, value):
    return data[:position] + bytes([value]) + data[position + 1:]


def number(data):
    return int.from_bytes(data)


def test_base45():
    expect("base45: the examples of RFC 9285", c.to_base45(b"Hello!!") == "%69 VD92EX0" and c.to_base45(b"base-45") == "UJCLQE7W581"
           and c.to_base45(b"AB") == "BB8" and c.from_base45("QED8WEX0") == b"ietf!")
    samples = [random.randbytes(size) for size in range(200)] + [b"\xff" * 5, b"\0" * 4]
    expect("base45: reads back what it writes", all(c.from_base45(c.to_base45(data)) == data for data in samples))
    expect("base45: refuses wrong text", all(reason(c.from_base45, text) for text in ("A", "GGW", ":::", "::", "ab0", "AB\n", "AÉ0")))


def test_codes():
    master, game = e.public("game master"), hashlib.sha256(e.public("game master")).digest()[:4]
    data = e.leader_code().to_bytes()
    expect("leader's code: every field is where PROTOCOL.md says", len(data) == 60 and data[0] == 1 and data[1:5] == game
           and number(data[5:9]) == NOW and data[9] == e.TEAM and data[10:26] == e.INVITE and data[26:59] == small(master) and data[59] == x.HUNTERS)

    secret = hmac.new(e.JOIN_KEY, b"ctf-pass-1" + bytes([2, e.TEAM, e.LEADER]) + NOW.to_bytes(4), hashlib.sha256).digest()[:16]
    data = e.player_code(c.HUNTER).to_bytes()
    others = b"".join(small(e.TEAM_KEYS[team]) for team in (1, 3, 4, 5, 6, 7))
    expect("hunters' code: every field is where PROTOCOL.md says", data[0] == 2 and data[1:5] == game and number(data[5:9]) == NOW
           and data[9:11] == bytes([e.TEAM, e.LEADER]) and number(data[11:15]) == e.START and number(data[15:19]) == e.END
           and data[19:35] == secret and data[35:51] == e.FILE_KEY and data[51:84] == small(e.public("leader message"))
           and data[84] == 7 and data[85:92] == bytes(e.ANIMALS) and data[92:290] == others
           and data[290:] == b"\x10\x04example.org/ctf")
    data = e.player_code(c.RECEIVER, 2, "").to_bytes()
    expect("receivers' code: the Game Master's key, only the own team's key, and no address", data[0] == 3
           and data[51:84] == small(master) and data[84:87] == b"\2\1\2" and data[87:] == small(e.TEAM_KEYS[e.TEAM]) + b"\0")

    every = [e.leader_code()] + [e.player_code(role, count, link) for role in (c.HUNTER, c.RECEIVER) for count in range(2, 8)
                                 for link in ("", "https://www.scouting.nl", LONGEST)]
    expect("codes: read back the same, for 2 to 7 teams", all(c.read_code(c.code_text(code), NOW) == code for code in every),
           f"{len(every)} codes")

    # Most characters of a QR code at level L, alphanumeric (ISO 18004), by its width in modules.
    room = {29: 77, 33: 114, 45: 224, 49: 279, 53: 335, 57: 395, 61: 468, 65: 535}
    sizes = ((e.leader_code(), 60, 33), (e.player_code(c.RECEIVER, 7, LONGEST), 163, 49), (e.player_code(c.HUNTER, 2, LONGEST), 158, 49),
             (e.player_code(c.HUNTER, 4, LONGEST), 226, 57), (e.player_code(c.HUNTER, 7, ""), 291, 61),
             (e.player_code(c.HUNTER, 7, LONGEST), 328, 65))
    expect("codes: as large as PROTOCOL.md says", all(
        len(code.to_bytes()) == size and room[modules - 4] < len(c.code_text(code)) <= room[modules] for code, size, modules in sizes))


def test_refused_codes():
    hunter, receiver, leader = e.player_code(c.HUNTER), e.player_code(c.RECEIVER), e.leader_code()
    text = c.code_text(hunter)
    expect("J5: a code is refused from 121 seconds difference, either way", all(
        reason(c.read_code, c.code_text(code), NOW + sign * 120) is None
        and reason(c.read_code, c.code_text(code), NOW + sign * 121) == c.WRONG_TIME for code in (hunter, leader) for sign in (1, -1)))
    expect("codes: something else is not a code of the game", all(reason(c.read_code, other, NOW) == c.NOT_A_CODE for other in (
        "", "https://example.org", "CTF7", "CTF:AB", "CTFX:AB", "ctf7:AB", '{"ctfdemo":5}', " " + text)))
    expect("J6: another version or an unknown kind is refused, with its own message", all(
        reason(c.read_code, other, NOW) == c.OTHER_VERSION for other in
        ("CTF5:AB", "CTF6:AB", "CTF8:AB", "CTF70:AB", "CTF07:AB", text_of(b""), *(text_of(bytes([kind]) + bytes(400)) for kind in (0, 4, 255)))))

    ok = True
    for code in (hunter, receiver, leader, e.player_code(c.RECEIVER, 2, "")):
        data = code.to_bytes()
        cut = [data[:size] for size in range(1, len(data))] + [data + b"\0", data + b"x"]
        ok = ok and all(reason(c.read_code, text_of(part), NOW) == c.DAMAGED for part in cut)
    expect("J6: a code with bytes missing or left over is refused, at every length", ok)

    data, off_curve = hunter.to_bytes(), b"\2" + b"\xff" * 32
    wrong = {"a key to hand in to that is no point": data[:51] + off_curve + data[84:],
             "a team key that is no point": data[:92] + off_curve + data[125:],
             "team 0": with_byte(data, 9, 0), "a team that doesn't take part": with_byte(data, 9, 8),
             "one team": with_byte(data, 84, 1), "eight teams": with_byte(data, 84, 8),
             "two teams with the same animal": with_byte(data, 86, data[85]),
             "animal 0": with_byte(data, 85, 0), "animal 13": with_byte(data, 85, 13),
             "an end before the start": data[:15] + e.START.to_bytes(4) + data[19:],
             "an unknown first part of the address": with_byte(data, 291, 3),
             "a line break in the address": with_byte(data, 300, 10),
             "an address without a dot": data[:290] + b"\x0a\4scouts/xy",
             "www. that is not written the short way": data[:290] + b"\x10\4www.example.org",
             "an address that is too long": data[:290] + b"\x26\4" + b"x" * 37,
             "a receiver's code with another game's key": with_byte(receiver.to_bytes(), 1, receiver.to_bytes()[1] ^ 1),
             "a leader's code with another game's key": with_byte(leader.to_bytes(), 1, leader.to_bytes()[1] ^ 1),
             "a leader's code for team 0": with_byte(leader.to_bytes(), 9, 0)}
    for label, bad in wrong.items():
        expect(f"J6: refused: {label}", reason(c.read_code, text_of(bad), NOW) == c.DAMAGED)

    for _ in range(3000):  # only a CodeError is allowed; another error stops the tests
        bad = bytearray(random.choice((hunter, receiver, leader)).to_bytes())
        for _ in range(random.randint(1, 4)):
            bad[random.randrange(len(bad))] = random.randrange(256)
        reason(c.read_code, text_of(bytes(bad)), NOW)
        reason(c.read_code, "CTF7:" + "".join(random.choices(c.BASE45, k=random.randrange(60))), NOW)
    expect("codes: 6000 damaged ones never crash the reader", True)


def test_other_code():
    old, receiver = e.player_code(c.HUNTER), e.player_code(c.RECEIVER)
    changed = lambda code=old, leader=e.LEADER, team=e.TEAM, **more: dataclasses.replace(  # noqa: E731
        code, entry=c.Pass.make(e.JOIN_KEY, code.kind, team, leader, NOW + 30), **more)
    new_key = e.public("new leader")
    expect("J8: the same code, refreshed, changes nothing", c.compare(old, changed()) == c.SAME)
    expect("J8: a higher leader number is a new leader, also for a receiver", c.compare(old, changed(leader=2, hand_in_key=new_key))
           == c.NEW_LEADER == c.compare(receiver, changed(receiver, leader=2))
           and c.compare(old, changed(hand_in_key=new_key)) == c.NEW_LEADER)
    expect("J8: a lower leader number gives a warning", c.compare(old, changed(leader=0, hand_in_key=new_key)) == c.OLD_LEADER)
    expect("J8: another game, team or role is something else, whatever the leader number", all(c.compare(old, code) == c.OTHER for code in (
        changed(game=bytes(4)), changed(team=3), changed(leader=0, team=3), receiver)))


def test_passes():
    for role in (c.HUNTER, c.RECEIVER):
        entry = e.player_code(role).entry
        data = entry.to_bytes()
        expect(f"pass of role {role}: 23 bytes, and valid with the leader's join key", len(data) == 23 and c.Pass.read(data) == entry
               and data[:7] == bytes([role, e.TEAM, e.LEADER]) + NOW.to_bytes(4) and entry.valid(e.JOIN_KEY))
        changed = [c.Pass.read(with_byte(data, i, data[i] ^ 1 << bit)) for i in range(23) for bit in range(8)]
        expect(f"J3: pass of role {role}: not valid after changing any bit", not any(p.valid(e.JOIN_KEY) for p in changed))
        expect(f"N3: pass of role {role}: not valid with the join key of another leader", not entry.valid(e.secret("new leader")))
    expect("J3: a pass for another role is never valid", not c.Pass.make(e.JOIN_KEY, c.LEADER, 1, 0, NOW).valid(e.JOIN_KEY))


def test_tokens():
    data = e.token(3, 2, 5)
    r, s = number(data[25:57]), number(data[57:])
    e.key("team 3").public_key().verify(utils.encode_dss_signature(r, s), data[:25], ec.ECDSA(hashes.SHA256()))  # raises if wrong
    expect("token: 89 bytes, with the leader number in byte 2 and the counter in bytes 3 to 5", len(data) == 89
           and data[:6] == bytes([3, 3, 2, 0, 0, 5]) and number(data[6:10]) == NOW and data[10:17] == e.UID
           and data[17:25] == hmac.new(e.leader_key(3, 2), b"ctf-token-3" + data[:17], hashlib.sha256).digest()[:8])
    expect("token: reads back", c.Token.read(data, e.TEAM_KEYS) == c.Token(3, 2, 5, NOW, e.UID, data[17:25]))
    expect("T10: the mark shows which leader made it", c.Token.read(data, e.TEAM_KEYS).made_with(e.leader_key(3, 2))
           and not c.Token.read(data, e.TEAM_KEYS).made_with(e.leader_key(3, 1)))
    expect("T1: two leaders of a team never make the same number", c.token_number(0, c.MAX_COUNTER) < c.token_number(1, 1))
    others = {team: key for team, key in e.TEAM_KEYS.items() if team != 3}
    zero = c.TOKEN_FIELDS.pack(3, 3, 2 << 24, NOW, e.UID, bytes(8))
    expect("token: refused if changed, of a team that isn't allowed, signed by another team, or with counter 0",
           not any(c.Token.read(with_byte(data, i, data[i] ^ 1), e.TEAM_KEYS) for i in range(89))
           and c.Token.read(data, others) is None and c.Token.read(data, {3: e.TEAM_KEYS[4]}) is None
           and c.Token.read(data[:-1], e.TEAM_KEYS) is None
           and c.Token.read(zero + c.sign(e.key("team 3"), zero), e.TEAM_KEYS) is None)
    try:
        c.token_number(0, c.MAX_COUNTER + 1)
        expect("token: a counter that is full is an error", False)
    except ValueError:
        expect("token: a counter that is full is an error", True)


def test_parts():
    message = random.randbytes(44737)
    for size, count in ((500, 91), (512, 91), (182, 252), (20, 2797)):
        pieces, joiner = x.parts(message, size), x.Joiner()
        results = [joiner.add(piece) for piece in pieces]
        expect(f"parts of at most {size} bytes: put together again", len(pieces) == count and max(map(len, pieces)) <= min(size, 500)
               and results[-1] == message and not any(results[:-1]))
    pieces = x.parts(b"a" * 1400)
    expect("parts: header as in PROTOCOL.md", pieces[1] == b"\0\1\0\3" + b"a" * 496)

    joiner = x.Joiner()
    joiner.add(pieces[0])
    joiner.add(pieces[1])
    expect("parts: part 0 starts again", [joiner.add(piece) for piece in pieces][-1] == b"a" * 1400)
    ok = True
    for bad in (pieces[1], pieces[2], b"", b"\0\0\0\1", b"\0\1\0\4aa", b"\0\0\0\0a", pieces[0] + b"a"):
        joiner = x.Joiner()
        if bad != pieces[1]:
            joiner.add(pieces[0])
        ok = ok and reason(joiner.add, bad) == x.NOT_UNDERSTOOD and reason(joiner.add, pieces[1]) == x.NOT_UNDERSTOOD
        ok = ok and [joiner.add(piece) for piece in pieces][-1] == b"a" * 1400
    expect("parts: a missing, repeated or wrong part is refused, and starting again works", ok)

    joiner, large = x.Joiner(), x.parts(bytes(x.MAX_MESSAGE + 1))
    expect("parts: a message of more than 64 kB is refused", reason(lambda: [joiner.add(piece) for piece in large]) == x.NOT_UNDERSTOOD
           and x.Joiner().add(x.parts(b"a")[0]) == b"a")
    expect("parts: FF FF 00 00 04 says that the receiver can't read the message",
           x.UNREADABLE == bytes.fromhex("FFFF000004") and reason(x.Joiner().add, x.UNREADABLE) == x.NOT_READABLE)


def test_announcements():
    game = bytes.fromhex("01020304")
    leader = x.Announcement(x.LEADER_RECEIVES, 1, game, 0)
    expect("announcement: the UUID that the phones tried", leader.uuid() == "7c9e0010-5a1d-4c3b-0301-010203040000")
    every = [x.Announcement(kind, 0, game) for kind in (1, 2)] + [
        x.Announcement(kind, team, game, score) for kind in (3, 4) for team in range(1, 8) for score in (None, 0, 500, 65534)] + [
        x.Announcement(5, 7, game)]
    expect("announcement: reads back, also in capitals", all(
        x.Announcement.read(a.uuid()) == a == x.Announcement.read(a.uuid().upper()) for a in every))
    expect("announcement: a score that is too high stays readable", x.Announcement.read(x.Announcement(3, 1, game, 70000).uuid()).score == 65534)
    expect("announcement: ignored if it isn't ours, or of an unknown kind or team", not any(map(x.Announcement.read, (
        "7c9e0011-5a1d-4c3b-9f27-c7fde3000001", "7c9e0010-5a1d-4c3b-0601-010203040000", "7c9e0010-5a1d-4c3b-0001-010203040000",
        "7c9e0010-5a1d-4c3b-0308-010203040000", "7c9e0010-5a1d-4c3b-0300-010203040000", "7c9e0010-5a1d-4c3b-0101-010203040000",
        leader.uuid() + "0", "180F"))))


def test_encryption():
    receiver, phone, content = e.key("leader message"), e.key("hunter phone"), b"\5some content"
    sent = x.Outgoing(e.public("leader message"), phone, content)
    message = sent.message
    # The receiver's side again, written out from PROTOCOL.md.
    rk, mk = e.public("leader message"), message[:65]
    peer = ec.EllipticCurvePublicKey.from_encoded_point(ec.SECP256R1(), mk)
    keys = HKDF(hashes.SHA256(), 64, None, b"ctf-keys-3" + mk + rk).derive(receiver.exchange(ec.ECDH(), peer))
    plain = AESGCM(keys[:32]).decrypt(bytes(12), message[65:], mk)
    r, s = number(plain[-64:-32]), number(plain[-32:])
    phone.public_key().verify(utils.encode_dss_signature(r, s), b"ctf-message-3" + mk + rk + content, ec.ECDSA(hashes.SHA256()))
    expect("message: can be read as PROTOCOL.md says", plain[:-64] == content)
    answer = bytes(range(12)) + AESGCM(keys[32:]).encrypt(bytes(range(12)), b"\5fine", None)
    expect("answer: can be made as PROTOCOL.md says", sent.open_answer(answer) == b"\5fine")

    incoming = x.Incoming(receiver, message)
    expect("message: signed by that phone, and by no other", incoming.content == content and incoming.signed_by(e.public("hunter phone"))
           and not incoming.signed_by(e.public("receiver phone")) and not incoming.signed_by(bytes(65)))
    expect("message: only the receiver can read it", reason(x.Incoming, e.key("game master"), message) == x.NOT_READABLE)
    expect("message: refused if any byte is changed or missing", all(
        reason(x.Incoming, receiver, with_byte(message, i, message[i] ^ 1)) == x.NOT_READABLE
        and reason(x.Incoming, receiver, message[:i]) == x.NOT_READABLE for i in range(len(message))))
    short = message[:65] + AESGCM(keys[:32]).encrypt(bytes(12), b"\5", mk)
    expect("message: without a signature it is signed by nobody", not x.Incoming(receiver, short).signed_by(e.public("hunter phone")))
    expect("message: every one has its own key", x.Outgoing(rk, phone, content).message[:65] != mk)

    first, second = incoming.seal_answer(b"\5fine"), incoming.seal_answer(b"\5fine")
    expect("answer: read by the sender, with a new nonce every time", sent.open_answer(first) == b"\5fine" and first[:12] != second[:12])
    expect("answer: refused if changed, cut, or for another message", all(
        reason(sent.open_answer, bad) == x.NOT_READABLE for bad in
        [with_byte(first, i, first[i] ^ 1) for i in range(len(first))] + [first[:i] for i in range(len(first))])
        and reason(x.Outgoing(rk, phone, content).open_answer, first) == x.NOT_READABLE)
    expect("refusal: the sender gets the reason", all(
        reason(sent.open_answer, incoming.seal_refusal(why)) == why for why in (1, 2, 3, 5)))

    old_text = current.message_text(mk, rk, content)
    first_old, _ = current.derive_keys(receiver, mk, mk, rk)
    expect("versions: a message of the demo is never valid here, and the reverse", old_text != x.message_text(mk, rk, content)
           and first_old != keys[:32] and reason(current.Message, receiver, message) == current.NOT_READABLE)


def contents():
    entry, phone = e.player_code(c.HUNTER).entry, e.public("hunter phone")
    tokens = (e.token(1), e.token(3))
    return [x.JoinRequest(e.INVITE, phone), x.TeamKind(258, 2, 1, x.HUNTED), x.HandIn(False, 1, entry, phone, tokens),
            x.HandIn(True, 2, entry, phone, ()), x.LeaderHandIn(True, 258, 2, 1, tokens), x.LeaderHandIn(False, 0xFFFFFFFF, 2, 1, ())]


def test_contents():
    join, kind, hand_in, _, leader, _ = every = contents()
    phone, tokens = hand_in.phone, hand_in.tokens
    expect("contents: every field is where PROTOCOL.md says", join.to_bytes() == b"\4" + e.INVITE + phone
           and kind.to_bytes() == b"\7\0\0\1\2\2\1\1"
           and hand_in.to_bytes() == b"\5\0\0\0\0\1" + hand_in.entry.to_bytes() + phone + b"\0\2" + tokens[0] + tokens[1]
           and leader.to_bytes() == b"\6\1\0\0\1\2\2\1\0\2" + tokens[0] + tokens[1])
    expect("contents: read back the same, also without tokens", all(x.read_content(item.to_bytes()) == item for item in every))
    expect("contents: refused at every other length", all(reason(x.read_content, bad) == x.NOT_UNDERSTOOD for item in every
           for data in [item.to_bytes()] for bad in [data[:size] for size in range(len(data))] + [data + b"\0"]))
    expect("contents: refused if of another kind, or with a wrong value", all(reason(x.read_content, bad) == x.NOT_UNDERSTOOD for bad in (
        b"\2" + hand_in.to_bytes()[1:], b"\3" + join.to_bytes()[1:], b"\7\0\0\0\1\2\1\0", b"\7\0\0\0\1\2\1\3", b"\6\2\0\0\0\1\2\1\0\0",
        with_byte(hand_in.to_bytes(), 1, 2))))

    largest = x.HandIn(False, 1, hand_in.entry, phone, (tokens[0],) * 500)
    sent = x.Outgoing(e.public("leader message"), e.key("hunter phone"), largest.to_bytes())
    expect("contents: 500 tokens fit in one message, as large as PROTOCOL.md says", len(sent.message) == 44741
           and x.read_content(x.Incoming(e.key("leader message"), sent.message).content) == largest)
    try:
        x.LeaderHandIn(False, 1, 2, 1, (tokens[0],) * 501).to_bytes()
        too_many = False
    except ValueError:
        too_many = reason(x.read_content, b"\6\0\0\0\0\1\2\1" + (501).to_bytes(2) + tokens[0] * 501) == x.NOT_UNDERSTOOD
    expect("contents: 501 tokens are refused by both sides", too_many)


def test_answers():
    joined = e.joined()
    data = joined.to_bytes()
    expect("answer to a leader: every field is where PROTOCOL.md says", data[:4] == bytes([4, 1, e.TEAM, e.LEADER])
           and number(data[4:6]) == 300 and number(data[6:10]) == e.START and number(data[10:14]) == e.END and data[14:30] == e.FILE_KEY
           and data[30:62] == e.JOIN_KEY and data[62:94] == e.secret("team 2") and data[94] == 7 and data[95:102] == bytes(e.ANIMALS)
           and data[102:333] == b"".join(map(small, e.TEAM_KEYS.values())) and data[333:] == b"\x10\x04example.org/ctf")
    expect("answer to a leader: reads back the same", x.read_joined(data) == joined and x.read_joined(b"\4\2") is None)
    expect("answer to a leader: refused at every other length", all(
        reason(x.read_joined, bad) == x.NOT_UNDERSTOOD for bad in [data[:size] for size in range(len(data))] + [data + b"\0", b"\4\3"]))
    expect("answer to a leader: refused if the team key is of another team, or not a key", all(
        reason(x.read_joined, data[:62] + bad + data[94:]) == x.NOT_UNDERSTOOD for bad in (e.secret("team 3"), bytes(32), b"\xff" * 32)))

    token = c.make_token(joined.private_key(), joined.join_key, joined.team, joined.leader, 1, NOW, e.UID)
    receiver = c.read_code(c.code_text(e.player_code(c.RECEIVER)), NOW)
    hunter = c.read_code(c.code_text(e.player_code(c.HUNTER)), NOW)
    expect("a token that the leader makes is good for the own receiver, and not for the own hunter",
           c.Token.read(token, receiver.team_keys) is not None and c.Token.read(token, hunter.team_keys) is None)
    expect("G54: a hunter can check the tokens of all other teams", all(
        c.Token.read(e.token(team), hunter.team_keys) for team in (1, 3, 4, 5, 6, 7)))

    tokens = (e.token(1), e.token(3, 2, 9), e.token(4))
    answer = x.results_answer(x.HAND_IN, tokens, [1, 2, 3])
    expect("answer to a hand-in: as PROTOCOL.md says", answer == bytes.fromhex("050003" "010000000701" "030200000902" "040000000703"))
    expect("answer to a hand-in: reads back, also without tokens", x.read_results(answer, x.HAND_IN, tokens) == [1, 2, 3]
           and x.read_results(b"\6\0\0", x.LEADER_HAND_IN, ()) == [])
    wrong = [(answer, x.LEADER_HAND_IN, tokens), (answer, x.HAND_IN, tokens[:2]), (answer, x.HAND_IN, tokens[::-1]),
             (answer, x.HAND_IN, tokens + tokens[:1]), (with_byte(answer, 8, 0), x.HAND_IN, tokens),
             (with_byte(answer, 8, 4), x.HAND_IN, tokens), (answer + b"\0", x.HAND_IN, tokens)]
    wrong += [(answer[:size], x.HAND_IN, tokens) for size in range(len(answer))]
    expect("answer to a hand-in: refused if it is not about exactly these tokens", all(
        reason(x.read_results, *args) == x.NOT_UNDERSTOOD for args in wrong))


def test_examples():
    """The worked examples must be what the code makes and reads."""
    ex = json.loads((HERE / "examples.json").read_text())
    made = {"leader_code": e.leader_code(), "hunter_code": e.player_code(c.HUNTER), "receiver_code": e.player_code(c.RECEIVER),
            "receiver_code_without_link": e.player_code(c.RECEIVER, 2, ""),
            "hunter_code_4_teams_www_address": e.player_code(c.HUNTER, 4, "https://www.example.org"),
            "hunter_code_longest_address": e.player_code(c.HUNTER, 7, "https://example.org/".ljust(44, "x"))}
    expect("examples: the codes", all(ex[name] == e.example_code(code) and c.read_code(ex[name]["text"], ex["now"]) == code
                                      for name, code in made.items()))
    expect("examples: the codes that must be refused, each for its reason", len(ex["refused_codes"]) == 16 and all(
        reason(c.read_code, bad["text"], ex["now"]) == bad["why"] for bad in ex["refused_codes"]))
    expect("examples: the passes", all(c.Pass.read(bytes.fromhex(ex[name])).valid(bytes.fromhex(ex["join_key"]))
                                       for name in ("hunter_pass", "receiver_pass")))
    expect("examples: the announcements", all(
        dataclasses.asdict(x.Announcement.read(a["uuid"])) == {"kind": a["kind"], "team": a["team"], "score": a["score"],
                                                               "game": bytes.fromhex(ex["game_id"])} for a in ex["announcements"]))
    keys = {int(team): bytes.fromhex(point) for team, point in ex["team_public_keys"].items()}
    expect("examples: the tokens", all(c.Token.read(bytes.fromhex(t["token"]), keys) == c.Token(
        t["team"], t["leader_number"], t["counter"], t["issued"], bytes.fromhex(t["card_uid"]), bytes.fromhex(t["mark"]))
        and c.Token.read(bytes.fromhex(t["token"]), keys).made_with(bytes.fromhex(t["join_key"])) for t in ex["tokens"]))
    expect("examples: the tokens that must be refused", len(ex["refused_tokens"]) == 3 and not any(
        c.Token.read(bytes.fromhex(t["token"]), keys) for t in ex["refused_tokens"]))
    for example in ex["in_parts"]:
        data, joiner = bytes.fromhex(example["data"]), x.Joiner()
        expect(f"examples: {len(example['parts'])} parts of at most {example['most_at_once']} bytes", example["parts"] == [
            part.hex() for part in x.parts(data, example["most_at_once"])]
            and [joiner.add(bytes.fromhex(part)) for part in example["parts"]][-1] == data)
    for name in ("join", "join_refused", "team_kind", "hunter_hand_in", "receiver_hand_in", "leader_hand_in", "empty_hand_in"):
        one = {key: bytes.fromhex(value) for key, value in ex[name].items() if isinstance(value, str)}
        private = lambda key: ec.derive_private_key(number(one[key]), ec.SECP256R1())  # noqa: E731
        incoming = x.Incoming(private("receiver_private_key"), one["message"])
        content = x.read_content(incoming.content)
        sent = x.Outgoing(one["receiver_public_key"], private("phone_private_key"), one["content"], private("message_private_key"))
        plain = sent.open_answer(one["answer"])
        ok = incoming.content == one["content"] == content.to_bytes() and incoming.signed_by(one["phone_public_key"])
        ok = ok and plain == one["answer_plain"] and reason(sent.open_answer, one["refusal"]) == x.NOT_ALLOWED
        ok = ok and len(x.parts(one["message"])) == ex[name]["message_parts"]
        if name == "join":
            ok = ok and x.read_joined(plain) == e.joined()
        elif name == "join_refused":
            ok = ok and x.read_joined(plain) is None
        elif name == "team_kind":
            ok = ok and plain == x.KIND_STORED
        else:
            ok = ok and len(x.read_results(plain, incoming.content[0], content.tokens)) == len(content.tokens)
        expect(f"examples: the message and answer of {name}", ok)
    expect("examples: the answer when a message can't be read", bytes.fromhex(ex["unreadable"]) == x.UNREADABLE)


if __name__ == "__main__":
    for test in (test_base45, test_codes, test_refused_codes, test_other_code, test_passes,
                 test_tokens, test_parts, test_announcements, test_encryption,
                 test_contents, test_answers, test_examples):
        test()
    print(f"ALL PASSED ({passed})")
