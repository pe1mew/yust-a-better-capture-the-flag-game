# Next token and card contract (draft)

What changes in the [contract](../CONTRACT.md) so that the app of the [GUI design](../../gui/GUI-DESIGN.md) can work for real: up to seven
teams, a phone as Game Master, one join code for all hunters, and handing in to the leader. [PROTOCOL.md](PROTOCOL.md) has the formats.

**Status:** draft, 1 January 2027. **Built in Python:** the formats; the rules for
joining, handing in, counting and replacing a leader ([rules.py](rules.py)); and preparing and restoring cards, adding them to a team, and
loading and taking tokens ([cards.py](cards.py)). On the reader this ran
on a real NTAG424 and a real NTAG215: the whole chain, every command that changes the card with the connection broken off before and after
it (43 and 158 breaks), and 60 seconds of loading and taking while the card was pulled away (27 tokens with 24 broken connections, and 49
with 20; none lost). Not yet on a real NTAG213 or 216 ([real_card.py](tests/real_card.py)). **Built for
Android** ([android/](android)): the hunter's part, which scans the code, takes tokens and keeps them. The tests compare it with Python on
simulated cards. On a Galaxy S9 it joined with the code and took a token from a real NTAG215 (0.14 s) and a real NTAG424 (0.45 s), after
two taps that were too short. Not tried on a phone: a token that is only half taken. Also built there: the
leader's part, which joins, shows the code for players, adds cards and loads tokens, compared with Python in the same way. On the same S9
it joined, added a real NTAG215 (0.09 s), loaded it (0.33 and 0.46 s, once after the card had moved away too early) and showed the
hunters' code. It also added a real NTAG424 (0.29 s) and loaded it (0.42 s). The Mac found the right mark on a token of both kinds. The
message to join went over USB. A Galaxy S23 then scanned both codes from the S9's screen. As a hunter it was refused the cards of its own
team; after changing to receiver it took two tokens that the S9 had loaded (0.27 and 0.15 s), with an NTAG215 and an NTAG424 in the game.
In a new game, with the S9 as leader of red and the S23 as hunter of blue, the S23 **captured** a token from each of those two cards (0.14
and 0.31 s). The code of blue came from the Mac. Both phones had left their old game first, the S23 with two tokens. Not tried on a phone:
joining again as the same leader. **The Game Master on
a Mac** ([mac_master.py](mac_master.py)) prepares and restores cards, lets leaders join, receives and counts, over Bluetooth. The tests run the app's code
against it over a pretended connection that breaks at many different steps. On 31 December a whole game ran with it, on real cards: four cards
were prepared on the reader, the S9 joined as leader of red and the S23 as leader of blue (2.2 and 4.5 s), and each phone also played for the other
team. As receiver of red the S23 handed in 4 tokens to the Mac (1.3 s) and later 2 more (10.4 s: the first connection didn't finish, and the app
connected again by itself). As hunter of blue the S9 captured 2 tokens and handed them in to the S23 (2.3 s), which handed them in to the Mac (1.3 s).
The Mac counted 6 for red and 2 for blue, each token once. All four cards were restored afterwards. In a second game that evening, with a Huawei SNE-LX1 (Android 10) as third phone, blue's **leader was replaced**
twice: the S23 by the Huawei, and that by the S23 again. The S23 had 2 tokens of a hunter that the Mac never got. The Mac refused it as old leader.
The hunter, on the S9, scanned the new leader's code, handed in the same 2 tokens again, and they counted once. Before it had scanned that code, the
S23 could not read its messages, and took nothing. The Huawei also took over red's four cards for blue. A hunter of red captured their tokens, and the
S9 as leader of red handed them in: 4 accepted. The result was 2 for the hunted and 6 for the hunters. The Huawei joined, and handed in to the Mac
with nothing to hand in, but **could not receive**: Android gave error 2, because no announcement was free any more. Google Play
services, which Quick Share is part of, probably held the place. On 1 January 2027, with Quick Share hidden, the Huawei did announce itself; that this was
the reason isn't proven. In a third game, on 1 January with two real cards, the S23 led red and the Huawei blue. The S9, as hunter of blue, captured 2 tokens and
handed them in to the Huawei (0.2 s after it had connected), which handed them in to the Mac (1.8 s). The Mac counted 2 for the hunters,
and restored both cards. The **choice between hunted and hunters** (D4) was tried that day too, with the Mac and the Huawei. In one game the Huawei led red and another phone blue.
Both leaders agreed with the Game Master, and after the start the Huawei could not change it any more. In the next one the Huawei changed blue from hunters to hunted while joining,
and the Mac showed that. It changed it back before the start, and after the start it could only tell the same again. In a third
game, which had started already, the first leader of red said hunted and was replaced. The S23 joined as the new leader and changed it to hunters, which
the Mac showed. The Game Master had left blue to its leader, and the Huawei chose hunted. Not seen with a real phone: "(not confirmed)", for a
leader whose phone joined but didn't tell the kind. Not tried with the Mac and phones: several phones at the same time, closing
a team, a token that reaches the Mac from two phones, more than 4 tokens at once, Bluetooth that goes off, and a greater distance. **Not built:** a Game Master who also
leads a team, a phone as Game Master, a leader who hunts, and the rest of the apps. **Handing in** is built for both sides in Android's Java
code and compared with Python. Between a hunter and the leader it goes over Bluetooth, with a button for the hunter and automatic receiving
for the leader. The tests break a pretended connection off at every step. On 31 December the S23, as hunter, handed in
3 tokens and later 1 more to the S9 as leader, in 1.5 and 1.2 s after choosing the leader, of which 1.3 and 1.0 s was connecting. Not tried on
phones: a connection to a leader that breaks while handing in, Cancel on Android's screen, several hunters at once, and a greater distance. The demo and its tests follow the current contract until this one is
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
  nothing. The same goes for two teams with the same animal, and for a web address that breaks the rules of the protocol.
- **J7** The app keeps the token file key out of backups, and deletes it when the player leaves the game.
- **J8** Scanning another code of the **same game, team and role** keeps all tokens. A higher leader number, or another key
  to hand in to, means a new leader: a hunter then hands in everything again (H5). A **lower** number is probably a leader who has been
  replaced: the app warns, and goes on only if the player confirms. It doesn't refuse, because a false code with a high number would then
  keep a hunter away from the real leader. For another game, team
  or role, the app first asks to leave this one.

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

A token stays 89 bytes, but gets **version 3**, because the 8 bytes that were kept for a position now hold a mark (T10). The number gets a
structure:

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
- **T8** Whoever takes a token keeps all 89 bytes until the next game or for a day after the end, also after handing it in and after the app
  left the game by itself. A leader's phone can break before it reaches the Game Master.
- **T10** The position is replaced by a **mark**, that only the join key of the leader who made the token can give. A new leader has the same
  team key but another join key, so this shows which of them made it. Only the Game Master can check it.
- **T11** The Game Master refuses a token with a leader number that was never given out, one with a mark that doesn't belong to that leader,
  and one that a replaced leader made more than 2 minutes after being replaced. A token that was accepted before stays accepted (H5).
- **T12** With a limit on the number of tokens, the Game Master refuses a token with a counter above it. The leader's phone stops at the
  limit by itself; this is for a modified app. A leader of hunters refuses such a token too, also
  when hunting. A hunter's phone doesn't know the limit.
- **T13** For everyone except the Game Master, two tokens are the same only if all 89 bytes are. They can't check the mark, so a false token
  could otherwise take the place of the real one with that number. So a hunter's phone also compares all bytes, and not the number, in step 3
  of taking a token. A leader hands in both, and the Game Master counts the real one.

A leader who leaves the game and joins it again as the same leader **goes on counting** where the phone was (T1, T6). A token that never
reached its card, because the card didn't come back, still uses a number and counts for the limit.

- **T6** The issuer stores a new number before writing the token. After an error, a token that did reach the card is finished. If the card
  turns out to be **empty**, it gets a **new** token, and the first number is lost: that token may have been on the card and taken since, and
  would be worth nothing the second time.

T2, T3, T7 and T9 stay.

## 3. Card (changes sections 2 and 7)

A card is prepared by the Game Master and belongs to no team until a leader of a hunted team adds it (G60). Then its public status gets the
team. The status stays information and not proof (C2).

- **C13** Preparing sets the team to 0 and the status to empty. An app shows such a card as a game card without a team. What is on the card
  decides the rest:
  - a **real token of this game** stays, and so does the team: only the web address changes (L1);
  - a token that isn't valid, such as one of an earlier game, and a flag's receipt are cleared;
  - a **copied** token is refused: restore the card first (G60).
- **C16** Restoring asks first if the card has a real token of this game. It clears a copy without asking (G60).
- **C17** Between two actions anything can happen to a card. If a known tag has contents that are neither the game's nor from the backup, its
  owner used it for something else: preparing and restoring ask first. An NTAG424 with factory keys and settings is treated as a new card.
- **C14** A leader adds only a card that is empty. The leader's phone counts a card once, by its UID. A card of another team gets the new
  team only after a question.
- **C15** A leader loads a token only onto a card with the own team in its status. A card that an earlier leader of the team added can be
  loaded at once, and then counts as added.
- **C18** If a phone has a half taken token (saved as pending, C7) and the card comes back **without that token**, the token counts as taken
  by this phone, also when the card carries another one by now. That is all this tap does: a new token needs another tap. Only a flag's
  receipt **for that token** (same team, number and card) shows that it was not this phone. Unknown contents, or a card that was restored,
  don't stop it either. After the end of the game this still works; but if the token is still on the card then, it stays there, and the
  phone stops asking for the card.

**NTAG21x:** the team is on page 15, which now changes once, when a leader adds the card. A page that is being written can end up as zeros
when the card is pulled away, and then it is no longer a game card. Therefore:

- **F6** Page 15 is `43 46 03` (hex) and the team, where 0 is no team yet. The `03` is a new layout number: apps of the current contract
  refuse the card.
- **F7** The leader's phone stores the UID as pending, writes page 15, reads it back, and only then counts the card. If the same UID comes
  back **within 2 minutes**, with zeros on page 15 and the same pages 4 to 14, it writes the page again. Otherwise the card goes to the Game
  Master: a tag that was restored meanwhile can have zeros there too. Page 15 is never written while the card has a token.

## 4. Keys (replaces the first table of section 3)

| Key | Held by | Allows |
|---|---|---|
| Card master key | Game Master | Everything on every card |
| Token file key | Everyone who joined, and in the hunters' and receivers' codes. Not in the leader's code | Reading and writing token files and public status |
| Team private key, one per team | Game Master, and the leader of that team | Making tokens of that team |
| Team public keys | Game Master and leaders: all. Hunters: all but their own. Receivers: their own | Checking tokens |
| Join key, one per leader | Game Master, and that leader | Making and checking passes, and the mark of a token (T10) |
| Game Master's message key | Private: Game Master. Public: leaders and receivers | Reading what is handed in |
| Leader's message key | Private: that leader. Public: the hunters' code | Reading what is handed in |
| Phone key | That phone only | Proving that messages come from the same phone |

- The Game Master makes all keys when creating the game, for every team, because it isn't known yet which teams will be hunted.
- The **grants** of the current contract disappear. The Game Master stores the phone key of each leader, and a pass replaces the grant of
  hunters and receivers.
- How card keys are derived doesn't change.
- The card master key and what was on every card before the game are kept **apart from the game**, because they last longer. That file may
  go only when every card has been restored, or taken off the list by the Game Master because it is lost.
- When the Game Master goes on with the cards of an earlier game, only the **card master key** is kept, and
  with it the token file key, which is made from it. So a photo of an old code still opens these cards (D1). All other keys are new, or old tokens
  would be valid again and the game would have the same ID.

## 5. Who may do what (replaces section 4)

| Role | Prepare, restore | Add to a team, load | Take tokens of | Receives from | Hands in to |
|---|:-:|:-:|---|---|---|
| Game Master | yes | | | Leaders and receivers | |
| Leader, hunted team | | Own team | | | |
| Receiver | | | Own team | | Game Master |
| Leader, hunters' team | | | Other teams, if the leader also hunts | Hunters of the team | Game Master |
| Hunter | | | Other teams | | Leader |

Everyone can read the public status. As before, the card can't tell these roles apart, because it has one key for the token file: a modified
app could empty a card, but not make a token. A Game Master who also leads a team does both without sending anything:
inside that phone, the leader joins and hands in by the same rules.

A leader of a hunted team could make tokens and have them delivered without a carrier. Signatures can't stop that. A limit on the number of
tokens bounds it (T12), and the Game Master sees how many were delivered.

## 6. Handing in and a new leader

- **H1** Hunters hand in to their leader. Leaders of hunters' teams and receivers hand in to the Game Master, after the end.
  The Game Master's screen decides when to receive; what comes in earlier is not refused, because clocks can differ.
- **H2** Whoever receives tokens checks every token as in T7, except that the card isn't there, and stores it before confirming.
- **H3** A leader accepts only tokens of other teams, from a phone with a pass of the own team that the leader's own join key made.
- **H4** The Game Master accepts captured tokens only from the current leader of a team, and delivered tokens only from a receiver with a
  valid pass of that token's team.
- **H5** Handing in the same token again is always safe, and gives the same result. So after a new leader's code is scanned, everything can
  be handed in again.
- **H6** A phone has finished when its last message says that nothing follows, also if it had no tokens. A team has handed in when **every
  phone that sent something has finished** (a replaced leader no longer counts), and the phones that must come have come:
  - the current leader, if the team hunts: its leader's phone told so, the Game Master chose so (D4), or it handed in captured tokens;
  - at least one receiver, if the team is hunted: it handed in delivered tokens, or its leader's phone told so. That no longer counts
    if the team handed in its first captured tokens after that. The Game Master's own choice is not enough here, because the leader can have
    chosen otherwise and still have tokens.

  If neither is known, only the leader's own message will do. The Game Master can't know of a receiver that never came.
- **H7** A phone hears "already accepted" when another phone handed in the token before, or when a delivered token had been captured. The
  answer to a phone doesn't change later, also not when a token that it delivered turns out to be captured.
- **H8** In the result a team is ranked by what it handed in: delivered tokens put it among the hunted teams, captured tokens among the
  hunters. That includes tokens that count for another team in the end, so a team can be in a ranking with 0. Only a team without tokens is
  placed by what its leader's phone told, or else by what the Game Master chose (D4). If that is unknown too, the result names the team separately.
- **H9** The Game Master can close a team by hand, for example when a phone broke halfway, and sees how many phones haven't finished. What was
  received stays counted. If a phone of that team sends a message after which more follows, or its leader is replaced, the
  team is open again, and H6 decides.
- **H10** An old message, sent again by someone else, changes nothing. Every message to the Game Master, except a request to join, has a number
  that counts up for each phone, stored before it is used. With a number that isn't higher than the last one, its tokens still get their answer, but it doesn't
  change whether the team has handed in, or what kind it is.

When the Game Master replaces a leader (G47):

- **N1** From then on the Game Master refuses what the old phone sends as leader. When that phone hears refusal 3, it stops showing codes.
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
- **D6** A replaced leader with a modified app must not be able to spoil the new leader's tokens. That is why a token has a mark and a new
  version (T10, T11).
- **D4** The **Game Master chooses** for each team, when making the game, whether it is hunted or hunters, or leaves it to the leader. The choice
  is in the leader's code; after **Replace leader** that is the last one that a leader told. When joining, the **leader agrees or changes it**, and the phone tells the Game Master, who sees which teams were
  changed, and what the choice was. After that another kind can be chosen **until the start**. Who joins after the start can still choose once, while joining. The same kind can always be told again (H6). The
  Game Master doesn't check that time, because a choice from before the start may arrive later. What a team hands in still says more than either
  (H8). Changed by the project owner on 1 January 2027; before that, only the leader chose.
- **D5** Hunters scan the code of a new leader (N3), because that phone has another key. They keep their tokens.
- **D7** On Android, the app lets **Android look for the receiver**, and the player confirms it on Android's own screen. Google asks this of
  apps with children among their players, and on the S9 it worked without the location permission. It costs one tap more at each
  hand-in. On an iPhone the app looks itself. The alternative was that the app looks itself on Android too.
- **D8** The **leader receives automatically**: hunters hand in one after another, and the leader presses nothing. The **hunter starts** each
  hand-in. A phone never hands in by itself when a leader happens to be near.

## 9. Not solved

- A replaced leader with a modified app can still make tokens with its **own** number and an older time, and passes for receivers. They count
  for the own team, up to the limit, like tokens that a leader delivers without a carrier (section 5).
- Such a leader, or anyone with a photo of a receivers' code and a modified app, can also act as a receiver: make a hunted team look handed in
  too early, or open a closed team again. No token is lost by that, and the Game Master sees the number of tokens.
- If the **Game Master's phone** breaks, the game can't be counted and the cards can't be restored. A copy of its keys is needed, and the
  GUI design has no screen for that.
- A leader's phone that breaks loses what it received. The hunters still have their copies (T8), if they come back.
- A pending token whose card never comes back is still not handed in.
- A phone can't see who emptied a card (C18). If a hunter's tap breaks off **before** the card is emptied, the carrier then delivers the
  token, and the hunter taps the same card again, the hunter claims it too, and captured beats delivered. The token still counts once.
  In the same way a hunter can claim a token that another hunters' team took (the first to hand in gets the point), or one that the Game
  Master cleared. It also works on purpose: tap, pull away early, and tap the card again later. And a forged receipt can erase a half taken
  token, because a phone can't check the signature of a flag.
- If a new leader's phone doesn't get the **answer to its request to join**, it can ask again only while it still can scan the code, and the Game
  Master doesn't show that code any more. The Game Master then has to replace the leader (N1).
- What a **leader took while hunting** is only on that phone. If it breaks, or if the leader is replaced before handing in, those tokens
  don't count.
