# Demo protocol

Setup version 5. Version 4 had no refusals and used a fixed nonce for answers, and is no longer accepted. The rules that go with
these formats are in [CONTRACT.md](CONTRACT.md).

What a phone app must do to work with the demo Master: read the setup QR, join the game, take
tokens off cards, and hand them in over Bluetooth LE. The Android app follows this, and an iPhone app can be built from it.

[`tests/examples.json`](tests/examples.json) has a worked example of every step, made with throwaway
keys. A new app should reproduce those values before it is tried on real cards. Signatures are random by
nature: a new app should verify the ones in the examples, and use them to rebuild the messages.

All numbers are big-endian unless stated otherwise. `||` joins bytes.

## 1. Setup QR

JSON text, with keys in hex:

| Field | Meaning |
|---|---|
| `ctfdemo` | Setup version: 5. Refuse anything else |
| `role` | 1 = collector, 2 = hunter |
| `team` | Team whose tokens this phone takes off cards |
| `pub` | That team's public key (P-256, 65 bytes, starts with `04`), to verify tokens |
| `mk` | Master's public key (same format), to encrypt messages |
| `inv` | One-time invite (16 bytes) |

- Every QR is for one phone. After scanning, the phone joins (section 4) and only then gets the key that opens
  cards. The QR itself holds no card key.
- If `pub` differs from the previous setup, this is another Master: forget all stored tokens.
- Scanning another QR of the same Master replaces the grant, but keeps tokens that are not handed in yet.

## 2. Cards

NTAG424 DNA, application `D2760000850101`, file 3 (128 bytes, encrypted communication).

- An onboarded card reports version `42` (hex) for all five keys. `GetKeyVersion` works without a login.
- The app logs in with key 3 = AES-CMAC(token file key, `01` || UID (7 bytes) || `03`). It gets the token file key
  when it joins.
- Login is `AuthenticateEV2First`; reading and writing use `CommMode.Full`. See NXP's application note
  AN12196, or `Ntag424.java`.
- File contents: length byte || token || zeros. A length of 0 means empty, whatever follows. A length of 90 is a
  flag's receipt: treat the card as empty and leave the receipt on it. Refuse any other length.

### Public status

The last three bytes of file 2 (offset 253) can be read by any phone, without joining. The start of file 2 is for a link for whoever
finds the card, see [CONTRACT.md](CONTRACT.md), section 9.

| Byte | Values |
|---|---|
| 253: format | 1. Anything else: unknown status |
| 254: team | 0 = not set, 1 = team A, 2 = team B, and so on |
| 255: status | 0 = not set, 1 = empty, 2 = carries a token. Show any other value as unknown |

- Read it without a login: select the application, check that key 3 has version `42`, and send a plain
  `ReadData` for file 2. A card without that key version is not a game card.
- Onboarding sets the file to encrypted communication, reading for everyone and writing with key 3
  (`ChangeFileSettings` with `03 30 E3`; new cards have `00 E0 EE`).
- It is **information, not proof**: it is not signed, and it can be out of date. Only file 3 counts.

### Token (89 bytes)

| Bytes | Field |
|---|---|
| 0 | Token version: 2 |
| 1 | Team |
| 2–5 | Counter. Team and counter together are the token's number |
| 6–9 | Issue time, Unix seconds |
| 10–16 | UID of the card |
| 17–24 | Latitude and longitude, not used yet (0) |
| 25–88 | ECDSA P-256 signature with SHA-256 over bytes 0–24, as *r* || *s* (32 bytes each) |

### Taking a token

1. Check the key version, log in with key 3, and read the file.
2. If it is empty and this card has a pending token, the previous tap succeeded: go to step 6.
   If it is empty and nothing is pending, refuse. If it holds a receipt for the pending token itself, a flag took
   that token: drop the pending entry and refuse.
3. Check the signature, token version, team, and that the UID in the token is the card's UID. Refuse a
   token whose number was collected before.
4. Save the token as pending for this card, **on disk, before changing the card**.
5. Write 128 zeros and read the file back to check it.
6. Store the token as collected and remove the pending entry, in one step.
7. If the public status is not "empty", write 1 to its last byte. If that fails, ignore it: the token is
   already in. Also do this when step 2 finds an empty card, which repairs an outdated status.

Read the public status in step 1, before the login: afterwards the card uses encrypted communication.

If the connection breaks, ask the player to tap the same card again and start at step 1.

### One tap, one action

A phone can lose a card that is held still for up to about half a second, and then report it as new. After a finished
tap (token taken, card empty, refused or only checked), ignore the same card until it has been away for 1.5 s.
Otherwise a card that was only checked has its token taken a moment later. After a **failed** tap, don't wait: the
player must be able to tap again at once. The same goes when the player asks to check a card: answer at once, also if
the card is still there.

### NTAG213, 215 and 216

Recognise it by the type of tag, not by trying commands: a wrong command breaks the connection. On Android it is a tag
with `NfcA` and without `IsoDep`, with SAK 0. Byte 2 of page 3 is `12`, `3E` or `6D`. A MIFARE Classic has bit 3 of the SAK set.

- Read: `30` || page; the tag returns 16 bytes, four pages. Write: `A2` || page || 4 bytes; the tag returns `0A`.
- There is no login. For the pages and the rules, see [CONTRACT.md](CONTRACT.md), section 7.
- Taking a token follows the same steps as above, with these differences: read the token from page 17 up, empty the
  tag by writing four zeros to page 16, and skip the public status.

## 3. Messages over Bluetooth LE

Joining and handing in work the same way: the phone offers one message, and the Master fetches it and
writes back an answer.

The phone offers the service (peripheral), and the Master connects to it (central). No pairing. The phone
advertises the service only while it has a message for the Master.

| UUID | Use | Access |
|---|---|---|
| `7c9e0001-5a1d-4c3b-9f27-c7fde3000001` | Service | – |
| `7c9e0002-…` (rest the same) | Select a part of the message: part number, 2 bytes | Write with response |
| `7c9e0003-…` | The selected part, at most 500 bytes; empty after the last one | Read |
| `7c9e0004-…` | Part of the answer | Write with response |

Reads can come in pieces with a growing offset. Every new connection starts from the beginning.

An iPhone isn't told when a connection starts or ends. So the Master starts every connection by selecting part 0, and an iPhone then
forgets the parts of an earlier answer. It can't close a connection either: without requests for 15 s it only counts the Master as gone.

### Message, from phone to Master

The phone has one lasting P-256 key pair, the **phone key**, kept in secure storage. For every message it
also makes a new pair, the **message key**.

- *shared* = ECDH(private message key, `mk`), the 32-byte x coordinate
- *keys* = HKDF-SHA256(*shared*, no salt, info = `"ctfdemo-keys-2"` || public message key || `mk`),
  64 bytes: the first 32 for the message, the last 32 for the answer
- *signature* = ECDSA P-256 with SHA-256, made with the phone key, over
  `"ctfdemo-message-2"` || public message key || `mk` || *content*; as *r* || *s*
- *body* = public message key (65 bytes) || AES-256-GCM(message AES key, *content* || *signature*,
  additional data = public message key)
- Message = length of *body* (4 bytes) || *body*, cut into parts of 500 bytes

GCM uses a nonce of 12 zero bytes and appends its 16-byte tag. That is safe only because every message key
encrypts a single message: **never use one for different contents.**

### Answer, from Master to phone

*sealed answer* = nonce (12) || AES-256-GCM(answer AES key, nonce, *answer*, no additional data)

The nonce is random and new for every answer: after a broken connection the Master may answer the same message
again, with other contents. Every part starts with its part number and the total number of parts (2 bytes each). The phone stores the result **before** it confirms
the last write. Without a complete, valid answer it changes nothing and tries again with a new message.

### Refusal

If the Master refuses a whole message, it says why and then disconnects. The phone keeps everything it has.

*answer* = `00` || reason (1)

| Reason | Meaning | What the player can do |
|---|---|---|
| 1 | Not understood: unknown kind, wrong length | Update the app |
| 2 | Not signed by the phone it claims to be from | Join again with a new QR |
| 3 | No valid grant | Join again with a new QR |
| 4 | Not readable: meant for another Master | Go to the right Master |
| 5 | The Master has a problem, such as a full disk | Try again later |

A Master that can't read the message can't encrypt an answer either. It then writes one part of 5 bytes without
encryption: `FF FF 00 00` || reason. Anyone nearby could send that, so the phone **shows it but keeps waiting** for
the right Master. It stops only after an encrypted answer, encrypted refusals included.

A single refused token, or an invite that is no longer valid, is not a refusal of the message: see the statuses
in sections 4 and 5.

### Waiting times

| Who | What | Time |
|---|---|---|
| Phone | Offers a message to the Master | 120 s, but doesn't stop in the middle of an exchange |
| Phone | Closes a connection without any request | after 15 s |
| Phone | Announces itself again after a broken connection | at once |
| Phone | Closes Bluetooth after confirming the last part | after 0.5 s |
| Master | Looks for a phone | 60 s; with a QR on screen until that is closed |
| Master | Waits for the connection | 30 s |
| Master | Waits for the phone's services | 15 s |
| Master | Waits for one read or write | 10 s |
| Master | Whole exchange, once connected | 60 s |
| Master | Pause before trying again after a failure | 2 s |

If a time runs out, that side disconnects. That is never harmful: the phone changes nothing without an answer, and
the Master gives the same result when the message is repeated.

## 4. Joining

- *content* = `03` || invite (16) || public phone key (65)
- *answer* = `03` || status (1), and if the status is 1 also || grant (136) || token file key (16)

| Status | Meaning |
|---|---|
| 1 | Joined; the grant and the token file key follow. Store them in one step |
| 2 | The invite was used by another phone, or replaced by a newer one. Ask for a new QR |

The same phone may repeat a request with the same invite and gets the same grant.

### Grant (136 bytes)

| Bytes | Field |
|---|---|
| 0 | Grant version: 1 |
| 1 | Team of this phone: 1 for collectors, 2 for hunters |
| 2 | Role: 1 = collector, 2 = hunter |
| 3–6 | Issue time, Unix seconds |
| 7–71 | Public phone key |
| 72–135 | Signature of the team key over `"ctfdemo-grant-1"` || bytes 0–71, as *r* || *s* |

The phone checks that the role is the one from the QR and that the key is its own. In the demo the Master
holds both team keys; in the real game each team leader would hold one.

## 5. Handing in

- *content* = `02` || grant (136) || number of tokens (2) || tokens
- *answer* = `02` || number of tokens (2) || per token: team (1), counter (4), status (1)

| Status | Meaning |
|---|---|
| 1 | Counted. Also given when the same phone hands the token in again |
| 2 | Already counted from another phone |
| 3 | Refused: not a valid token, or not one this role may hand in |

The answer must list exactly the tokens that were sent, in the same order. The phone then removes them,
whatever their status.

The Master checks the grant's signature, that the message is signed by the phone key in the grant, and
every token. A collector may only hand in tokens of its own team, and a hunter only those of the other
team. Each token number counts once, and **capture beats collect**: a token from a hunter counts as captured,
also when a collector had handed it in earlier.

## Limits of this demo

- Every phone that joined has the token file key, so a modified app could empty or overwrite any token file. It
  can't make a valid token, or change a card's keys or settings.
- Grants can't be withdrawn and don't expire.
- A pending token whose card never comes back is not handed in.
- Someone who gets hold of the Master's private key can read messages recorded earlier.
