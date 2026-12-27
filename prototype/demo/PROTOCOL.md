# Demo protocol

What a phone app must do to work with the demo Master: read the setup QR, take tokens off cards, and
hand them in over Bluetooth LE. The Android app follows this, and an iPhone app can be built from it.

[`tests/examples.json`](tests/examples.json) has a worked example of every step, made with throwaway
keys. A new app should reproduce those values before it is tried on real cards.

All numbers are big-endian unless stated otherwise. `||` joins bytes.

## 1. Setup QR

JSON text, with keys in hex:

| Field | Meaning |
|---|---|
| `ctfdemo` | Setup version: 2. Refuse anything else |
| `team` | Team whose tokens this phone accepts |
| `pub` | Team public key (P-256, 65 bytes, starts with `04`), to verify tokens |
| `hik` | Master's hand-in public key (same format), to encrypt hand-ins |
| `cmk` | Card master key (16 bytes) |

If `pub` differs from the previous setup, this is another Master: forget all stored tokens.

## 2. Cards

NTAG424 DNA, application `D2760000850101`, file 3 (128 bytes, encrypted communication).

- An onboarded card reports version `42` (hex) for all five keys. `GetKeyVersion` works without a login.
- Card key *n* = AES-CMAC(`cmk`, `01` || UID (7 bytes) || *n*). The app only needs key 3.
- Login is `AuthenticateEV2First`; reading and writing use `CommMode.Full`. See NXP's application note
  AN12196, or `Ntag424.java`.
- File contents: length byte || token || zeros. A length of 0 means empty, whatever follows.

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
   If it is empty and nothing is pending, refuse.
3. Check the signature, token version, team, and that the UID in the token is the card's UID. Refuse a
   token whose number was collected before.
4. Save the token as pending for this card, **on disk, before changing the card**.
5. Write 128 zeros and read the file back to check it.
6. Store the token as collected and remove the pending entry, in one step.

If the connection breaks, ask the player to tap the same card again and start at step 1.

## 3. Hand-in over Bluetooth LE

The phone offers the service (peripheral), and the Master connects to it (central). No pairing.
The phone advertises the service only while the player is handing in.

| UUID | Use | Access |
|---|---|---|
| `7c9e0001-5a1d-4c3b-9f27-c7fde3000001` | Service | – |
| `7c9e0002-…` (rest the same) | Select a part of the message: part number, 2 bytes | Write with response |
| `7c9e0003-…` | The selected part, at most 500 bytes; empty after the last one | Read |
| `7c9e0004-…` | Part of the receipt | Write with response |

Reads can come in pieces with a growing offset. Every new connection starts from the beginning.

### Message, from phone to Master

The phone makes a new P-256 key pair for every hand-in.

- *shared* = ECDH(new private key, `hik`), the 32-byte x coordinate
- *keys* = HKDF-SHA256(*shared*, no salt, info = `"ctfdemo-handin-1"` || new public key || `hik`),
  64 bytes: the first 32 for the tokens, the last 32 for the receipt
- *plain* = `01` || phone ID (8 random bytes, made once) || number of tokens (2 bytes) || tokens
- *body* = new public key (65 bytes) || AES-256-GCM(tokens key, *plain*, additional data = new public key)
- Message = length of *body* (4 bytes) || *body*, cut into parts of 500 bytes

GCM uses a nonce of 12 zero bytes and appends its 16-byte tag. That is safe only because every key
encrypts a single message: **never reuse a key pair for different contents.**

### Receipt, from Master to phone

- *plain* = `01` || number of tokens (2 bytes) || per token: team (1), counter (4), status (1)
- Encrypted with AES-256-GCM and the receipt key, without additional data
- Every part starts with its part number and the total number of parts (2 bytes each)

| Status | Meaning |
|---|---|
| 1 | Counted. Also given when the same phone hands the token in again |
| 2 | Already counted from another phone |
| 3 | Refused: not a valid token |

The receipt must list exactly the tokens that were sent, in the same order. The phone removes the
tokens **only after a valid receipt**, and stores that before it confirms the last write. Without a
receipt it keeps everything and hands in again with a new key pair; the Master counts each number once.

## Limits of this demo

- The Master doesn't check who hands in. Signed roles (N12 in the design) are not part of this.
- Anyone with a photo of the setup QR has the card master key.
- A pending token whose card never comes back is not handed in.
