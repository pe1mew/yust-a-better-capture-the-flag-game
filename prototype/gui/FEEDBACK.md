# Feedback on the behavioural app

Points that came up while trying the app. New ones are added here first, and then go into [GUI-DESIGN.md](GUI-DESIGN.md) and the app
in one go.

## Worked in, in version 3 of the design

Hunting mode (G55 to G59), copied cards (G60 and G61), and lost and found (G62 and G63). Decided on 30 December 2026.

## To work in: from the next contract

*31 December 2026. These follow from the decisions in the [draft contract](../demo/next/CONTRACT.md), and are not in the design or the app yet.*

- After **Replace leader** (G47), the hunters scan the new leader's code. They keep their tokens, and hand in everything again. Receivers don't
  have to scan again. Both phones and Help must say so.
- **A place to scan a new leader's code.** Someone in a game has no Join tab, and leaving the game first deletes the tokens. The code of a
  leader with a lower number gives a warning, "this seems to be your old leader", and goes on only after a confirmation.
- **Keep the tokens after leaving by itself** (section 9 of the design, 5 minutes after the end): until the next game or for a day. Leaders are
  still walking to the Game Master then, and one of their phones can break. Handing in again must be possible from there.
- The Game Master's screen shows how many phones of a team have started and not finished, and can **close a team** by hand.
- The result names teams without tokens whose kind is unknown.
- **Cards:** a question when a tag was used for something else since it was prepared, and a way to take a lost card off the list.
- In **Teams**, a team can be "unknown" besides hunted or hunters, until the leader's phone has been near the Game Master.
- A code that is refused because of its time can also mean that a phone's clock is wrong. The message should say that too.
- On Android, handing in and joining over Bluetooth show **Android's own screen** to confirm the other phone (D7). Help must say what to press.
- Still to design: a copy of the Game Master's keys, for when that phone breaks.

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
The name is still to do.

## To test

- Hunting mode in the dark: the brightness, whether the vibrations can be told apart through clothing, and what it costs in battery.
- A real NTAG213; a few will be bought. The NTAG216 stays untested.

The lost and found link works on an iPhone XR, from both kinds of card. The design is accepted for now (31 December 2026), so the iPhone version
of this app can be made.

Already seen on a Galaxy S23: the new screens of version 3 in Dutch with the light theme, and most of them in English with the dark theme.
Not viewed: a card of another game, and hunting mode for the receiver and the leader. The vibrations, including the warning of the power
button with the screen off, were played according to the phone's own log; nobody has judged how they feel.
