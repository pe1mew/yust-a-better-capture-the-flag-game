# Next protocol (draft)

The formats that go with the [next contract](CONTRACT.md). **Draft, 1 January 2027.** The formats are built in
Python and tested: [codes.py](codes.py) for sections 1 and 2, and [exchange.py](exchange.py) for the rest, with worked examples in
[tests/examples.json](tests/examples.json). The app in [android/](android) has everything for joining and for handing in, by a hunter,
a receiver or a leader, and for the leader who receives. Bluetooth is built between a hunter and the leader, and to a Game Master on a Mac; the demo follows the current [PROTOCOL.md](../PROTOCOL.md).

What stays: section 2 of the current protocol (cards and taking a token), with the changes in sections 2 and 3 of the next contract. What
changes: step 2 of taking a token (C18 of the contract), a token has version 3 (section 2), page 15 of a tag starts with `43 46 03`, and `tests/examples.json` has a
card with a token under `card`. Also the codes, who announces and who connects, and the contents of the messages. All numbers are big-endian. `||` joins bytes.

## 1. Codes

A code is text: `CTF7:` followed by the bytes below in **base45** (RFC 9285). The 7 is the setup version; the demo uses 5, and 6 had no kind of team in the leader's code. All these
characters fit the compact mode of a QR code, so it stays small. Use error correction level L.

Public keys are P-256 points in **compressed** form, 33 bytes, in the codes and in the answer to a leader (section 4). Everywhere else,
they are the full 65 bytes. Times are Unix seconds.

The **game ID** is the first 4 bytes of SHA-256 of the Game Master's public message key (65 bytes).

### Leader's code (60 bytes)

For one phone. Shown by the Game Master.

| Bytes | Field |
|---|---|
| 0 | Kind: 1 |
| 1–4 | Game ID |
| 5–8 | Time this code was made |
| 9 | Team |
| 10–25 | One-time invite, random |
| 26–58 | Game Master's public message key |
| 59 | Kind of team: 1 = hunted, 2 = hunters, as the Game Master chose or an earlier leader told; 0 = the leader decides |

The invite stays the same while the code is refreshed, until a phone uses it or the leader is replaced.

The app checks that the team is 1 to 7, that the kind of team is 0 to 2, and that the game ID belongs to the key. It asks the leader whether
the kind is right, or which it is if that is 0, and then joins over Bluetooth (section 4).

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
| the rest | The web address, see below |

In a receiver's code, the app checks that the game ID belongs to the Game Master's key, as in the leader's code. A hunter's phone can't check
it. It also refuses a team above *N*, an unknown animal, two teams with the same animal, and an end that isn't after the start.

**Web address:** a byte for the first part (`04` = `https://`, `02` = `https://www.`), then at most 36 characters, each a byte from 33 to 126.
Only `https`. The name of the site, up to the first `/` and with `www.` included, must have a dot that isn't at its start or end. An address
that starts with `https://www.`, in upper or lower case, is always written with `02`. The
reader refuses what a writer may not write; otherwise a leader could store an address that no code can hold.

Animals: 1 fox, 2 owl, 3 frog, 4 tiger, 5 bear, 6 wolf, 7 bee, 8 rabbit, 9 eagle, 10 hedgehog, 11 squirrel, 12 turtle.

### Sizes

Measured with Apple's QR generator at level L, and read back. The demo's code of today is 73 modules wide, and the Galaxy S9 and iPhone XR
scan that from a computer screen.

| Code | Bytes | Modules |
|---|--:|--:|
| Leader | 60 | 33 |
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

### Mark of a token

A token is 89 bytes: version 3 (1) || team (1) || leader number (1) || counter (3) || time made (4) || card UID (7) || *mark* (8) || signature
by the team key over the first 25 bytes (64).

The counter is at least 1.

*mark* = first 8 bytes of HMAC-SHA256(join key, `"ctf-token-3"` || bytes 0 to 16 of the token)

Only the Game Master can check it, with the join key of that team and leader number, and compares in constant time.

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
| `VVVV` | Number of tokens received, for kinds 3 and 4, at most `FFFE`. Tokens with the same number count once. `FFFF` = not told, and for all other kinds |

| Kind | Who | When | Can be connected to |
|---|---|---|:-:|
| 1 | Game Master | A game is being set up, and leaders can join | yes |
| 2 | Game Master | Receiving tokens | yes |
| 3 | Leader of hunters | Receiving tokens. Also the score for a scoreboard (G53) | yes |
| 4 | Receiver | Only the score for a scoreboard (G53) | no |
| 5 | Leader | Showing the code for players | no |

- Look for UUIDs that start with `7c9e0010-5a1d-4c3b`, in upper or lower case: an iPhone gives capitals. Ignore a kind that you don't know, and
  a team that doesn't fit: 0 for kinds 1 and 2, and 1 to 7 for the others.
- Announcements are not signed: anyone can imitate one. They only help to find the right phone; the encryption protects the contents.
- They show who is near. Another team could notice a receiver or leader in the dark this way, so the score can be switched off (G53). A
  receiver then announces nothing.
- An iPhone does this only with the app open and the screen on.
- On Android, the sender lets Android look for the receiver, and the player confirms it on Android's own screen (D7 of the contract). The
  filter must be the raw bytes of the announcement: on Android 10, a filter on the service never matches ([trial](trial/README.md)).
  The player confirms **at each hand-in**, because a phone changes its address: after 18 minutes the earlier choice no longer worked. After
  the exchange, the app has Android forget the choice. Android stops looking after 20 s without telling the app.

### Service

After connecting, the service always has the same UUID:

| UUID | Use | Access |
|---|---|---|
| `7c9e0011-5a1d-4c3b-9f27-c7fde3000001` | Service | – |
| `7c9e0012-…` (rest the same) | Part of the message | Write with response |
| `7c9e0013-…` | Select a part of the answer: part number, 2 bytes | Write with response |
| `7c9e0014-…` | The selected part of the answer. Empty: not ready yet | Read |

- Every part, of a message or an answer, is: part number (2) || number of parts (2) || data (at least 1 byte). A part is at most 500 bytes with this header,
  and no longer than the connection can write at once.
- The sender writes the whole message, selects part 0 of the answer, and reads. While the value is empty, it waits 0.2 s and reads again.
- Part 0 of a message starts from the beginning and forgets any earlier message of that phone. An iPhone isn't told when a connection
  starts.
- Parts come in order, all with the same number of parts. After a wrong part, or a message that is too large, the write fails, and only part 0
  is accepted. There is no answer. Selecting a part that doesn't exist fails too.
- The receiver keeps every connection apart, so that several phones can hand in at once. It refuses a message of
  more than 64 kB (65,536 bytes); the largest hand-in is about 45 kB.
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
| 1 | Not understood: unknown kind, wrong length, more than 500 tokens, or another value than 0 and 1 for *more*, or 1 and 2 for the kind of team. Also a kind that this phone doesn't receive |
| 2 | Not signed by the phone it claims to be from |
| 3 | The pass is not valid here, also when its role doesn't fit (a leader takes hunters, the Game Master receivers), or this is not the current leader |
| 5 | The receiver has a problem, such as a full disk |

A receiver that can't read a message answers with one part, not encrypted: `FF FF 00 00 04`. Anyone could send that, so the sender keeps
trying until its time is over. After the second time it already tells the user, who may have to scan a new leader's code.

### Waiting times

| Who | What | Time |
|---|---|---|
| Sender | Looks for the receiver | 60 s |
| Sender | Waits for the connection and services | 15 s |
| Sender | Waits for one read or write | 10 s |
| Sender | Waits for the answer to be ready | 20 s |
| Sender | Sends one message and reads its answer | 120 s in all |
| Sender | Pause before trying again after a failure | 2 s, until the 60 s are over |
| Receiver | Forgets a message that got no new part | after 15 s |
| Receiver | Announces itself | as long as its screen says that it receives |

These are proposals, not measured. A broken connection is never harmful: the sender changes nothing without an answer, and a repeated message
gets the same result.

### Checking an answer

The sender checks the whole answer before it changes anything. If a check fails, it changes nothing and tries again, as after a broken
connection.

- A hand-in: the same kind, exactly the tokens that were sent, in the same order, and only the statuses of section 5.
- Joining: the same length as its fields say, team 1 to *N*, the rules for animals, times and the web address of section 1, only valid public
  keys, and a private key that belongs to the public key of the own team.
- Hunted or hunters: exactly `07 01`.

### Sequence number

Every message of kinds 5, 6 and 7 has a **sequence number** of 4 bytes. It counts up for every message that a phone makes, and is stored before
it is used. It starts at 1 with a new phone key or in a new game, and **goes on counting when the phone leaves a game and joins the same one
again**: otherwise the Game Master takes its messages for old ones. A player's phone that can't read its last number any more goes on from the time
in the code: that is higher. A phone that tries again makes a new message with a new number. It makes a message, with its
number, only after the answer to the one before, also when something else is sent in between. The Game Master uses it for H10; a leader ignores it.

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

- *content* = `07` || sequence number (4) || team (1) || leader number (1) || 1 = hunted, 2 = hunters
- *plain answer* = `07` || 1

Signed with the leader's phone key, which the Game Master knows. The leader's phone sends it after joining, also if the leader agrees
with the kind in the code, and after every change, which the app allows until the start (D4), as long as it finds the Game Master's announcement. If that fails, nothing is wrong: the Game
Master goes by its own choice, or shows the kind as unknown.

## 5. Handing in

**With a pass**, from a hunter to the leader (announcement 3), or from a receiver to the Game Master (announcement 2):

- *content* = `05` || more (1) || sequence number (4) || pass (23) || public phone key (65) || number of tokens (2) || tokens (89 each)

**By a leader** to the Game Master (announcement 2):

- *content* = `06` || more (1) || sequence number (4) || team (1) || leader number (1) || number of tokens (2) || tokens (89 each)

*more* is 1 if another message follows, and 0 for the last one. A message has at most 500 tokens, and may have none.

- *plain answer* = the kind of the message || number of tokens (2) || per token: team (1), number (4), status (1)

| Status | Meaning |
|---|---|
| 1 | Accepted. Also given when the same phone hands the token in again |
| 2 | Already accepted from another phone |
| 3 | Refused: not valid, or not one that this role may hand in |

The answer lists exactly the tokens that were sent, in the same order. The phone then marks them as handed in, whatever their status, but
keeps them (T8).

- The receiver checks the signature of the message: with the phone key in the message for kind 5, and with the stored phone key of the
  current leader for kind 6.
- A pass belongs to no phone in particular, so everyone who scanned the code can use it. The phone key only makes sure that repeating gives
  the same status.
- A leader first merges the own captured tokens (G39) with those of the hunters, and hands in each once. Two tokens with
  the same number but other bytes both go (T13).

## 6. To test before it is final

- Several hunters handing in at once.
- A stranger who connects and sends nothing: the leader's phone doesn't close that connection, and a phone has only a few.
- Going on after a lost connection, and a greater distance.

Already tried with the [trial apps](trial/README.md), on a Galaxy S9 and an iPhone XR: the announcement in the UUID, one phone connecting to
the other, and a message as large as 500 tokens, in both directions; and scanning the largest code, in both directions,
in the light and in the dark. A Mac can also announce and receive in this way, tried with the S9 as sender: every message arrived, but some
connections broke first.

An app in another language must read every worked example in [tests/examples.json](tests/examples.json), refuse the codes and tokens that are
listed there as refused, and make the same codes, passes, marks and parts.
There, `why` is `not a code`, `other version` (also for an unknown kind), `damaged`, or `wrong time`, which is checked last.
`tests/make_examples.py` makes that file, and `tests/test_next.py` tests the Python code.
