#!/usr/bin/env python3
"""Makes examples.json: worked examples of every code, pass and message of the next version, from fixed throwaway keys.

Run this after a change to the draft protocol. Signatures are random, so tokens and messages differ every time; the rest stays the same.
"""
import hashlib
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

import codes as c  # noqa: E402  (first: it makes the demo's modules findable)
import cards  # noqa: E402
import exchange as x  # noqa: E402
from cryptography.hazmat.primitives.asymmetric import ec  # noqa: E402

NOW, START, END = 1798372800, 1798376400, 1798383600
LINK = "https://example.org/ctf"
UID = bytes.fromhex("04112233445566")
ANIMALS = (1, 2, 3, 4, 5, 6, 7)
TEAM, LEADER = 2, 1  # the second leader of team 2


def secret(name):
    return hashlib.sha256(b"ctf next example " + name.encode()).digest()


def key(name):
    return ec.derive_private_key(int.from_bytes(secret(name)), ec.SECP256R1())


def public(name):
    return x.public_bytes(key(name))


JOIN_KEY, FILE_KEY, INVITE = secret("join key"), secret("token file key")[:16], secret("invite")[:16]
TEAM_KEYS = {team: public(f"team {team}") for team in range(1, 8)}


def player_code(role, count=7, link=LINK):
    receiver = "leader message" if role == c.HUNTER else "game master"
    taken = c.PlayerCode.teams_taken(role, TEAM, count)
    return c.PlayerCode(c.game_id(public("game master")), START, END, c.Pass.make(JOIN_KEY, role, TEAM, LEADER, NOW), FILE_KEY,
                        public(receiver), ANIMALS[:count], {team: TEAM_KEYS[team] for team in taken}, link)


def leader_code():
    return c.LeaderCode(NOW, TEAM, INVITE, public("game master"), x.HUNTERS)


def joined():
    return x.Joined(TEAM, LEADER, 300, START, END, FILE_KEY, JOIN_KEY, secret(f"team {TEAM}"), ANIMALS, tuple(TEAM_KEYS.values()), LINK)


def leader_key(team, leader):
    """The join key of that leader."""
    return JOIN_KEY if (team, leader) == (TEAM, LEADER) else secret(f"join key {team} {leader}")


def token(team, leader=0, counter=7):
    return c.make_token(key(f"team {team}"), leader_key(team, leader), team, leader, counter, NOW, UID)


def exchange(name, receiver, phone, content, answer):
    """Every step of one message and its answer."""
    message_key, receiver_public = key(name), public(receiver)
    message_public = x.public_bytes(message_key)
    first, second = x.derive_keys(message_key, receiver_public, message_public, receiver_public)
    message = x.Outgoing(receiver_public, key(phone), content, message_key).message
    incoming = x.Incoming(key(receiver), message)
    seal = lambda plain: incoming.seal_answer(plain, hashlib.sha256(b"nonce" + plain).digest()[:12]).hex()  # noqa: E731
    return {"receiver_private_key": secret(receiver).hex(), "receiver_public_key": receiver_public.hex(),
            "phone_private_key": secret(phone).hex(), "phone_public_key": public(phone).hex(),
            "message_private_key": secret(name).hex(), "message_public_key": message_public.hex(),
            "message_aes_key": first.hex(), "answer_aes_key": second.hex(),
            "content": content.hex(), "message": message.hex(), "message_parts": len(x.parts(message)),
            "answer_plain": answer.hex(), "answer": seal(answer),
            "refusal_plain": bytes([x.REFUSAL, x.NOT_ALLOWED]).hex(), "refusal": seal(bytes([x.REFUSAL, x.NOT_ALLOWED]))}


def example_code(code):
    return {"text": c.code_text(code), "bytes": code.to_bytes().hex()}


def refused_codes():
    """Codes that an app must refuse, with why. "now" is the time of the examples."""
    hunter, leader = player_code(c.HUNTER).to_bytes(), leader_code().to_bytes()
    text = lambda data: "CTF7:" + c.to_base45(data)  # noqa: E731
    with_address = lambda start, rest: text(  # noqa: E731
        player_code(c.HUNTER, 7, "").to_bytes()[:-1] + bytes([len(rest) + 1, start]) + rest)
    late = c.PlayerCode(**{**vars(player_code(c.HUNTER)), "entry": c.Pass.make(JOIN_KEY, c.HUNTER, TEAM, LEADER, NOW - 121)})
    return [{"text": bad, "why": why} for bad, why in (
        (c.code_text(late), c.WRONG_TIME), ("CTF8:" + c.to_base45(hunter), c.OTHER_VERSION), (text(b"\4" + hunter[1:]), c.OTHER_VERSION),
        ("https://example.org/ctf", c.NOT_A_CODE), (text(hunter + b"\0"), c.DAMAGED), (text(hunter[:-1]), c.DAMAGED),
        (text(hunter[:51] + b"\2" + b"\xff" * 32 + hunter[84:]), c.DAMAGED), (text(leader[:1] + bytes(4) + leader[5:]), c.DAMAGED),
        (text(hunter[:86] + hunter[85:86] + hunter[87:]), c.DAMAGED), (text(leader[:9] + b"\10" + leader[10:]), c.DAMAGED), (text(leader[:-1] + b"\3"), c.DAMAGED),
        *((with_address(start, rest), c.DAMAGED) for start, rest in (
            (4, b"scouts/x"), (4, b"example."), (2, b"/x"), (4, b"WWW.example.org"), (3, b"example.org"))))]


def refused_tokens():
    good = token(1)
    old = b"\2" + good[1:25]
    zero = c.TOKEN_FIELDS.pack(c.TOKEN_VERSION, 1, 0, NOW, UID, bytes(8))
    return [{"token": bad.hex(), "why": why} for bad, why in (
        (good[:-1] + bytes([good[-1] ^ 1]), "signature not valid"), (zero + c.sign(key("team 1"), zero), "counter 0"),
        (old + c.sign(key("team 1"), old), "version of the current contract"))]


def card_contents():
    """What is on a card of team 1 that carries a token, and the key that opens it."""
    file_key, data = player_code(c.HUNTER).file_key, token(1)
    record = bytes([len(data)]) + data
    return {"card_uid": UID.hex(), "token_file_key": file_key.hex(), "key_3": cards.card_key(file_key, UID, 3).hex(),
            "ntag424_token_file": record.ljust(128, b"\0").hex(), "ntag424_public_status": bytes([1, 1, 2]).hex(),
            "ntag424_public_status_no_team": bytes([1, 0, 1]).hex(),
            "ntag21x_pages_15_to_39": (cards.MARK + b"\1" + record[:1] + bytes(3) + data).ljust(100, b"\0").hex(),
            "ntag21x_page_15_no_team": (cards.MARK + b"\0").hex()}


def in_parts(data, size):
    return {"most_at_once": size, "data": data.hex(), "parts": [part.hex() for part in x.parts(data, size)]}


def main():
    captured, own = (token(1), token(3, 200, c.MAX_COUNTER)), (token(TEAM, LEADER),)
    hunter, receiver = player_code(c.HUNTER), player_code(c.RECEIVER)
    answer = lambda kind, tokens: x.results_answer(kind, tokens, [x.ACCEPTED, x.REFUSED][:len(tokens)])  # noqa: E731
    examples = {
        "note": "Throwaway keys, for testing implementations only. Signatures are random, so a new app makes different but "
                "equally valid ones.",
        "now": NOW, "start": START, "end": END, "team": TEAM, "leader_number": LEADER, "animals": ANIMALS, "link": LINK,
        "game_id": hunter.game.hex(), "token_file_key": FILE_KEY.hex(), "join_key": JOIN_KEY.hex(),
        "team_public_keys": {team: point.hex() for team, point in TEAM_KEYS.items()},
        "team_private_key": secret(f"team {TEAM}").hex(),
        "leader_code": example_code(leader_code()), "hunter_code": example_code(hunter), "receiver_code": example_code(receiver),
        "receiver_code_without_link": example_code(player_code(c.RECEIVER, 2, "")),
        "hunter_code_4_teams_www_address": example_code(player_code(c.HUNTER, 4, "https://www.example.org")),
        "hunter_code_longest_address": example_code(player_code(c.HUNTER, 7, "https://example.org/".ljust(44, "x"))),
        "refused_codes": refused_codes(),
        "hunter_pass": hunter.entry.to_bytes().hex(), "receiver_pass": receiver.entry.to_bytes().hex(),
        "tokens": [{"team": t, "leader_number": n, "counter": i, "issued": NOW, "card_uid": UID.hex(),
                    "join_key": leader_key(t, n).hex(), "mark": data[17:25].hex(), "token": data.hex()}
                   for (t, n, i), data in zip(((1, 0, 7), (3, 200, c.MAX_COUNTER), (TEAM, LEADER, 7)), captured + own)],
        "refused_tokens": refused_tokens(),
        "card": card_contents(),
        "announcements": [{"kind": a.kind, "team": a.team, "score": a.score, "uuid": a.uuid()} for a in (
            x.Announcement(x.MASTER_JOIN, 0, hunter.game), x.Announcement(x.MASTER_RECEIVES, 0, hunter.game),
            x.Announcement(x.LEADER_RECEIVES, TEAM, hunter.game, 12), x.Announcement(x.LEADER_RECEIVES, 7, hunter.game),
            x.Announcement(x.RECEIVER_SCORE, TEAM, hunter.game, x.NOT_TOLD - 1), x.Announcement(x.RECEIVER_SCORE, TEAM, hunter.game),
            x.Announcement(x.LEADER_SHOWS_CODE, TEAM, hunter.game))],
        "join": exchange("join message", "game master", "leader phone", x.JoinRequest(INVITE, public("leader phone")).to_bytes(),
                         joined().to_bytes()),
        "join_refused": exchange("late join message", "game master", "leader phone",
                                 x.JoinRequest(bytes(16), public("leader phone")).to_bytes(),
                                 x.NOT_JOINED),
        "team_kind": exchange("kind message", "game master", "leader phone", x.TeamKind(1, TEAM, LEADER, x.HUNTERS).to_bytes(),
                              x.KIND_STORED),
        "hunter_hand_in": exchange("hunter message", "leader message", "hunter phone",
                                   x.HandIn(False, 5, hunter.entry, public("hunter phone"), captured).to_bytes(),
                                   answer(x.HAND_IN, captured)),
        "receiver_hand_in": exchange("receiver message", "game master", "receiver phone",
                                     x.HandIn(False, 300, receiver.entry, public("receiver phone"), own).to_bytes(),
                                     answer(x.HAND_IN, own)),
        "leader_hand_in": exchange("leader's hand-in", "game master", "leader phone",
                                   x.LeaderHandIn(True, 2, TEAM, LEADER, captured).to_bytes(), answer(x.LEADER_HAND_IN, captured)),
        "empty_hand_in": exchange("empty hand-in", "game master", "leader phone", x.LeaderHandIn(False, 3, TEAM, LEADER, ()).to_bytes(),
                                  answer(x.LEADER_HAND_IN, ())),
        "in_parts": [in_parts(secret("parts") * 40, 500), in_parts(secret("parts") * 3, 20)],
        "unreadable": x.UNREADABLE.hex(),
    }
    (HERE / "examples.json").write_text(json.dumps(examples, indent=2) + "\n")


if __name__ == "__main__":
    main()
