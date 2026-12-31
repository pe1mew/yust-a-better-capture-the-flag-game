# Token and card contract

What every part of the game (Master, phone apps, flags) may expect from a token and a card, and what it
must do in return. [PROTOCOL.md](PROTOCOL.md) describes *how*: login, encryption, QR and Bluetooth.

**Status:** draft, 28 December 2026. Items marked **[not built]** are agreed, but the demo doesn't do them
yet. All numbers are big-endian. `||` joins bytes.

## 1. Token

Version 2, 89 bytes.

| Bytes | Field | Meaning |
|---|---|---|
| 0 | Version | 2 |
| 1 | Team | 1 = team A, 2 = team B, and so on. Never 0 |
| 2–5 | Number | Counts up from 1 |
| 6–9 | Time of issue | Unix seconds, clock of the issuer |
| 10–16 | Card UID | The card this token was made for |
| 17–24 | Position | Reserved. Latitude and longitude, 4 bytes each; both 0 = not used |
| 25–88 | Signature | ECDSA P-256 with SHA-256 over bytes 0–24, by the team key; *r* \|\| *s* |

### Guarantees

- **T1** Team and number together identify a token. A number is never issued twice, also not after an error.
- **T2** A token never changes after it is signed.
- **T3** A token is valid only on the card whose UID it contains.
- **T4** Only the holder of the team's private key can make one. Anyone with the public key can check it.
- **T5** The Master counts each token at most once. Capture beats collect.

### Obligations

- **T6** The issuer stores a new number before it writes the token to a card. After an error it retries the
  same token on the same card. An issuer restored from an old backup must not issue: it would reuse numbers.
- **T7** Whoever takes a token first checks the version, team, signature and card UID.
- **T8** Whoever takes a token keeps all 89 bytes until the Master, or the collector it was handed to, has
  confirmed receipt.
- **T9** A token is never shown or stored where people without a card key can read it. A copy can be handed in.
- **T10** The issuer writes 0 in the position. Others ignore it. A distance rule needs a new decision, because
  a position tells whoever captures the token where the issuer stands.

## 2. Card

NTAG424 DNA, application `D2760000850101`. For the cheaper NTAG213, 215 and 216, see section 7.

| Part | Contents | Read | Write |
|---|---|---|---|
| Key versions | `42` (hex) for all five keys = game card | Everyone | Master |
| File 2, bytes 253–255 | Public status | Everyone | Key 3 |
| File 2, bytes 0–252 | A message for whoever finds the card (section 9), or not used | Everyone | Key 3 |
| File 3 (128 bytes) | Token file | Keys 2 and 3 | Key 3 |

Access settings of a game card: file 2 `03 30 E3`, file 3 `03 30 23`. Only key 0 can change them.

### Token file

Byte 0 is the length of what follows; the rest is filled with zeros.

| Length | Meaning |
|---|---|
| 0 | Empty, whatever follows (new cards hold `00 7E`) |
| 89 | A token |
| 90 | A flag's receipt. The card carries no token |
| Other | Unknown: refuse the card and leave it as it is |

### Public status

| Byte | Field | Values |
|---|---|---|
| 253 | Format | 1 |
| 254 | Team | 0 = not set, 1 = team A, 2 = team B, and so on |
| 255 | Status | 0 = not set, 1 = empty, 2 = carries a token |

Show any other value as unknown. A card with a flag's receipt has status 1.

### Guarantees

- **C1** A card carries at most one token.
- **C2** The token file decides. The public status is information: it isn't signed and may be out of date.
- **C3** Without a card key, nobody can read the token file or change anything on the card.
- **C4** After a lost connection, tapping the same card again leads to a correct result. No token is lost or
  counted twice.
- **C5** The Master can restore any card it onboarded to factory contents, keys and settings, as long as it has
  its key file.

### Obligations

- **C6** Load a token only onto a card without one.
- **C7** Taking a token, in this order: save it as pending, empty the token file, read it back, store it as
  collected, set the public status to empty.
- **C8** Loading a token, in this order: save it as pending, write it, read it back, set the public status to
  "carries a token", remove the pending entry.
- **C9** A failed update of the public status is not an error. The next game app that reads the card corrects it.
- **C10** Read key versions before logging in, and don't repeat a refused login: the card counts failures.
- **C11** The Master replaces key 0 last when onboarding, and restores it first.
- **C12** One tap, one action. After a finished tap, an app ignores the same card until it has been away for 1.5
  seconds: a phone can lose a card that is held still and find it again. After a failed tap, or when the player asks to
  check a card, it answers at once.

## 3. Keys

| Key | Held by | Allows |
|---|---|---|
| Card master key | Master only | Everything on every card |
| Token file key | Master, and every phone and flag that joined. Never in a QR | Reading and writing the token file and public status |
| Team private key | Issuer of that team | Making tokens and grants |
| Team public key | Everyone who joined | Checking tokens |

Card keys, for a card with a 7-byte UID:

- Token file key = AES-CMAC(card master key, `"ctfdemo-token-file"`)
- Key 3 = AES-CMAC(token file key, `01` || UID || `03`)
- Keys 0, 1, 2 and 4 = AES-CMAC(card master key, `01` || UID || key number)

So the card itself keeps phones from onboarding, restoring or changing settings. Cards onboarded before
28 December 2026 used the card master key for key 3 too: the Master can restore them, but not load them.

## 4. Who may do what

| Role | Prepare, restore | Load | Take tokens of | Read public status |
|---|:-:|:-:|---|:-:|
| Game Master | yes | | | yes |
| Issuer | | yes | | yes |
| Collector | | | Own team | yes |
| Hunter | | | Other team | yes |
| Flag **[not built]** | | | Every team, and leaves a receipt | yes |
| Anyone with the app | | | | yes |

In the demo the Master is also the issuer. Every role that can take tokens can technically also write the token
file, because the card has one key for both. It can't make a valid token (T4), but it could destroy one.

## 5. Flag receipt

The Master and the app already handle a card with a receipt (R2 and R3). Flags that write one are **[not built]**, and
neither is checking the signature. The layout, 90 bytes, is a proposal until then:

| Bytes | Field |
|---|---|
| 0 | `52` (hex) |
| 1 | Receipt version: 1 |
| 2–9 | Flag ID: first 8 bytes of SHA-256 of the flag's public key |
| 10 | Team of the token |
| 11–14 | Number of the token |
| 15–18 | Time of delivery, Unix seconds |
| 19–25 | Card UID |
| 26–89 | Signature by the flag's key over `"ctfdemo-receipt-1"` \|\| bytes 0–25; *r* \|\| *s* |

- **R1** A receipt tells the issuer that a token was delivered. It is worth no points: the token that the flag
  hands in is what counts.
- **R2** The issuer reads the receipt before it loads a new token over it.
- **R3** Apps that don't issue tokens treat a card with a receipt as empty, and leave the receipt on it.

## 6. Changes

- Every format has its own version number. An app refuses a token, setup QR or grant of a version it doesn't
  know, and shows an unknown public status as unknown.
- A change to any table here means a new version, an update of PROTOCOL.md, and new worked examples in
  [`tests/examples.json`](tests/examples.json).
- An app conforms when it reproduces the worked examples and keeps T1–T10, C1–C12 and, for the NTAG21x, F1–F5, also when
  the connection is cut at any command.

## 7. NTAG213, 215 and 216

Cheaper cards, with less protection. They are allowed like the NTAG424 DNA, and all kinds can be used in the same game: the
token is the same, and every token is as safe as the card it is on.

The three differ only in size, so the game uses pages that all of them have. They come as cards, wristbands, key fobs, stickers
and coins; the shape makes no difference to the game, but a small antenna is harder to read, so try each shape before a game.

| Pages | Contents |
|---|---|
| 4–14 | A message for whoever finds the card (section 9), or `03 00 FE 00` (hex) on page 4: no message. An old text could run through the pages of the game, so one of the two is always written |
| 15 | `43 46 02` (hex) and the team: this is a game card. Never changes during a game |
| 16 | The **marker**: length byte, then three zeros |
| 17–39 | The token (89 bytes) or receipt (90), then zeros |
| Others | Not used by the game, and never written: some of them can lock the tag for good |

Byte 2 of page 3 gives the size, and with that the pages for the checks in F4:

| | Byte 2 of page 3 | Locks | Settings |
|---|---|---|---|
| NTAG213 | `12` | 40 | 41 |
| NTAG215 | `3E` | 130 | 131 |
| NTAG216 | `6D` | 226 | 227 |

The length byte means the same as in the token file of section 2. An app doesn't know the first layout, `43 46 01` on page 63.

### What holds, and what doesn't

- T1–T10 hold, except T9: anyone with an NFC app can read the token on this card.
- C1, C2, C4, C6 and C12 hold.
- C7 and C8 hold, but without the public status: the length is the public status too. So C9 isn't needed.
- C10 and C11 are about keys, which this card doesn't have.
- **C3 doesn't hold.** Anyone can read, copy, change or erase what is on it. A forged, changed or copied token is
  still refused, but one that was only *read* can be claimed as captured with a modified app.
- C5: the Master puts back what was on pages 4 to 39.
  A game tag that it doesn't know, such as a copy, it can only clear.

### Obligations

- **F1** Only the length decides. A tag erases a page before it writes it, so a write that breaks off can leave zeros.
  Those count as empty.
- **F2** When loading, write 0 to the marker, then the token, and the marker last. Read each back.
- **F3** When taking, write only the marker. Never write the marker of a tag with a token for any other reason: if that
  breaks off, the token is gone.
- **F4** Write only pages 4 to 39. When onboarding, refuse a tag with locks (page 2, bytes 2 and 3, and the first three
  bytes of the page with locks) or a password (byte 3 of the page with settings is not `FF`).
- **F5** Tell the user what kind of card it is when it can't be used, and which kinds can.

A worked example is in `tests/examples.json`, under `ntag21x`. It has pages 15 to 39.

## 8. Another kind of card

A card can be added next to these two if it meets all of these:

- **K1** Android and iPhone can both read and write it.
- **K2** It has a fixed UID of 7 bytes, because a token is made for one UID (T3).
- **K3** It has room for at least 100 bytes that the game may change: a token or receipt with its length, and the team.
- **K4** Emptying it takes a single write, and if that breaks off, the card holds the old token, or counts as empty. Test
  this with real pulls, aimed at that one write.
- **K5** An app can tell what kind of card it is without a command that breaks the connection.
- **K6** The Master can put back what was on it, and nothing in the game can lock it for good.

It then gets its own section here, like section 7, with its layout and the guarantees that don't hold, and a worked
example. The token stays the same. An app that doesn't know the new kind refuses it.

## 9. Lost and found

A card can carry a message for whoever finds it. Any phone shows it when the card is held against it, without the app. It is optional,
and the same on all cards of a game or a group.

### What it holds

One link, as a standard NFC message (NDEF, one URI record). It is one of:

| | Example | Needs internet | |
|---|---|---|---|
| A web page | `https://example.org/ctf` | Yes, on the finder's phone | The page can say whose card it is and be changed later |
| A telephone number | `tel:+31000000000` | No | Fixed on the card until it is prepared again |

**Chosen: a web page**, so that what it says can change without touching the cards. It is tested first. A telephone number stays possible,
for a group that wants it to work without internet **[not built]**.

A link and not plain text, because an iPhone shows only links when the app isn't used. After the first part (`https://`, `https://www.`
or `tel:`) there is room for **36 characters**, on every kind of card.

The web page serves two kinds of people, because it can't tell who holds the card:

1. **Whoever finds a card**, at the top: that it belongs to a scouting game, and where it can be handed in.
2. **Players**: a link to the online help for the game.

The page is the same for everyone, so it says nothing about a game that is being played: no place, time or teams. The app keeps its own
help, because that works without internet.

### Where it is

| Card | Place | Contents |
|---|---|---|
| NTAG213, 215, 216 | Pages 4 to 14 (44 bytes) | `03`, length of the message, message, `FE`, then zeros |
| NTAG424 DNA | File 2, from byte 0 | Length of the message (2 bytes), message, then zeros up to byte 44. The rest is left as it is |

The message: `D1 01`, length of what follows the `55`, `55`, a byte for the first part (`04` = `https://`, `02` = `https://www.`, `05` =
`tel:`), and the rest as text. For `https://example.org/ctf`:

```
D1 01 10 55 04 65 78 61 6D 70 6C 65 2E 6F 72 67 2F 63 74 66
```

Without a message, an NTAG21x has `03 00 FE 00` on page 4, and an NTAG424 has `00 00` at the start of file 2.

### Obligations

- **L1** The Game Master writes it when preparing a card, and can change it by preparing the card again; a token on the card stays. Nobody
  else writes it. The length is written last, so a card that is pulled away has no link rather than half a link.
- **L2** It contains nothing about the game: no team, token or position. It is not signed, and the app ignores it.
- **L3** It contains no personal data of players. A telephone number is one that the group is willing to make public, not that of a child:
  everyone who holds a card can read it.
- **L4** The Master refuses a text that is too long, instead of cutting it off.
- **L5** Restoring a card puts back what was there before, as in C5.
- **L6** On an NTAG424 the message is protected against changes, like the rest of file 2. On an NTAG21x anyone can change it, also into a
  link to something else. The page that a link leads to should therefore not ask for anything.

The worked example is in `tests/examples.json`, under `lost_and_found`.

A phone **with** the app, but with another app open, may show the page too when a card touches it. That is accepted: players keep the app
open during a game.

### To test before it is final

- That the app still reads game cards as fast as before.

Already tested, on onboarded cards: Android shows the link from an NTAG215 and an NTAG424 DNA, and an iPhone XR from an NTAG21x tag and an
NTAG424 DNA (31 December 2026).
