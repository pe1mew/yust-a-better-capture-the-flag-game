# NFC card prototype

Proof of concept for the Game 1 token on real hardware: an ACS ACR1252U reader and two NTAG424 DNA
cards, tested on Linux on 27 December 2026.

The tests are based on the design notes as they were on that date ([`design/archive/game1-v3.md`](../design/archive/game1-v3.md)). The
[design points](#design-points) below are input for the design, not decisions.

The [end-to-end demo](demo/README.md) builds on these tests: a Linux Master with a window and an Android
app that takes tokens off cards and hands them in over Bluetooth.

## Results

| Test | Script | Result |
|---|---|---|
| Identify reader and card | `01_inspect.py` | Passed: both recognised; the card reports itself as an NTAG424 DNA |
| Log in with the factory key | `02_authenticate.py` | Passed: the card accepts the all-zero key |
| Write, verify and empty a signed token | `03_token_roundtrip.py` | Passed |
| Copy a token to a second card | `04_copy_test.py` | Passed: the copy is rejected |
| Pull the card away during a write | `05_pull_away.py` | No damaged contents in 20 pulls |
| NTAG215 | `07_ntag215.py` | Usable, with lower security; see [below](#ntag215) |
| Replace and restore the factory keys | `06_replace_keys.py` | Passed for key 3 (token file) and key 0 (main key), on card 1 |

### Cards

Ten NTAG424 DNA cards were checked: all have a valid NXP originality signature. Six MIFARE Classic 1K
cards are not suitable: their security is broken and iPhones can't read them. They are useful as wrong cards in
tests. Six NTAG215 tags can be used too.

### Token size and speed

- The test token is 89 bytes: 25 bytes of fields (including 8 for a GPS position) and a 64-byte
  Ed25519 signature. With a length byte it uses 90 of the 128 bytes in file 3.
- Issue (log in, read, write): 75 ms. Capture (log in, read, verify, empty, confirm empty): 96 ms.
- These are single measurements with the card lying still, without the time to detect the card.
  For a phone, see the [demo](demo/README.md).

### Copy test

Card 2 held exactly the same bytes as card 1. The signature was valid, but the token was rejected
because the card UID inside it didn't match. The original on card 1 was still accepted.

This covers copying to a normal card. It does not cover a device that imitates another card's UID.

### Pull-away test

The script wrote and emptied a token continuously while the card was pulled away by hand.

| Interrupted while | Write didn't happen | Write happened, reader wasn't told | Damaged |
|---|---|---|---|
| Writing a token | 8 | 3 | 0 |
| Emptying the card | 6 | 3 | 0 |
| **Total** | **14** | **6** | **0** |

With 0 out of 20, damage in up to roughly 1 in 7 interruptions can't be ruled out (95% confidence).

### Key replacement

Each key was replaced by a card-specific key (derived from a random test master key and the card UID),
tested, and put back. While a key was replaced, the new key worked and the factory key was refused.
With key 3 replaced, reading and writing the token file without a login was refused too.

Beforehand, the script ran on a simulated card with the connection cut before and after every command:
all 200 runs could be recovered. The real card was not pulled away during a key change.

### NTAG215

> The demo now supports the NTAG213, 215 and 216 with one layout, on pages 15 to 39. The results below are from before that, on
> pages 64 to 87. The rules are the same; see section 7 of the [contract](demo/CONTRACT.md).

A cheaper card that Android and iPhone can both read. Tested on 28 December 2026 with one tag on the ACR1252U,
and after that with two tags in the [demo](demo/README.md) on an Android phone. **The tag is a copy:** it says it is an NTAG215, but NXP's signature is not valid. The other five
tags bought with it were identified, but their signatures were not checked.

| Step | NTAG215 | NTAG424 DNA |
|---|---|---|
| Write a token | 170 ms | 34 ms |
| Read and verify | 28 ms | about 40 ms, with login |
| Empty | 8 ms | 33 ms |

The token (89 bytes, unchanged) is in pages 65 to 87. Page 64, the **marker**, holds the length, and in this test also a
format and the team. The demo keeps the team on a page that never changes, see section 7 of the
[contract](demo/CONTRACT.md). The marker is written last when loading, and is the only page that changes when emptying.

| Pulled away while | Old value | New value | All zeros | Something else |
|---|---|---|---|---|
| Loading a token (20 pulls) | – | – | – | Never: the tag always counted as empty |
| Switching the marker to empty (9 pulls) | 4 | 2 | 3 | 0 |
| Switching the marker to token (11 pulls) | 6 | 2 | 3 | 0 |

The tag erases a page before it writes it, so a broken write can leave zeros. Every value stayed the same when read 20
times. With 0 out of 20, other outcomes in up to roughly 1 in 7 interruptions can't be ruled out.

Rules that follow from this:

1. **Only the length decides.** Length 0 means no token, whatever the rest says. The team may be erased as well; the
   next game app fills it in.
2. **Never rewrite the marker of a tag that carries a token**, for example to update its status. If that breaks off,
   the token is gone.
3. **An unknown length** means: tap again. Loading and taking follow the same order as on the NTAG424: save first,
   change the card, read back.

What is given up compared to the NTAG424:

- Anyone with an NFC app can read, erase or copy a token, unless a password is set. A password is sent in the clear, so
  it only helps a little. Not tested.
- A token still can't be forged or counted twice: that depends on the signature and the Master, not on the card.
- A read token is enough to claim a capture with a modified app. So don't mix both kinds of card in one game.

## Design points

1. **An error doesn't mean the write failed.** In 6 of 20 pulls the write had succeeded although the
   reader reported an error. For a hunter that means the token is gone from the card while the phone
   reports a failed capture. This affects N8.
   - Store the token on the phone as *pending* before emptying the card.
   - After an error, tap again: if the card is empty, the capture succeeded; if the token is still
     there, empty it again.
   - If the carrier has gone, hand the token in as *unconfirmed*. Suggested rule: the Master counts it
     as captured only if it wasn't delivered. That is an exception to "capture beats collect" (N2).
2. **The issuer has the same problem.** After an error it should retry with the same token, not create
   a new one.
3. **Clear file 3 when preparing cards (N10).** Both cards came with `00 7E` followed by zeros, so
   "all zeros" doesn't recognise a new card as empty.
4. **Unprepared cards are open to anyone.** Both cards accepted the public factory key for writing
   (key 3), and card 1 also for the main key (key 0). Card-specific keys (N10) are needed before the
   login proves anything about the card. Replace both: key 0 controls who may access the token file.
5. **Handle dropouts as normal.** Losing the card for a moment is common. On a PC, close the old
   connection before opening a new one: closing it late resets the card.
6. **Preparing cards (N10) works with the ACR1252U.**
   - Replace key 3 first and key 0 last, so the known main key still gives access if something goes
     wrong halfway. The card checks a checksum on every new key except key 0.
   - Give replaced keys their own version number, so the app can see whether a card is prepared. Don't
     assume factory keys have version 0: card 1 reports version 1 for all five.
   - Keep a backup of the card master key. Without it, prepared cards can't be changed or prepared again.

## Not tested

- Pulling the card away during a key change.
- Phones other than the three used in the demo.
- The password of NTAG215 tags, and tags of other makes.
- Grants issued by a team leader's phone; in the demo the Master issues them.

## Running the tests

Install the reader software, then plug the reader in (or replug it if it was already connected, so
that the service gets access to it):

```bash
sudo apt install pcscd libccid pcsc-tools python3-pyscard python3-cryptography
```

Run a script with one card on the reader, for example:

```bash
python3 prototype/01_inspect.py
```

- `01` and `02` don't change the card's contents. `03`, `04` and `05` **overwrite file 3** and leave it
  empty. None of these change keys or access settings.
- `06_replace_keys.py` **replaces a key** and puts the factory key back: `check` (read-only), `run 3`,
  `run 0`, and `restore` after an interruption. It saves the new keys in `keys/`, which git ignores.
  Losing that file while a key is replaced can lock the card for good.
- `04_copy_test.py` runs in three stages: `issue` with card 1, `copy` with card 2, `finish` with card 1.
- `05_pull_away.py` tells you when to pull the card and when to put it back.
- `03`, `04` and `05` save non-empty file contents or a backup to `backups/`, which git ignores because
  the file names contain card UIDs.
- `reader_sound.py off` switches off the reader's beeps. The driver blocks this by default: set
  `ifdDriverOptions` to `0x0001` in `/etc/libccid_Info.plist` and restart `pcscd` first. The reader
  remembers the setting, so the driver option can be set back to `0x0000` afterwards.
- `07_ntag215.py` works only on one tag, by its label in the inventory: `check` (read-only), `roundtrip`, `pull` and `flip`, for
  example `07_ntag215.py flip 20 E3`. For an NTAG213, 215 or 216. It only writes pages 16 to 39, and puts back what was there.
- `card_inventory.py A1 A2 ...` lists labelled cards without changing them, and checks NXP's originality
  signature on NTAG424 DNA cards. The list goes in `inventory/`, which git ignores.
- `ntag424.py` holds the shared card code: login and encrypted read and write.
