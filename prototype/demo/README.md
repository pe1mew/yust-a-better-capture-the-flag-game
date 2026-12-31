# End-to-end demo

The Linux Master creates the keys, onboards cards (NTAG424 DNA, or NTAG213, 215 and 216) and loads a signed
token. An Android app takes the token off the card, verifies it, and hands it in to the Master over Bluetooth. No
network is needed. [PROTOCOL.md](PROTOCOL.md) describes the formats, for building an app on another platform, and
[CONTRACT.md](CONTRACT.md) the rules for tokens and cards.

This tests the technique; it doesn't decide the design. See the [prototype README](../README.md) for
the earlier card tests.

## Results

Run on 27 December 2026 with an ACR1252U, one NTAG424 DNA card and a Samsung Galaxy S23 (Android 17):

- Onboarding, loading tokens and restoring to factory settings work on a real card.
- The phone captured and verified tokens without using a network. From detecting the card to finishing
  took about 0.2 s (two captures: 0.25 s and 0.19 s, read from the phone's log).
- An emptied card was refused on the next tap.
- The phone handed in two tokens from two cards over Bluetooth. The Master counted both and the phone
  got its receipt, about 3.5 s after pressing the button.
- With signed grants added, the phone joined as a hunter over Bluetooth and handed in four tokens in two
  goes. The Master checked the grant and counted them as captured.
- The public card status works on a real card (28 December 2026): readable without a login in about 8 ms, and
  writing without the key is refused. The phone set it to "empty" after taking the token, and restoring the
  card brought back the original access settings.

- With the token file key, which a phone gets when it joins, two real cards were onboarded and the phone took and
  handed in a token as a collector. The Master counted it as delivered.

- A Master with other keys tried to receive a hand-in. It could not read it and told the phone so, the phone kept
  waiting and announced itself again, and the right Master received the token afterwards.

- NTAG424 cards and NTAG215 tags work side by side in one game: the phone took tokens from one card and two tags and
  handed them in together, twice.

- **A real copy was refused** (29 December 2026): everything the game uses was copied from one NTAG215 to another, with a
  genuine token on it. The phone saw that the token was made for another card.

Points for the design:

- **Tell the player why something is refused.** Without a refusal message the phone could only wait and then say
  that nobody answered. A refusal that can't be encrypted is only shown, because anyone nearby could send one.
- **Lock the public area of a card.** On a new card anyone can write there: one of ours still held an erased
  text message from another app. Onboarding now lets only game apps write, but doesn't clear old contents. A
  complete message there could make phones without the app open something when they touch a card.
- **Don't make the token itself public.** Whoever can read it can copy it, and a copy counts when a hunter hands
  it in. The public status therefore only holds the team and whether there is a token.
- **Signed grants (N12) work without scanning a QR back.** The sign-up QR holds a one-time invite, and the
  phone sends its public key over Bluetooth. A photographed QR is refused once it has been used, and a
  copied grant is useless without the phone's own key. Here the Master issues the grants; a team leader's
  phone could do the same with the team key.
- **NFC can be off right after scanning a QR.** The phone blocked NFC briefly when the camera closed and
  ignored the app's request without an error, so Android's own tag screen took the first taps. The app
  now asks again after a second and catches taps that would go to Android. Players who scan a sign-up
  QR and tap a card straight after would run into the same thing.
- **Tell the player when the card is done.** Android beeps when it notices a card, before anything is read.
  In one series, 5 of 6 taps lost contact partway. The app now switches that beep off, and vibrates when
  it has finished with the card.
- **A held card can count as several taps.** A phone lost a tag that was held against it about once a second and found it
  again within half a second. After "Check a card" the app then took the token. It now ignores a card it is done with
  until that has been away for 1.5 s.
- **All five card keys need replacing** (see Keys below), not only the main key and the write key.
- **Key versions can be read without a login**, so an app can see whether a card is prepared without
  risking a failed login.
- **P-256 instead of Ed25519** for signatures: every Android version supports it, at the same size.

Restoring cards works on real hardware too: two NTAG424 cards and two NTAG215 tags were checked afterwards.

Only tested in simulation: forged tokens, a card with a flag's receipt, the other reasons for a refusal, and walking away
during a hand-in.

Most results with NTAG215 tags above are from the first layout. Since then the token has moved to pages that an NTAG213 has too. With
that layout, one real NTAG215 went through everything: onboarded, loaded, taken by the phone, handed in, and restored to exactly what
it was. The NTAG213 and 216 are tested in simulation only.

The lost and found link works on real cards: with the app closed, the Android phone opened the page from an NTAG215 and from an NTAG424
DNA, both onboarded. An iPhone XR shows the link from both kinds of card too.

A finding for every Android app that reads cards: after the demo app had been open, the phone beeped at a card but no longer opened the
page. While it is open, the app asks Android to send all cards to it (`enableForegroundDispatch`). When it closes, Android can refuse to
end that ("Caller not in foreground"), and then all cards keep going to the closed app. So the app now also cancels the `PendingIntent`
that it gave to Android. Tested on the phone: the page opens after leaving the app with the home button and by swiping it away, and with
the app open the card goes to the app.

**The Master on a Mac** works with real hardware too (31 December 2026): macOS 27, an ACR1252U, an NTAG424 DNA, an NTAG21x tag and a Samsung Galaxy S9
(Android 10). The phone joined as a hunter, took a token from each card and handed them in, in two goes. Each Bluetooth connection took about 0.8 s.
For the second token, two taps lost contact before the third succeeded, and it was counted once.

**The iPhone app** (`ios/`) does the same as the Android app. Its card, message and storage code passes the same tests on simulated cards
and connections as the Android code. It works on real hardware too (31 December 2026): an iPhone XR with iOS 18.7 and the Master on a Mac.
The phone checked a card, joined as a hunter with the QR, took a token from an NTAG424 DNA and one from an NTAG21x tag, one of them after
the card was pulled away on purpose, and handed in both at once. Each was counted once. Joining as a collector was not tried on it, nor a
Linux Master.

Not tested at all: NTAG213 and 216, other shapes than cards, phones other than the Galaxy S23, the Galaxy S9 and the iPhone XR, a copy on a tag with a changeable UID, the longest waiting times, a large hand-in, and two
phones handing in at once.

## Demo steps

1. Start the Master with the reader connected: `python3 prototype/demo/master_app.py`, or on a Mac
   `python3 prototype/demo/mac_app.py`
2. **Create keys** (once). Click **Add a hunter's phone** or **Add a collector's phone** and scan the QR with the
   app. With Bluetooth on at both sides the phone joins by itself, and the QR closes. Each QR is for one phone.
   Optional: enter a web address under **Lost and found** and click **Save link**. It is written on every card that is onboarded, and any
   phone shows it, without the app. Onboard a card again to change its link.
3. Put a card on the reader: **Onboard card**, then **Load token**.
4. Hold the card against the phone. The app checks the card and the token, takes the token and
   empties the card.
5. Tap the card again: the app says it is empty. Load a new token to repeat.
6. Tap **Hand in tokens** in the app and click **Receive tokens** in the Master. The Master checks the phone's
   grant and the tokens, and the app removes them when it has the receipt. Tokens from a hunter count as
   captured, those from a collector as delivered.
7. **Check a card** in the app shows the team and whether there is a token, without taking it. It works on any
   phone with the app, also before joining.
8. **Restore card to factory** when you are done with a card. It can be onboarded again later.

If the connection breaks, repeat the same step with the same card. Both sides continue where they
stopped, and a token is never issued or counted twice.

## Keys

| Key | Where | Used for |
|---|---|---|
| Card master key | Master only | Deriving the keys of every card from its UID |
| Token file key | Master, and the app after joining | Deriving key 3 of a card, for the token file only |
| Card keys | On each card | Access to the card |
| Team signing key (P-256) | Master only | Signing tokens |
| Team public key | Setup QR | Verifying tokens in the app |
| Hunters' team key (P-256) | Master only | Signing the grants of hunters |
| Master key pair (P-256) | Private: Master. Public: setup QR | Encrypting messages and answers |
| Phone key (P-256) | Phone only, in Android's key storage | Proving that a grant belongs to this phone |

- The Master's secrets are in `prototype/keys/demo-master.json`, which git ignores. **Back it up while
  cards are onboarded:** without it they can't be changed or restored to factory settings.
- The setup QR holds no card key. A phone gets the token file key when it joins, so a photo of a used QR is
  worthless. That key only opens the token file: the card itself refuses to let a phone change keys or settings.
- Onboarding replaces all five card keys. Key 2 can also read the token file, so replacing only
  keys 0 and 3 would leave tokens readable with the factory key.

## Setup

Linux Master: `sudo apt install python3-segno` on top of the packages in the prototype README.

Mac Master: needs Python 3.11 or newer with Tk (the one that comes with macOS is too old), Apple's command line tools
(`xcode-select --install`), and two packages: `python3 -m pip install pyscard cryptography`. The reader needs no driver.

- `mac_app.py` is the window and `mac_ble.py` the Bluetooth link. The rest is shared with Linux.
- At the first use, `mac/Helper.swift` is built into a small app, **CTF demo Bluetooth**, that does Bluetooth and draws the QR
  code. macOS then asks whether it may use Bluetooth: choose Allow. It asks again after a change to that file.
- The keys of a Mac and a Linux Master are separate. A card can only be changed or restored by the Master that onboarded it, or with a
  copy of its key file.

Android app: needs a JDK (17 or newer) and the Android SDK (platform 36). In `prototype/demo/android`,
with `JAVA_HOME` and `ANDROID_HOME` set and the phone connected with USB debugging on:

```bash
./gradlew installDebug
```

iPhone app: needs a Mac with Xcode 16 or newer, an iPhone with NFC and iOS 16 or newer, and a **paid** Apple developer account: Apple
doesn't allow NFC with a free one. Put your team in `ios/Local.xcconfig`, which git ignores: `DEVELOPMENT_TEAM = ABCDE12345`. Then open
`ios/CTFDemo.xcodeproj` in Xcode, choose the iPhone and press Run. The first time, Xcode registers the app with NFC in your account.

What is different on an iPhone:

- An app can't wait for a card by itself. The player presses **Take a token** (before joining: **Scan a card**) or **Check a card**, and
  iOS shows its own panel. One press reads one card, so a card that is held still is not read twice.
- After a tap that failed, the panel stays open for the same card, for at most 60 seconds.
- iOS doesn't report MIFARE Classic cards at all, so the app can't say that it is a wrong card.
- The phone's key is in the Secure Enclave, the iPhone's own key storage.

## Tests

`tests/test_demo.py [path to a JDK] [cards | bluetooth]` runs without a reader, card or phone. It lets the Master's code and
the app's card code work on the same simulated card, cuts the connection before and after every
command, and tries changed, copied and repeated tokens. It does the same for the hand-in, and checks both
sides against the worked examples in `tests/examples.json`. After a change to the formats, make new examples with
`tests/make_examples.py`.

`tests/test_demo.py swift [cards | bluetooth]` does the same with the code of the iPhone app, on a Mac with Xcode.

`tests/test_mac.py <path to a JDK>` does the same for the Mac's window and Bluetooth link: joining and handing in with the app's own
code, also after a broken connection. The Bluetooth itself is pretended there.
