# Conversation notes — first design round

Knowledge from the design conversation that was never written into the other documents, captured
at the restart (2026-12-12) so nothing is lost. Corrections made during the conversation are
applied. Claims that were never checked are marked **unverified**.

---

## 1. Security basics: the CIA triad for NFC tokens

### Tag and card families

| Family | Security |
|---|---|
| MIFARE Classic | None in practice: the Crypto-1 cipher is broken, keys are recovered in seconds (nested, darkside, hardnested attacks) |
| MIFARE Ultralight | No crypto |
| MIFARE Ultralight C | 3DES authentication, no strong session encryption |
| MIFARE DESFire EV2/EV3 | AES-128, mutual authentication, secure messaging, per-file keys |
| NTAG213/215/216 (cheap tags) | Factory UID, plain memory. 32-bit password (PWD/PACK) sent in clear: a speed bump. NFC counter without crypto. Can be cloned onto UID-changeable "magic" tags |
| NTAG424 DNA | AES-128. SUN/SDM: on every tap a CMAC over UID + counter, with a key that never leaves the chip |

### What each leg of the triad needs

- **Confidentiality.** NFC's short range is not a protection: eavesdropping works from tens of
  centimetres or more. Encrypt the payload end-to-end (AES-GCM, or a libsodium sealed box); use the
  card's secure channel where it has one; use ECDH key agreement between phones.
- **Integrity.** Authenticated encryption (AES-GCM, ChaCha20-Poly1305) detects tampering. A signature
  (Ed25519, ECDSA) proves the origin. Bind a token to its context (card UID, receiver, purpose) so it
  can't be moved elsewhere.
- **Availability.** Prevent replay with a nonce, counter or timestamp. Make transfers atomic and safe
  to repeat, because a card pulled away mid-write ("tearing") is common. RF jamming can't be
  prevented, so keep a fallback path (QR, manual code). Rate-limit authentication so lockouts can't
  be used for denial of service. Decide what happens after a failed transfer so nobody is locked out
  of a token.

---

## 2. The "ledger" is not a blockchain

- The ledger in `life-token-design.md` Path A is just a **shared record of consumed serials** among
  stations we run and trust ourselves.
- A blockchain solves agreement between parties who **don't** trust each other. We don't have that
  problem, and a blockchain would add latency, need connectivity (a split network stalls or forks),
  drain batteries and add a lot of code.
- Use a **grow-only set** (a CRDT, "G-Set"): each station keeps a set of consumed serials, and two
  stations sync by taking the **union**. That's order-independent, safe to repeat, and works through
  network splits.
- The one case union can't settle: a serial consumed in two places while the stations were
  disconnected. Settle it with a policy rule ("earliest wins", or "capture beats collect" as in
  game1) and keep the window small with a short token TTL.
- Optional: hash-chain each station's event log (each entry includes the hash of the previous one) to
  make tampering by a station operator visible.

---

## 3. Readers and tools

### ACR122U (owned)

- USB reader on the PC/SC standard, with an NXP PN532 chip inside.
- Fine for NTAG21x NDEF and MIFARE Classic/Ultralight.
- **NXP TagXplorer v1.2 does not support it** (observed: "Reader is not supported"). TagXplorer is
  discontinued and works with the ACR1252U. *Correction: I first claimed TagXplorer worked with the
  ACR122U.*
- **Unverified:** whether the ACR122U handles NTAG424 DNA crypto commands well. I claimed a PN532
  frame-size limit makes it awkward; that was never checked. Test with pyscard before deciding.
- GUI tools that use PC/SC (untested with this reader): GoToTags Desktop (Windows), NFC Tools for
  Desktop (wakdev).
- Libraries and command-line tools:
  - libnfc (`nfc-list`, `nfc-poll`, `nfc-mfultralight`, `nfc-mfclassic`)
  - libfreefare (Ultralight, DESFire)
  - mfoc / mfcuk: MIFARE Classic key recovery; only useful to demonstrate why Classic is insecure
  - pyscard (Python, PC/SC): the most reliable route on Windows
  - nfcpy (Python): limited ACR122U support
  - nfc-pcsc (Node), PCSC (NuGet, .NET), ACS's own SDK
- PC/SC commands for NTAG21x (Type 2) tags:
  - get UID: `FF CA 00 00 00`
  - read 4 pages: `FF B0 00 <page> 10`
  - write 1 page: `FF D6 00 <page> 04 <4 bytes>`
- Windows: the PC/SC smart-card service and libnfc (which needs a libusb driver via Zadig) conflict.
  Pick one per machine.

### ACR1252U

- USB PC/SC reader, supported by TagXplorer. Considered for the Master, for card preparation.
- Datasheets and API documentation are in [`documentation/`](../../documentation/).

### RC522 (MFRC522)

- A €1–3 module for a microcontroller (Arduino, ESP32, Raspberry Pi) over SPI, I²C or UART. Not a PC
  reader: you write firmware.
- Supports NTAG21x (Type 2) and MIFARE Classic (Crypto-1 in hardware).
- No built-in ISO 14443-4 (ISO-DEP) handling and a 64-byte FIFO, so not suitable for NTAG424 DNA or
  DESFire.
- Libraries: MFRC522 (miguelbalboa/rfid) and its successor MFRC522v2; on a Raspberry Pi `mfrc522` or
  `pi-rc522`.

### PN532 module

- A €4–6 module (I²C, SPI or UART), the same chip family as the ACR122U. Supports ISO 14443-4, so
  NTAG424 DNA is possible.

### Station idea

- A self-contained, battery-powered station: **ESP32 + RC522** for NTAG21x, or **ESP32 + PN532** for
  NTAG424, with Wi-Fi or LoRa to sync between fixed stations. About €5–8 in parts.

### Comparison

| Reader | Form | Best for | NTAG424 DNA |
|---|---|---|---|
| ACR122U | USB, PC/SC | Desktop prototyping with NTAG21x | Unverified; TagXplorer refuses it |
| ACR1252U | USB, PC/SC | Card preparation at the Master; TagXplorer | Yes |
| RC522 | Microcontroller module | Cheap NTAG21x stations | No |
| PN532 | Microcontroller module | Embedded NTAG424 stations | Yes |

---

## 4. Android phones and NTAG424 DNA

- Android supports NTAG424 DNA through the `IsoDep` class: commands go via `IsoDep.transceive()`.
  That covers AES authentication (`AuthenticateEV2First`), SUN/SDM configuration and authenticated
  reads and writes.
- The transceive limit differs per phone (`IsoDep.getMaxTransceiveLength()`), but NTAG424 uses short
  commands, which every NFC phone handles. *Correction: I first said "about 64 KB on every phone".*
- Two levels of use:
  1. **Read the SUN message:** Android reads it automatically as an NDEF record; the app checks the
     CMAC and that the counter went up. Simple.
  2. **Full authenticated commands** via `IsoDep`, for example to write a "consumed" state.
- Libraries: NXP TapLinx (official Android SDK; free, but needs registration and a license key per
  app); open-source Java/Kotlin NTAG424 libraries on GitHub; sdm-backend (icedevml, Python) as a
  reference for checking SUN messages.
- Apps: NXP TagInfo (identifies the card and shows its configuration), NFC Tools. NXP TagWriter writes
  NDEF; how much NTAG424 configuration it supports is unverified.
- Card emulation on a phone (HCE) can't impersonate a specific genuine card, because that card's key
  never leaves the chip.
- **No phone-to-phone NFC:** Android Beam was deprecated in Android 10 and later removed. Use BLE, QR
  codes or Wi-Fi Direct, or HCE (one phone acts as a card, the other reads it).
- iPhones (iOS 13 and later) can also read NTAG424 and send its commands via Core NFC.
- Preparing cards from a phone is possible but fiddly; preferably use the Master's reader.

---

## 5. Card memory

| Tag | User memory |
|---|---|
| NTAG213 | 144 bytes |
| NTAG215 | 504 bytes |
| NTAG216 | 888 bytes |
| NTAG424 DNA | Three fixed files: 32 bytes (capability container), 256 bytes (NDEF), 128 bytes (proprietary) |

- NTAG424 DNA cards ship with **all-zero keys**; prepare them before use (game1 v3, N10).
- Price indications from the conversation: NTAG215 a few cents; NTAG424 DNA €0.40–0.80.

---

## 6. Protecting QR codes against forging

Discussed after game1 v3. The proposed changes were never applied.

- A QR code is a picture of data and anyone can make one, so you protect the **data**, not the
  picture. Three separate problems:

  | Problem | Protection |
  |---|---|
  | **Forging:** a QR code with made-up content | A digital signature, checked against a key the phone already trusts |
  | **Copying:** photographing a real QR code and scanning it on another phone | Tie each QR code to one phone; short expiry |
  | **Leaking secrets** | Never put secrets in a QR code. Game1 v3's leader QR carries the team's secret signing key: a weakness |

- **Trust anchor:** a signature only helps if the phone knows whose key to trust *before* scanning.
  Two options:
  - **In person, with a check code:** after scanning, both screens show a short code derived from the
    Master's key (6 digits or 3 words), compared out loud. Every later QR in the chain must trace
    back to that key.
  - **A scout-group key built into the app**, with each Master device authorized in advance.
    Strongest, but someone has to manage that key.
- **Two-way QR exchange** (stops copying and removes the secret from the QR):
  1. The new phone creates its own key pair and shows a QR code with its **public** key.
  2. The Master or leader scans it and shows a QR code back: "this public key is the hunted team's
     leader" (or collector, or hunter), signed with their own key.
  3. The new phone scans that.

  A photo of the second QR code is useless on another phone, which lacks the matching secret key.
  Cost: two scans per sign-up, and the device handing out the role needs a camera (a PC Master needs
  a webcam).
- Add a short **expiry** to every QR code, and let the leader's app refuse extra sign-ups (for example
  a second collector).
- Keep QR content to a few hundred bytes so it scans reliably in twilight; phone screens are backlit,
  so scanning works in the dark.
- **Proposed for game1 (not applied):**
  - N12 becomes the two-way exchange, plus the check code and a signed Master QR.
  - §4: each leader signs tokens with their own phone's key. Hunters then need the issuer's public
    key, either on the card next to the token (about 190 bytes, fits the 256-byte file), or not at
    all at capture time (the card check proves the card is genuine) with the Master checking
    signatures at the end.

---

## 7. How the game concept evolved

1. **Generic question:** transfer a token over NFC from a sender to a receiver while covering the CIA
   triad (§1).
2. **Scout game:** played in a forest at twilight; players have smartphones; cheap AliExpress tags.
   Copying is made useless with single-use signed tokens (`scratchBook_NFC.md`).
3. **Decoy problem:** scouts could flood hunters with copies while the genuine tokens get through
   (`scratchBook_NFC.md`, levers 1–3).
4. **Flag game:** scouts bring lives to flags; a flag takes the colour of the team that brought the
   most lives; the team that held a flag longest wins it; hunters take lives
   (`life-token-design.md` §1).
5. **A life is a token on a reusable tag,** reloaded at base after delivery or capture
   (`life-token-design.md` §1).
6. **Two paths:** with communication (shared ledger) and without (NTAG424 DNA)
   (`life-token-design.md` §4).
7. **Game 1:** Master, two teams, role set by the first device enrolled, issuer/carrier/collector and
   hunters, QR sign-up, BLE hand-in, NTAG424 cards (`game1-v1.md` → `game1-v3.md`).
8. **Restart** on 2026-12-12 with a clean sheet; everything above kept in this archive.
