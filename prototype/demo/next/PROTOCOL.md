# Next protocol (draft)

The formats that go with the [next contract](CONTRACT.md). **Draft, 31 December 2026.** The formats are built in
Python and tested: [codes.py](codes.py) for sections 1 and 2, and [exchange.py](exchange.py) for the rest, with worked examples in
[tests/examples.json](tests/examples.json). No app or Master uses them yet: the demo follows the current [PROTOCOL.md](../PROTOCOL.md).

What stays: section 2 of the current protocol (cards and taking a token), with the changes in sections 2 and 3 of the next contract. What
changes: the codes, who announces and who connects, and the contents of the messages. All numbers are big-endian. `||` joins bytes.

## 1. Codes

A code is text: `CTF6:` followed by the bytes below in **base45** (RFC 9285). The 6 is the setup version; the demo uses 5. All these
characters fit the compact mode of a QR code, so it stays small. Use error correction level L.

Public keys are P-256 points in **compressed** form, 33 bytes, in the codes and in the answer to a leader (section 4). Everywhere else,
they are the full 65 bytes. Times are Unix seconds.

The **game ID** is the first 4 bytes of SHA-256 of the Game Master's public message key (65 bytes).

### Leader's code (59 bytes)

For one phone. Shown by the Game Master.

| Bytes | Field |
|---|---|
| 0 | Kind: 1 |
| 1–4 | Game ID |
| 5–8 | Time this code was made |
| 9 | Team |
| 10–25 | One-time invite, random |
| 26–58 | Game Master's public message key |

The invite stays the same while the code is refreshed, until a phone uses it or the leader is replaced.

The app checks that the game ID belongs to the key, and then joins over Bluetooth (section 4).

### Hunters' and receivers' code

For any number of phones. Shown by the leader. *N* is the number of teams.

| Bytes | Field |
|---|---|
| 0 | Kind: 2 = hunter, 3 = receiver |
| 1–4 | Game ID |
| 5–8 | Time this code was made |
| 9 | Team |
| 10 | Leader number |
| 11–14 | Start of the game |
| 15–18 | End of the game |
| 19–34 | Secret of the pass (section 2) |
| 35–50 | Token file key |
| 51–83 | Public key to hand in to: the leader's for a hunter, the Game Master's for a receiver |
| 84 | *N*, 2 to 7 |
| 85 to 84 + *N* | The animal of each team, from team 1 |
| then 33 each | Public team keys. Hunter: of all other teams, in order. Receiver: of the own team only |
| then 1 | Length of the rest, 0 for no web address |
| the rest | The web address: a byte for the first part (`04` = `https://`, `02` = `https://www.`), then at most 36 characters |

In a receiver's code, the app checks that the game ID belongs to the Game Master's key, as in the leader's code. A hunter's phone can't check
it. It also refuses a team above *N*, an unknown animal, and an end that isn't after the start.

Animals: 1 fox, 2 owl, 3 frog, 4 tiger, 5 bear, 6 wolf, 7 bee, 8 rabbit, 9 eagle, 10 hedgehog, 11 squirrel, 12 turtle.

### Sizes

Measured with Apple's QR generator at level L, and read back. The demo's code of today is 73 modules wide, and the Galaxy S9 and iPhone XR
scan that from a computer screen.

| Code | Bytes | Modules |
|---|--:|--:|
| Leader | 59 | 33 |
| Receiver, 7 teams, longest web address | 163 | 49 |
| Hunter, 2 teams, longest web address | 158 | 49 |
| Hunter, 4 teams, longest web address | 226 | 57 |
| Hunter, 7 teams, no web address | 291 | 61 |
| Hunter, 7 teams, longest web address | 328 | 65 |

## 2. Pass

*secret* = first 16 bytes of HMAC-SHA256(join key, `"ctf-pass-1"` || role || team || leader number || time made (4))

A **pass** is 23 bytes: role (1) || team (1) || leader number (1) || time made (4) || *secret* (16). Role is 2 for a hunter and 3 for a
receiver, as in the code. The phone puts it together from the code and sends it with every hand-in.

To check it, calculate the secret again with the join key of that team and leader number, and compare in constant time. For a leader who was
replaced, the Game Master also checks that the time is at most 2 minutes after the replacement (N4).

The join key is 32 random bytes. The Game Master makes one for each leader.

## 3. Bluetooth LE

**The one who receives announces itself, and the one who has something to send connects.** That is the other way round from the demo, where the
phone announces and the Master connects. It lets a leader stay ready while hunters come one after another. No pairing.

### Announcement

An iPhone can only announce service UUIDs, so the information is in the UUID itself. The phone announces one:

`7c9e0010-5a1d-4c3b-KKTT-GGGGGGGGVVVV`

| Part | Meaning |
|---|---|
| `KK` | Kind, see below |
| `TT` | Team, or 0 for the Game Master |
| `GGGGGGGG` | Game ID |
| `VVVV` | Number of tokens received, for kinds 3 and 4, at most `FFFE`. `FFFF` = not told, and for all other kinds |

| Kind | Who | When | Can be connected to |
|---|---|---|:-:|
| 1 | Game Master | A game is being set up, and leaders can join | yes |
| 2 | Game Master | Receiving tokens | yes |
| 3 | Leader of hunters | Receiving tokens. Also the score for a scoreboard (G53) | yes |
| 4 | Receiver | Only the score for a scoreboard (G53) | no |
| 5 | Leader | Showing the code for players | no |

- Look for UUIDs that start with `7c9e0010-5a1d-4c3b`, and ignore a kind that you don't know.
- Announcements are not signed: anyone can imitate one. They only help to find the right phone; the encryption protects the contents.
- They show who is near. Another team could notice a receiver or leader in the dark this way, so the score can be switched off (G53). A
  receiver then announces nothing.
- An iPhone does this only with the app open and the screen on.

### Service

After connecting, the service always has the same UUID:

| UUID | Use | Access |
|---|---|---|
| `7c9e0011-5a1d-4c3b-9f27-c7fde3000001` | Service | – |
| `7c9e0012-…` (rest the same) | Part of the message | Write with response |
| `7c9e0013-…` | Select a part of the answer: part number, 2 bytes | Write with response |
| `7c9e0014-…` | The selected part of the answer. Empty: not ready yet | Read |

- Every part, of a message or an answer, is: part number (2) || number of parts (2) || data. A part is at most 500 bytes, and no longer than
  the connection can write at once.
- The sender writes the whole message, selects part 0 of the answer, and reads. While the value is empty, it waits 0.2 s and reads again.
- Part 0 of a message starts from the beginning and forgets any earlier message of that phone. An iPhone isn't told when a connection
  starts.
- Parts come in order, all with the same number of parts. After a wrong part, only part 0 is accepted.
- The receiver keeps every connection apart, so that several phones can hand in at once. It refuses a message of
  more than 64 kB; the largest hand-in is about 45 kB.
- Reads can come in pieces with a growing offset.

### Encryption

As in the current protocol, with the public key of the receiver (*rk*, 65 bytes) in the place of `mk`, and with new labels, so that a message
of one version is never valid in the other:

- *keys* = HKDF-SHA256(ECDH(message key, *rk*), no salt, info = `"ctf-keys-3"` || public message key || *rk*), 64 bytes
- *signature* by the phone key over `"ctf-message-3"` || public message key || *rk* || *content*
- *message* = public message key (65) || AES-256-GCM(first 32 bytes, nonce of 12 zero bytes, *content* || *signature*, additional data =
  public message key)
- *answer* = nonce (12, random) || AES-256-GCM(last 32 bytes, nonce, *plain answer*)

The length in front of the message is gone, because every part says how many there are. **A message key encrypts a single message.** The
receiver stores the result before it makes the answer available, and the sender stores the answer before it disconnects.

### Refusal

*plain answer* = `00` || reason (1), and the sender keeps everything it has.

| Reason | Meaning |
|---|---|
| 1 | Not understood: unknown kind or wrong length |
| 2 | Not signed by the phone it claims to be from |
| 3 | The pass is not valid here, or this is not the current leader |
| 5 | The receiver has a problem, such as a full disk |

A receiver that can't read a message answers with one part, not encrypted: `FF FF 00 00 04`. Anyone could send that, so the sender shows it
and keeps looking until its time is over.

### Waiting times

| Who | What | Time |
|---|---|---|
| Sender | Looks for the receiver | 60 s |
| Sender | Waits for the connection and services | 15 s |
| Sender | Waits for one read or write | 10 s |
| Sender | Waits for the answer to be ready | 20 s |
| Sender | Pause before trying again after a failure | 2 s, until the 60 s are over |
| Receiver | Forgets a message that got no new part | after 15 s |
| Receiver | Announces itself | as long as its screen says that it receives |

These are proposals, not measured. A broken connection is never harmful: the sender changes nothing without an answer, and a repeated message
gets the same result.

## 4. A leader joins

To the Game Master, kind 1 or 2 of the announcements.

- *content* = `04` || invite (16) || public phone key (65)
- *plain answer* = `04` || status (1), and if the status is 1 also:

| Bytes | Field |
|---|---|
| 2 | Team |
| 3 | Leader number |
| 4–5 | Limit on the number of tokens, 0 = none |
| 6–9 | Start of the game |
| 10–13 | End of the game |
| 14–29 | Token file key |
| 30–61 | Join key |
| 62–93 | Team private key |
| 94 | *N* |
| 95 to 94 + *N* | Animals, as in the code |
| then 33 each | Public keys of all teams, from team 1 |
| then 1, and the rest | Web address, as in the code |

| Status | Meaning |
|---|---|
| 1 | Joined. Store everything in one step |
| 2 | The invite was used by another phone, or replaced. Ask for a new code |

The same phone may repeat the request, and gets the same answer. The leader's phone then makes its own message key pair, for the hunters'
code.

### Hunted or hunters

- *content* = `07` || team (1) || leader number (1) || 1 = hunted, 2 = hunters
- *plain answer* = `07` || 1

Signed with the leader's phone key, which the Game Master knows. The leader's phone sends it after the choice and after every change, as long
as it finds the Game Master's announcement. If that fails, nothing is wrong: the Game Master shows the kind as unknown.

## 5. Handing in

**With a pass**, from a hunter to the leader (announcement 3), or from a receiver to the Game Master (announcement 2):

- *content* = `05` || more (1) || pass (23) || public phone key (65) || number of tokens (2) || tokens (89 each)

**By a leader** to the Game Master (announcement 2):

- *content* = `06` || more (1) || team (1) || leader number (1) || number of tokens (2) || tokens (89 each)

*more* is 1 if another message follows, and 0 for the last one. A message has at most 500 tokens, and may have none.

- *plain answer* = the kind of the message || number of tokens (2) || per token: team (1), number (4), status (1)

| Status | Meaning |
|---|---|
| 1 | Accepted. Also given when the same phone hands the token in again |
| 2 | Already accepted from another phone |
| 3 | Refused: not valid, or not one that this role may hand in |

The answer lists exactly the tokens that were sent, in the same order. The phone then marks them as handed in, whatever their status, but
keeps them until the player leaves the game (T8).

- The receiver checks the signature of the message: with the phone key in the message for kind 5, and with the stored phone key of the
  current leader for kind 6.
- A pass belongs to no phone in particular, so everyone who scanned the code can use it. The phone key only makes sure that repeating gives
  the same status.
- A leader first merges the own captured tokens (G39) with those of the hunters, and hands in each number once.

## 6. To test before it is final

- Several hunters handing in at once.
- Going on after a lost connection, and a greater distance.

Already tried with the [trial apps](trial/README.md), on a Galaxy S9 and an iPhone XR: the announcement in the UUID, one phone connecting to
the other, and a message as large as 500 tokens, in both directions; and scanning the largest code, in both directions,
in the light and in the dark.

An app in another language must read every worked example in [tests/examples.json](tests/examples.json), and make the same codes and passes.
`tests/make_examples.py` makes that file, and `tests/test_next.py` tests the Python code.
