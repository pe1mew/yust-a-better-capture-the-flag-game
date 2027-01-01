# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/). There are no releases yet, so everything is under *Unreleased*, by
date.

## [Unreleased]

### 1 January 2027

- A Huawei that could not receive from hunters could announce itself the next morning, with Quick Share set to hidden. What freed the place isn't
  proven: with another app, switching Quick Share off didn't help on this type of phone. In a new game with two real cards
  a hunter on a Galaxy S9 handed in 2 tokens to it, and it handed them in to the Mac.
  The app now advises to let another phone lead, or to try again later, instead of switching off Quick Share. That new advice was not seen on a phone yet.
- In the next version the Game Master chooses for each team whether it is hunted or hunters, when making a game. The leader agrees or changes it when
  joining, and the Mac shows which teams were changed, and which choices no leader confirmed. After joining, a leader can change it only until the start of the game. The codes have
  version 7 now, so the Mac and all phones need the new version together. Tried with the
  Mac, a Huawei and a Galaxy S23: agreeing, changing it, changing it back before the start, the lock after it, another choice when joining after the
  start, and a team that is left to its leader. "(not confirmed)" on the Mac was not seen with a real phone yet.

- Version 5 of the GUI design, and the GUI app, have the same rule (G81 to G83): the Game Master chooses while making a game, the leader answers
  while joining, and the Teams screen shows what was changed or not confirmed. A leader no longer has to tell the Game Master separately after
  joining, only after a change or if the connection broke.
- In the GUI app every message now goes away by itself, success after 4 seconds and the rest after 10, with a bar that shows the time left. A tap still
  closes it. Only "Hold the same card against the phone again!" stays (G18).
- Most of both was looked at on a Galaxy S23, partly in Dutch with the light theme and partly in English with the dark theme; `FEEDBACK.md` says what
  wasn't.
- In the GUI app, "Hold the same card against the phone again!" no longer comes back after hunting mode once it was tapped away.
  It does come back after **Stop** while handing in, if it wasn't.
- Version 6 of the GUI design, and the GUI app, have short movements (G84 to G90): tokens jump between card and phone or between two phones, and the
  team's colour fills the screen when joining. They also count down to the start (G91 to G94), with a ring for the last 10 seconds. Nothing moves in
  hunting mode, or if the phone is set to remove animations. Seen in recordings of the screen of a
  Galaxy S23, mostly in Dutch; `FEEDBACK.md` says what wasn't.

### 31 December 2026

- The next app shows its team in a coloured band at the top, because one phone can be in two teams. A code or the camera is no
  longer cut off at the bottom. A hunter hears after two attempts that the leader can't read the message, instead of after a minute, and a leader's phone
  says large why hunters can't hand in; the first of those messages was not seen on a phone yet, the second was, on a Huawei, with its first advice. A leader was replaced twice in a game with a Galaxy S9, a Galaxy S23, a Huawei and four real cards.
- The Game Master of the next version on a Mac (`prototype/demo/next/mac_master.py`): it prepares and restores cards, lets leaders join, receives
  tokens over Bluetooth, and shows the result. A game stays when the window closes. The leader's app joins, tells whether the team is hunted, and hands in
  over Bluetooth instead of a USB cable, and receivers can hand in too. Tested on a computer with a pretended connection
  that breaks at many steps, and in a whole game with a Galaxy S9, a Galaxy S23 and four real cards. `phone_game.py` is only for one hunter now.
- A Mac can announce itself and receive as the next protocol asks, tried with a Galaxy S9 (`prototype/demo/next/trial/README.md`).
- Handing in over Bluetooth, from a hunter's Android phone to the leader's: a button for the hunter, and the leader's phone receives by itself.
  Tested on a computer with a pretended connection that breaks at
  every step. A Galaxy S23 handed in four tokens to a Galaxy S9.
- Handing in for the next version, in Android's Java code: hunters and receivers send their tokens, and a leader's phone receives, keeps and
  hands them in. The tests compare it with Python and break the connection off after every part. The saved games have a new format: leave a game of an earlier trial app
  first. After updating, a phone can still leave a game it led, but not lead again as that leader.
- The app is always in portrait and never turns with the phone (rule G80). The GUI app and the iPhone apps already did this; the other Android
  apps do it now too.
- `check_cards.py` checks a pile of cards on the reader, one after another, without writing to them.
- The leader's part of the next version for Android, without Bluetooth: join as leader, show the code for hunters and receivers, add cards and
  load tokens. The tests run its Java code in the same card tests as the Python version. A Galaxy S9 joined, added a real NTAG215 and
  NTAG424, and loaded tokens onto them. A Galaxy S23 scanned the codes from its screen, took the tokens
  as receiver, and captured them as hunter of another team.
- Version 4 of the GUI design: a new leader's code, handing in after the game, closing a team, lost cards, and Android's own screen when
  handing in. The GUI app has it all, still with everything outside it pretended, and was looked at on a Galaxy S9.
- The app is called **nfCTF**, short for NFC-Capture The Flag. The GUI app has that name on the phone.
- The Android trial app can let Android itself look for the leader, as Google asks of apps for children. It works on the Galaxy S9 without
  the location permission.
- `design/` is now a map of where each part of the design is, with the ideas that are still open. The first design round moved to
  `design/archive/`, with two older versions of the game design and the notes of the first conversations.
- The hunter's part of the next version for Android: scan the leader's code, take tokens and keep them. The tests run its Java code in the
  same card tests as the Python version. A Galaxy S9 took tokens from a real NTAG424 and NTAG215.
- Runbooks for Android and iPhone: installing and starting the apps, common problems, and what is still to decide before a store release.
- Taking tokens in the next version, in Python: by hunters, receivers and leaders who hunt, and what a player's phone keeps and hands in.
  Tested on simulated cards.
- `real_card.py` runs the card code of the next version on a real card and restores it. Everything passed on a real NTAG424 and a
  real NTAG215, also while they were pulled away.
- The demo Master restores an NTAG424 completely when onboarding it broke off early. It used to leave the public file changed and forget
  what was on it before.
- Cards of the next version in Python: preparing, restoring, adding to a team, and making and loading tokens. Tested on simulated cards.
- Fixes in the next version after a review: a team no longer shows as handed in while tokens are missing, no team drops out of the result, and
  old messages that are sent again change nothing. A replaced leader can't spoil the new leader's tokens; tokens get version 3 for that.
- Rules of the next version in Python: joining, handing in, counting and replacing a leader, with tests.
- Formats of the next version in Python: join codes, passes, tokens and messages, with tests and worked examples.
- Root documents: README, licences, contributing guidelines, code of conduct and this changelog.
- Two trial apps that try the join code and Bluetooth of the next protocol; both work between a Galaxy S9 and an iPhone XR.
- Draft of the next contract and protocol: up to seven teams, a phone as Game Master and one join code for all hunters.
- iPhone version of the demo app, tested on an iPhone XR. It shows the lost and found link of both kinds of card too.
- Project file and memory for AI coding agents.
- The demo Master runs on a Mac, besides Linux.

### 30 December 2026

- GUI app: hunting mode, copied cards, lost and found, and online help; own animals, icons, app icon and font; a calmer layout; settings on a
  screen of their own.
- The demo app lets go of cards when it closes, so that the phone opens the lost and found page again.

### 29 December 2026

- GUI design, and an app that behaves like it with everything outside pretended.
- NTAG213, 215 and 216 use one layout. Cards can hold a lost and found link.
- A real copy of a tag was refused, and copied tags can be cleared.

### 28 December 2026

- Contract for the token and the card, and the demo brought in line with it.
- NTAG215 tags as a cheaper card with less protection.
- Public card status that any phone can read; refusal messages and waiting times in the Bluetooth protocol.

### 27 December 2026

- NFC card prototype with test results, key replacement and a read-only card inventory.
- End-to-end demo with a Linux Master and an Android app: capture, hand-in over Bluetooth, signed grants, roles and one-time invites.

### October 2026

- Game flow and life-token design.
