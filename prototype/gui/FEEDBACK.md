# Feedback on the behavioural app

Points that came up while trying the app. New ones are added here first, and then go into [GUI-DESIGN.md](GUI-DESIGN.md) and the app
in one go.

## Worked in, in version 3 of the design

Hunting mode (G55 to G59), copied cards (G60 and G61), and lost and found (G62 and G63). Decided on 30 December 2026.

## Worked in, in version 4 of the design, and in the app

From the decisions in the [next contract](../demo/next/CONTRACT.md), on 31 December 2026. They are in the Android app since the same
day, and the project owner has not judged them yet.

- A place to scan a new leader's code, and what the app says then (G70 to G73). What to do after **Replace leader** (G47).
- Keeping the tokens after a game, and handing in again (G74). The hunter's app of the next version now keeps only the tokens; it must
  also keep the pass and the leader's key, but not the key of the cards.
- How far the phones of a team are, closing a team (G75), and a team of an unknown kind, also in the result.
- **Tell the Game Master** whether the team is hunted or hunters.
- A card that was used for something else (G76), and lost cards (G77).
- Android's own screen when joining as a leader or handing in (G78 and G79). In the app that window is pretended too.
- A leader of hunters receives by itself, without a button (D8).
- The message about a code that is too old also names a wrong clock.
- The app never turns with the phone: always portrait (G80). Asked for by the project owner; the GUI app already did this.

## Worked in, in version 5 of the design, and in the app

- **1 January 2027, from the project owner:** the Game Master sets each team to hunted or hunters in a new game. The leader can change it, and the
  Game Master sees that (G81 to G83, and D4 in the [next contract](../demo/next/CONTRACT.md)). Not judged in the app yet.

- **1 January 2027, from the project owner:** a message that pops up had to be tapped away. Now it is tapped away or disappears after a time, and an
  indicator in the style of the app shows how much time is left (G18).

- **1 January 2027, from the project owner:** after hunting mode, "Hold the same card against the phone again!" came back every time, also when it
  had been tapped away. Now a tap closes it for good, until another card is half taken (G18). Seen on a Galaxy S23.

## Worked in, in version 6 of the design, and in the app

- **1 January 2027, from the project owner:** short animations that show what is being done or was just done, such as receiving a token, handing in
  tokens, and contact with another phone (G84 to G90), and one that counts down to the start of the game (G91 to G94). First shown on
  [a page](artwork/motion/examples.html) that `artwork/motion.py` makes, then built. **Accepted** by the project owner on the same day, on a
  Galaxy S23. How the vibrations of the countdown feel is not judged yet.

## Still to design

- The pictures in Help.
- A copy of the Game Master's keys, for when that phone breaks. The contract must first say what is copied, and to where.

## Artwork

*29 December 2026. After the behaviour is accepted.*

The animals (the phone's own emoji), icons, font and app icon are placeholders. Emoji differ per phone and are too bright in the
dark theme. Later: an own set of 12 animals and icons in one style, a font, a name and an app icon. First two or three styles as
examples to choose from.

Decided on 30 December 2026: the first examples are **simple silhouettes**, one solid shape in one colour, which can be dim at night.
The style was accepted on the fox and the owl, and all twelve animals are drawn: see `artwork/`. They are in the app too, instead of the emoji.
The tab icons are drawn in the same style, see `artwork/icons/`, and are in the app as well.
The app icon is a flag with a paw on red and blue, for the two sides: see `artwork/app_icon/`. The font is
Atkinson Hyperlegible Next, chosen from three: see `artwork/fonts/`. It only has a zero with a slash, so the app draws the letter O as wide as a digit instead.
The name is **nfCTF**, short for NFC-Capture The Flag, decided on 31 December 2026: a framework for capture-the-flag games, and games derived
from them, in which smuggling tokens past the hunters is a fundamental part.

## To test

- How the vibrations of the countdown feel: short at 3, 2 and 1, and long at the start.
- Hunting mode in the dark: the brightness, whether the vibrations can be told apart through clothing, and what it costs in battery.
- A real NTAG213; a few will be bought. The NTAG216 stays untested.
- Version 6 on a small phone (640 dp high) and with large letters. By calculation the ring of the last 10 seconds then leaves too little room, and
  the button **Start now** is partly below the edge until the user scrolls.

The lost and found link works on an iPhone XR, from both kinds of card. The design is accepted for now (31 December 2026), so the iPhone version
of this app can be made.

Already seen on a Galaxy S23: the new screens of version 3 in Dutch with the light theme, and most of them in English with the dark theme.
Not viewed: a card of another game, and hunting mode for the receiver and the leader. The vibrations, including the warning of the power
button with the screen off, were played according to the phone's own log; nobody has judged how they feel.

Seen on a Galaxy S9 on 31 December 2026: the new screens of version 4 in Dutch with the light theme, and a few in English with the dark theme.
Not viewed: the message for a receiver whom the Game Master refuses, and two roles to hand in again on the Join screen.

Seen on a Galaxy S23 on 1 January 2027, version 5:

- In Dutch with the light theme and in English with the dark theme: choosing the kinds for seven teams, the Teams screen with "(you: ...)" and
  "(not confirmed)", the question to a leader, and a warning with its bar.
- Only in Dutch with the light theme: changing the kind, the lock after the start, a message that is tapped away, its time that stands still
  with another app or a panel in front, a message that goes on in another theme, and "Hold the same card against the phone again!" that comes back
  after another message.
- Only in English with the dark theme: the question if the leader decides, and "Hold the same card against the phone again!", which stays.
- Not viewed: a new leader who is asked again, a Game Master who leads a team with a kind that was set, the connection that breaks
  just after joining, and a message that waits during hunting mode.

And version 6, in recordings of its screen:

- In Dutch with the light theme: the countdown of a hunter with "Start!", a captured token, a half taken card (also in the yellow team), handing in,
  a leader who receives, and joining as a hunter.
- In Dutch with the dark theme: joining as a leader, the countdown of a leader of a hunted team and of the Game Master, a loaded token, and a capture and
  the countdown without animations, with the button in the Simulate panel.
- In English with the light theme: the countdown of a receiver with "Start!", the message at the start on the Check tab, and a tap while the team's
  colour fills the screen, after which the message is still there.
- The phone's own log shows the vibrations in the last seconds and the longer one at the start. Nobody judged how they feel.
- Not viewed: a message that moves above the settings, **Stop** after a half taken card, a phone that is really set to remove animations, and the
  countdown on several phones next to each other (G94).
