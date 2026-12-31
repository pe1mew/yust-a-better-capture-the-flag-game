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
    return c.LeaderCode(NOW, TEAM, INVITE, public("game master"))


def joined():
    return x.Joined(TEAM, LEADER, 300, START, END, FILE_KEY, JOIN_KEY, secret(f"team {TEAM}"), ANIMALS, tuple(TEAM_KEYS.values()), LINK)


def token(team, leader=0, counter=7):
    return c.make_token(key(f"team {team}"), team, leader, counter, NOW, UID)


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
            "answer_plain": answer.hex(), "answer": seal(answer), "refusal": seal(bytes([x.REFUSAL, x.NOT_ALLOWED]))}


def example_code(code):
    return {"text": c.code_text(code), "bytes": code.to_bytes().hex()}


def main():
    captured, own = (token(1), token(3, 2, c.MAX_COUNTER)), (token(TEAM, LEADER),)
    hunter, receiver = player_code(c.HUNTER), player_code(c.RECEIVER)
    answer = lambda kind, tokens: x.results_answer(kind, tokens, [x.ACCEPTED, x.ALREADY_ACCEPTED][:len(tokens)])  # noqa: E731
    examples = {
        "note": "Throwaway keys, for testing implementations only. Signatures are random, so a new app makes different but "
                "equally valid ones.",
        "now": NOW, "start": START, "end": END, "team": TEAM, "leader_number": LEADER, "animals": ANIMALS, "link": LINK,
        "game_id": hunter.game.hex(), "token_file_key": FILE_KEY.hex(), "join_key": JOIN_KEY.hex(),
        "team_public_keys": {team: point.hex() for team, point in TEAM_KEYS.items()},
        "team_private_key": secret(f"team {TEAM}").hex(),
        "leader_code": example_code(leader_code()), "hunter_code": example_code(hunter), "receiver_code": example_code(receiver),
        "receiver_code_without_link": example_code(player_code(c.RECEIVER, 2, "")),
        "hunter_pass": hunter.entry.to_bytes().hex(), "receiver_pass": receiver.entry.to_bytes().hex(),
        "tokens": [{"team": t, "leader_number": n, "counter": i, "issued": NOW, "card_uid": UID.hex(), "token": data.hex()}
                   for (t, n, i), data in zip(((1, 0, 7), (3, 2, c.MAX_COUNTER), (TEAM, LEADER, 7)), captured + own)],
        "announcements": [{"kind": a.kind, "team": a.team, "score": a.score, "uuid": a.uuid()} for a in (
            x.Announcement(x.MASTER_JOIN, 0, hunter.game), x.Announcement(x.MASTER_RECEIVES, 0, hunter.game),
            x.Announcement(x.LEADER_RECEIVES, TEAM, hunter.game, 12), x.Announcement(x.RECEIVER_SCORE, TEAM, hunter.game),
            x.Announcement(x.LEADER_SHOWS_CODE, TEAM, hunter.game))],
        "join": exchange("join message", "game master", "leader phone", x.JoinRequest(INVITE, public("leader phone")).to_bytes(),
                         joined().to_bytes()),
        "team_kind": exchange("kind message", "game master", "leader phone", x.TeamKind(TEAM, LEADER, x.HUNTERS).to_bytes(),
                              x.KIND_STORED),
        "hunter_hand_in": exchange("hunter message", "leader message", "hunter phone",
                                   x.HandIn(False, hunter.entry, public("hunter phone"), captured).to_bytes(),
                                   answer(x.HAND_IN, captured)),
        "receiver_hand_in": exchange("receiver message", "game master", "receiver phone",
                                     x.HandIn(False, receiver.entry, public("receiver phone"), own).to_bytes(),
                                     answer(x.HAND_IN, own)),
        "leader_hand_in": exchange("leader's hand-in", "game master", "leader phone",
                                   x.LeaderHandIn(True, TEAM, LEADER, captured).to_bytes(), answer(x.LEADER_HAND_IN, captured)),
        "unreadable": x.UNREADABLE.hex(),
    }
    (HERE / "examples.json").write_text(json.dumps(examples, indent=2) + "\n")


if __name__ == "__main__":
    main()
