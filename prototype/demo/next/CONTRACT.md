# Next token and card contract (draft)

What changes in the [contract](../CONTRACT.md) so that the app of the [GUI design](../../gui/GUI-DESIGN.md) can work for real: up to seven
teams, a phone as Game Master, one join code for all hunters, and handing in to the leader. [PROTOCOL.md](PROTOCOL.md) has the formats.

**Status:** draft, 31 December 2026. **Built in Python, without cards or Bluetooth:** the formats, and the rules for
joining, handing in, counting and replacing a leader ([rules.py](rules.py)). Cards and the apps are not. The demo and its tests follow the current contract until this one is
built; then it replaces the sections it names. Everything that isn't named stays as it is. Section 8 has the decisions of the project
owner.

## 1. The hunters' join code

All hunters of a team scan the same code from their leader's phone. They have joined at once: nothing goes back to the leader (G42). So
the code itself must hold all that a hunter needs:

| In the code | For |
|---|---|
| Token file key | Taking tokens off cards |
| Public keys of all other teams | Checking those tokens (G54) |
| Public key of the leader | Handing in so that only the leader can read it |
| A **pass** | Showing the leader that this phone scanned the code |
| Start and end, animals, web address | The screens |

A receiver's code is the same, but with the key of the own team, and with the Game Master's key instead of the leader's.

### Guarantees

- **J1** Scanning is enough to join. No answer, connection or internet is needed.
- **J2** Whoever has the code can't make a token, lead a team, or prepare or restore a card.
- **J3** A pass can't be made up, or changed to another team, role or time. The leader and the Game Master can check it without having
  stored it.

### Obligations

- **J4** The leader's phone makes a new code every 30 seconds, and shows it only while the leader asks for it.
- **J5** An app refuses a code when the time in it differs by more than **2 minutes** from its own clock, either way. The message says that
  the code is too old, or that a clock is wrong.
- **J6** An app refuses a code of a version or kind it doesn't know, with an incomplete or invalid key, or with bytes left over, and changes
  nothing.
- **J7** The app keeps the token file key out of backups, and deletes it when the player leaves the game.
- **J8** Scanning another code of the **same game and team** keeps all tokens. If the key to hand in to has changed, there is a new leader:
  tokens that were handed in before are then to be handed in again (H5). For another game or team, the app first asks to leave this one.

### What this gives up (accepted, D1)

The current contract says that the token file key is never in a QR code. Here it is. **Someone who photographs the hunters' code and has a
modified app can use it as long as that game's keys are used:** refreshing the code (J4, J5) stops an honest app, not a modified one.

- They could read a token off a card and claim it as captured, or empty cards. They can't make tokens.
- Every player with a modified app can already do that: each phone that joined has this key, also in the current contract. What is new is
  that someone who **isn't a player** can do it, without the leader noticing.
- The remedy is a new key for the next game, and that means restoring and preparing all cards.
- A signature on the code would not help: a phone that has not joined knows no key to check it with. That is why a player scans only the
  code of the own leader (G41).

## 2. Token (changes section 1)

The 89 bytes and the version stay the same. The number gets a structure:

| Bytes | Field | Meaning |
|---|---|---|
| 1 | Team | 1 to 7, in the order of the team colours: 1 = red, 2 = blue, 3 = green, 4 = orange, 5 = yellow, 6 = purple, 7 = pink |
| 2 | Leader number | 0 for the first leader of the team, and one higher for every new leader |
| 3–5 | Counter | Counts up from 1, for each leader |

- **T1** Team and number (bytes 1–5) together identify a token. A new leader has another leader number, so can't repeat a number of the old
  one, whose phone may be broken.
- **T4** Only the leader of the team and the Game Master have the team's private key. Anyone with the public key can check a token.
- **T5** The Game Master counts each token at most once. A token of the own team counts as **delivered**, one of another team as
  **captured**, and captured beats delivered. If two teams hand in the same token as captured, the first one counts.
- **T8** Whoever takes a token keeps all 89 bytes until the player leaves the game, also after handing it in. A leader's phone can break
  before it reaches the Game Master.
- **T11** The Game Master refuses a token with a leader number that was never given out, and one that a replaced leader made more than
  2 minutes after being replaced.
- **T12** With a limit on the number of tokens, the Game Master refuses a token with a counter above it. The leader's phone stops at the
  limit by itself; this is for a modified app.

T2, T3, T6, T7, T9 and T10 stay.

## 3. Card (changes sections 2 and 7)

A card is prepared by the Game Master and belongs to no team until a leader of a hunted team adds it (G60). Then its public status gets the
team. The status stays information and not proof (C2).

- **C13** Preparing sets the team to 0 and the status to empty. An app shows such a card as a game card without a team.
- **C14** A leader adds only a card that is empty. The leader's phone counts a card once, by its UID. A card of another team gets the new
  team only after a question.
- **C15** A leader loads a token only onto a card with the own team in its status.

**NTAG21x:** the team is on page 15, which now changes once, when a leader adds the card. A page that is being written can end up as zeros
when the card is pulled away, and then it is no longer a game card. Therefore:

- **F6** Page 15 is `43 46 03` (hex) and the team, where 0 is no team yet. The `03` is a new layout number: apps of the current contract
  refuse the card.
- **F7** The leader's phone stores the UID as pending, writes page 15, reads it back, and only then counts the card. If the same UID comes
  back with zeros on page 15, it writes the page again. Page 15 is never written while the card has a token.

## 4. Keys (replaces the first table of section 3)

| Key | Held by | Allows |
|---|---|---|
| Card master key | Game Master | Everything on every card |
| Token file key | Everyone who joined, and in the hunters' and receivers' codes. Not in the leader's code | Reading and writing token files and public status |
| Team private key, one per team | Game Master, and the leader of that team | Making tokens of that team |
| Team public keys | Game Master and leaders: all. Hunters: all but their own. Receivers: their own | Checking tokens |
| Join key, one per leader | Game Master, and that leader | Making and checking passes |
| Game Master's message key | Private: Game Master. Public: leaders and receivers | Reading what is handed in |
| Leader's message key | Private: that leader. Public: the hunters' code | Reading what is handed in |
| Phone key | That phone only | Proving that messages come from the same phone |

- The Game Master makes all keys when creating the game, for every team, because it isn't known yet which teams will be hunted.
- The **grants** of the current contract disappear. The Game Master stores the phone key of each leader, and a pass replaces the grant of
  hunters and receivers.
- How card keys are derived doesn't change.

## 5. Who may do what (replaces section 4)

| Role | Prepare, restore | Add to a team, load | Take tokens of | Receives from | Hands in to |
|---|:-:|:-:|---|---|---|
| Game Master | yes | | | Leaders and receivers | |
| Leader, hunted team | | Own team | | | |
| Receiver | | | Own team | | Game Master |
| Leader, hunters' team | | | Other teams, if the leader also hunts | Hunters of the team | Game Master |
| Hunter | | | Other teams | | Leader |

Everyone can read the public status. As before, the card can't tell these roles apart, because it has one key for the token file: a modified
app could empty a card, but not make a token. A Game Master who also leads a team does both without sending anything.

A leader of a hunted team could make tokens and have them delivered without a carrier. Signatures can't stop that. A limit on the number of
tokens bounds it (T12), and the Game Master sees how many were delivered.

## 6. Handing in and a new leader

- **H1** Hunters hand in to their leader. Leaders of hunters' teams and receivers hand in to the Game Master, after the end.
- **H2** Whoever receives tokens checks every token as in T7, except that the card isn't there, and stores it before confirming.
- **H3** A leader accepts only tokens of other teams, from a phone with a pass of the own team that the leader's own join key made.
- **H4** The Game Master accepts captured tokens only from the current leader of a team, and delivered tokens only from a receiver with a
  valid pass of that token's team.
- **H5** Handing in the same token again is always safe, and gives the same result. So after a new leader's code is scanned, everything can
  be handed in again.
- **H6** A team has handed in when the last message says that nothing follows, also if it had no tokens at all. That message comes from
  the current leader, or from every receiver of the team that has sent something. The Game Master can't know of a receiver that never came.
- **H7** A phone hears "already accepted" when another phone handed in the token before, or when a delivered token had been captured. The
  answer to a phone doesn't change later, also not when a token that it delivered turns out to be captured.
- **H8** In the result a team is ranked by what it handed in: delivered tokens put it among the hunted teams, captured tokens among the
  hunters. Only a team without tokens is placed by what its leader's phone told (D4).

When the Game Master replaces a leader (G47):

- **N1** From then on the Game Master refuses messages of the old leader's phone.
- **N2** The new leader gets the same team keys, the next leader number and a **new join key**.
- **N3** Hunters scan the new leader's code. Passes of the old leader don't work with the new one.
- **N4** Receivers don't have to scan again: the Game Master still accepts passes that the old leader made before being replaced, or at most 2 minutes
  later, because clocks can differ.
- **N5** Replacing a leader who hasn't joined yet only makes a new invite. That leader number was never given out.

## 7. Time

- **Z1** Start and end come from the Game Master, through the codes. No phone needs an update during the game.
- **Z2** Tokens are taken only between start and end, and loaded only until the end. A leader may start loading early (G52). Handing in works
  after the end too.
- **Z3** Nobody refuses a token because of its time of issue, except in T11. Clocks can differ.

## 8. Decisions

**Decided by the project owner, 31 December 2026:**

- **D1** All hunters scan one code that holds the token file key, because **joining must be fast**. The code changes every 30 seconds, which
  stops an old photo in the normal app. The remaining risk is accepted: with a modified app, a photo works as long as that game's keys are
  used (section 1). The alternative was joining one by one at the leader over Bluetooth, with the key kept out of the code.

- **D2** Clocks may differ by 2 minutes (J5). More would let old codes work longer, and less would refuse more phones.
- **D3** A new leader gets the full limit again, because nobody knows how many tokens the old one gave out. So that team can end up with
  more tokens than the others.
- **D4** The leader's phone tells the Game Master whether the team is hunted or hunters, when it is near. Until then the Game Master sees
  "unknown". This keeps the order of the GUI design.
- **D5** Hunters scan the code of a new leader (N3), because that phone has another key. They keep their tokens.

## 9. Not solved

- If the **Game Master's phone** breaks, the game can't be counted and the cards can't be restored. A copy of its keys is needed, and the
  GUI design has no screen for that.
- A leader's phone that breaks loses what it received. The hunters still have their copies (T8), if they come back.
- A pending token whose card never comes back is still not handed in.
