# GUI design

Design of the user interface of **nfCTF** (NFC-Capture The Flag), the phone app. Version 6, 1 January 2027. Version 1 was approved for building the
behavioural app; version 2 added sliding tabs, a Game Master who also leads a team, and what building it brought up. Version 3
adds hunting mode, copied cards, and lost and found. Version 4 adds what follows from the decisions in the
[next contract](../demo/next/CONTRACT.md): a new leader's code (G70 to G73), handing in after the game (G74), closing a team (G75), lost cards
(G76 and G77), and Android's own screen (G78 and G79). G80, always portrait, was added on the same day.
Version 5 adds that the Game Master chooses hunted or hunters for each team, and that the leader can change it (G81 to G83). Messages now go away by themselves (G18).
Version 6 adds short movements (G84 to G90) and the countdown to the start (G91 to G94).

**Version 3 is accepted for now** by the project owner, on 31 December 2026. What version 6 adds, the movements and the
countdown, was accepted on 1 January 2027, on a Galaxy S23; how the vibrations of the countdown feel is not judged yet. What versions 4 and 5 add
is in the app, but not judged yet. [This page](artwork/motion/examples.html) shows the movements as they were proposed.

It describes what people see and do, not how it works underneath. After approval, an app is built that behaves as
described here with nothing real behind it (section 12), to try out and accept.

Rules are numbered (G1, G2, …) so that feedback can refer to them. **(A)** marks an assumption: proposed during the
input, and not objected to, but not explicitly chosen either. Everything else was decided by the project owner.

## 1. Principles

- **G1** One app for every role. What it shows depends on the role and on the state of the game.
- **G2** A screen shows what you are doing now, and little else. Status is in the sheet at the bottom (section 5).
- **G3** The app never asks for a name. It shows only role and team.
- **G4** Everything works without internet.
- **G5** Everything can be done by tapping. Swiping is a shortcut. (A)
- **G6** Colour is never the only sign. There is always a symbol and a word too. (A)
- **G7** The same screens on Android and iPhone. The one difference: on an iPhone, a **Scan card** button starts reading a
  card, because it can't do that by itself. (A)

## 2. Look

### Language

- **G8** Dutch and English. The app follows the phone's language; the user can choose another one.
- **G9** More languages come with a new version of the app, after peer review. No text is fixed in the code.
- **G10** If the phone's language is not available, the app uses English. (A)

### Themes

- **G11** Light, for the day, with normal bright colours. Dark, for the night, which must not light up the surroundings,
  with colours that are still recognisable.
- **G12** The app follows the phone; the user can choose light or dark.
- **G13** Starting the app, the camera and pop-ups are dark too in the dark theme. Only a QR code is light, because it can't
  be scanned otherwise; the screen goes back to dark when it closes. (A)
- **G65** One layout everywhere: spaces of 4, 8, 16 or 24, and the same rounded corner for buttons, rows and panels. (A)
- **G66** Buttons have no outline; their fill sets them apart. On a team colour with white text they are white, on one with black text
  they are black, and on a white panel they are light grey. In the dark theme they are dark grey. (A)
- **G67** Below the one large button there may be a quieter one, in a shade of the team's colour, such as **Hunting mode**. There are no
  underlined links. (A)

### Backgrounds

| Kind of screen | Background |
|---|---|
| General: joining, checking, settings | Grey tints |
| Tasks of the Game Master | Yellow-red diagonal stripes; text is on a solid panel (A) |
| Anything of a team | One solid colour: the team colour, with a distinct icon for the task |

### Team colours

- **G14** Up to 7 teams, with simple colours that young scouts remember. Red, blue, green and orange were chosen; yellow,
  purple and pink complete the set (A). They are handed out in the order of the table (A).
- **G15** Every team also has an animal as its symbol, chosen by the Game Master from a fixed set. The app shows both:
  "Red – Fox". (A)

| Team | Light | Text | Dark |
|---|---|---|---|
| Red | `#C62828` | white | `#4F0D0D` |
| Blue | `#1565C0` | white | `#0B2C5C` |
| Green | `#2E7D32` | white | `#0F3B16` |
| Orange | `#F57C00` | black | `#6B3300` |
| Yellow | `#FDD835` | black | `#5A5200` |
| Purple | `#6A1B9A` | white | `#33124D` |
| Pink | `#F48FB1` | black | `#6B2A48` |

General grey is `#ECEFF1` (light) and `#141414` (dark). In the dark theme, text is light grey, `#C8C8C8`, not white.

These values were calculated, not yet judged on a phone in the dark. Text has a contrast of at least 4.8 in both themes.
For colour-blind people, red and green are almost the same in the dark theme, and so are orange and yellow, and blue and
purple. That is why G6 and G15 matter.

### Messages

- **G16** A message is a green, orange or red panel with a **white edge**, a symbol and a word. The edge sets it apart
  from the background, so these may be team colours too.
- **G17** Outside the white edge is a thin dark line: white alone is hard to see on yellow, pink and orange. In the dark theme
  the edge is light grey, `#9E9E9E`. (A)
- **G18** A message goes away when the user taps it, and otherwise **by itself**: success after 4 seconds, warnings and errors after 10. A bar
  at the bottom of the panel, in the style of the bar on the Game screen, runs empty in that time. The time stands still
  while the message can't be seen: in hunting mode, behind a code, the camera or a question, and with another app open. One message stays until it is tapped or the card is back: "Hold the same card
  against the phone again!", because a token can be lost there. If another message or hunting mode takes its place, it comes back after that.
  Once tapped away it doesn't come back; leaving the game still warns about the card. (A for the number of seconds, and for that exception)
- **G19** A message lies over the middle of the screen. Tabs, menu and strip stay visible. (A)

| Kind | Symbol | Light | Dark | Vibration (A) |
|---|---|---|---|---|
| Success | ✓ | `#1B7837` | `#12401F` | One long |
| Warning | ! | `#B45309` | `#5C2E00` | Two short |
| Error | ✕ | `#B3261E` | `#571310` | Two short |
| Token half taken | ✕ | As an error | As an error | Three long (G58) |

- Vibrations that say something are marked as an **alarm** on Android. Otherwise it takes them for touch feedback, which people switch off,
  and ignores them when the screen is off.
- **G20** Vibration by default. Sound is off, and can be switched on in the settings: it gives a hunter away. (A)

### Movement

- **G84** Something moves only if something **happens**, or if the user has to do something now. A screen that waits stands still: that saves the
  battery, and doesn't draw attention in the dark. (A)
- **G85** One picture for everything: a token is a **disc** with the colour and animal of the team it came from. This phone is filled and
  shows its team's animal if it is in a team, another phone is an outline. This phone is always on the right, so what comes in moves to the right.
  If the phone doesn't know which team a token came from, the disc is grey. (A)
- **G86** What was **just done** moves inside the message, in the place of the ✓, for at most 1 second. Then the ✓ is there as before. Text and
  vibration come at once. When the message goes away, the number on the screen swells once if it changed. (A)
- **G87** What is **being done** repeats calmly, in the place of the icon on the screen with **Stop**. A token is shown as gone over only when it
  is really stored on the other side. (A)
- **G88** A movement never makes anyone wait. The next card, a tap or a new message ends it at once. A tap while the team's colour fills the
  screen only ends that: the message is still there. (A)
- **G89** In the dark theme the same colours are used as for everything else, so nothing becomes brighter. Nothing flashes, in either theme. In
  hunting mode nothing moves at all (G55). (A)
- **G90** If the phone is set to **remove animations** (Android) or **reduce motion** (iPhone), only the last picture is shown, and the countdown
  goes in steps of a second. The app has no setting of its own for it. (A)

| Moment | What moves (A) |
|---|---|
| Token captured, delivered | A disc jumps from the card to this phone |
| Token loaded | A disc jumps from this phone to the card |
| Handed in, to the leader or the Game Master | Discs jump to the other phone, one for each token and at most five |
| Tokens received from a hunter | The same discs come in |
| Looking for the other phone | Waves leave this phone |
| Connected | The other phone appears, and dots run to it from this phone |
| Hold the same card again | The card keeps moving to the phone, in the place of the ✕, until a tap or until the card is back |
| Joined | The team's colour fills the screen from the middle in half a second, and the animal grows with it. After 0.9 seconds the message is there. Not for a new leader of a team that had one: that message is a warning |
| Anything else, such as preparing a stack of cards, a team that hands in to the Game Master, and every warning | Nothing |

## 3. Layout

```
┌──────────────────────────────────┐
│ [Hunt] [Check]                ☰  │  tabs and menu
├──────────────────────────────────┤
│                                  │
│                3                 │  one large number
│           tokens I hold          │
│                                  │
│   Hold a card against the phone  │  what to do now
│                                  │
│       [ Hand in to leader ]      │  at most one large button
├────────────── ▬▬ ────────────────┤
│  (fox)   0:42                    │  strip
└──────────────────────────────────┘
```

- **G80** The app is always upright (portrait), on every screen, also when the phone is turned. Android may ignore this on a tablet or an
  unfolded folding phone.
- **G21** At the top right is the button for the settings with three bars, on every screen in the same place.
- **G22** To the left of it are **tabs** for the roles and tasks that are allowed in the current state. What is not allowed
  has no tab.
- **G23** The tabs are always shown, even if there is only one.
- **G24** A tab has an icon and a short word. All tabs are equally high and wide, in one bar. The chosen tab has the colour of its screen
  and is one with it; the others are quiet, without a background. (A)
- **G24a** The row of tabs **can be slid sideways** when there are more than fit. An arrow at the end shows that there are more, and
  the active tab always slides into view. (A for the last sentence)

## 4. Moving between screens

- **G25** Tapping a tab shows that screen.
- **G26** Swiping left or right shows the neighbouring screen, but **only if the swipe starts at the edge** of the display. A
  swipe that starts anywhere else does nothing. This prevents changing screens by accident.
- **G27** The next screen slides along with the finger. The change happens after about a third of the width; a shorter swipe
  springs back. A short vibration confirms it. It stops at the first and last tab. (A)
- **G28** While phones are exchanging something, tabs and swiping are locked, and the large button says **Stop**. (A)

On many Android phones, a swipe from the edge means "back". The app then treats "back" from the left edge as the previous
tab, and from the right edge as the next one. Whether that feels right must be tried on a real phone.

## 5. Strip and sheet

- **G29** Status and game information are in a sheet that is swiped up from the bottom. It never opens by itself.
- **G30** Only a strip sticks out, with icons or short texts that show that there is something.
- **G31** The strip always shows the team symbol and the time left. Before the start it shows the time until then, and after the
  end "Game over". Outside a game it shows nothing but the handle. (A for the last three)
- **G32** Tapping the strip opens the sheet too. The handle is just above the phone's own edge, where swiping up closes the
  app. (A)

| In the strip, only when it matters (A) | In the sheet (A) |
|---|---|
| Symbol for NFC or Bluetooth that is off | What is wrong, and a button that opens the phone's setting |
| Battery, below 30% | Battery level |
| A dot, for a new event | The latest events, such as "20:14 Token captured from Blue" |
| | Team, role, game code, start and end time |
| | Tokens handed in |

## 6. What a card does

- **G33** A card that is held against the phone is **only checked**, and the app jumps to the **Check** tab with the result.
- **G34** Only when the **Hunt** screen is active is a token captured.
- **G35** In the same way, only the screen that is made for it changes a card: (A for all but Hunt and Hand out)

| Active screen | What happens to the card |
|---|---|
| Hunt | The token is captured |
| Receive, of a receiver | The token is taken as delivered |
| Hand out | An empty card is loaded, without a button |
| Cards | The card is prepared, or restored |
| Any other | It is only checked, and the app jumps to Check |

- **G36** After a jump the app stays on Check. If the card has a token that this phone may capture, the large button says
  **Capture this token**. It goes to Hunt, where the card must be held against the phone again. (A)
- **G37** One tap, one action: a card that stays against the phone does not count twice. (A)
- **G38** While phones are exchanging something, cards are ignored. (A)

**Check** shows one of these, large, on the colour of the card's team, or on grey:

| Result | Text |
|---|---|
| Token | "Blue – Owl. This card carries a token" |
| Empty | "Blue – Owl. This card is empty" |
| Not prepared, or another kind of card | "This is not a game card" |
| Copied token | "This token was copied from another card. Take this card to the Game Master". For the Game Master: "This card is a copy" |
| Locked for another game | "This card belongs to another game" |

### Hunting mode

A phone reads no cards when its screen is off. In hunting mode the app stays open and only *looks* switched off.

- **G55** A hunter, a receiver, and a leader who hands out tokens can switch it on, from their own screen: Hunt, Receive or Hand
  out. It is there only while that screen changes cards. The first time, it is explained.
- **G56** The screen is almost black, with only a very dim number and the time left. Touching it does nothing. **Holding for one second**
  brings the normal screen back; a second finger cancels that. The first 5 seconds say so (A). If the last card gave a warning, it is
  still there, to explain the vibration (A).
- **G57** A card is handled as on that screen. The answer is a vibration only, as in section 2. Nothing lights up, and there is no
  sound, even if sound is on. If the phone switches between light and dark meanwhile, the app follows only after hunting mode, because
  that would light up the screen for a moment.
- **G58** If a token is only half taken, the phone gives **three long** vibrations. It repeats them every 5 seconds until the same card is
  back, for at most 30 seconds. Another card doesn't stop this.
- **G59** If the power button switches the screen off, the phone warns with five quick pulses, because nothing is captured then. At the
  end of the game hunting mode stops by itself. (A for the last sentence)

The screen stays on, which costs battery: advise a full battery or a power bank for a whole evening. An iPhone needs a tap before every
card, so the mode helps less there.

### Copied cards

- **G60** A card with a copied token is refused everywhere, and nothing on it changes. **Only the Game Master can clear it**, with Restore on
  the Cards screen, also during the game. After that it is prepared again like any other, and belongs to no team until a leader adds it.
  - A copy is cleared without asking. **During the game**, a card with a real token asks first. After "Clear", the same card must be held
    against the phone again.
  - During the game, Restore goes back to Prepare after one card. Before and after the game it stays on, for a whole stack.
- **G61** A copy can be recognised only while it carries a token, and only by a phone that has joined. Before joining, Check shows it as a
  token.

## 7. Who has which tabs

| State | Tabs |
|---|---|
| Not in a game | Join · Check |
| Game Master | Game · Cards · Teams · Check |
| Game Master, after the end | Game · Cards · Teams · Result · Check |
| Game Master who also leads a team | The same, with the leader's tabs before Check |
| Game Master who leads a team, before choosing its kind | The tabs of the Game Master · Team · Check |
| Leader of a hunted team | Hand out · Team · Check |
| Leader of a hunters' team, before the start | Team · Check |
| Leader of a hunters' team, from the start | Receive · Team · Check |
| Receiver | Receive · Check |
| Hunter | Hunt · Check |

Hand out is there before the start too, because a leader may start early.

- **G39** A leader of a hunters' team who also wants to hunt gets a Hunt tab, with a switch on the Team screen. (A)
- **G40** In the Team tab the leader can still add players during the game. (A)

## 8. Screens

### Not in a game

**Join** (grey)
- Large button **Join a game**. It opens the camera: "Scan your leader's code".
- If a Game Master or leader nearby announces a game: "A game is starting nearby", and the teams that are ready for players.
- **G41** You can only join with the QR code of your own leader. The announcement is information.
- The first time, one sentence explains why the app needs the camera and Bluetooth, before the phone asks. (A)

**Check** (grey): "Hold a card against the phone", then the result as in section 6.

### Joining

| Who | What they see |
|---|---|
| **Hunter**, **receiver** | Scan, and at once the screen turns to the team colour: "You are a hunter – Red, Fox". No waiting |
| **Team leader** | Scan, the question whether the team is hunted or hunters (G82), "Joining, stay close", and then: "You are the leader of Red – Fox" |

- **G42** All hunters of a team scan the **same code**, at the same time if they like. The leader gets no feedback on the phone, but
  sees it: every phone turns to the team colour.
- **G43** The code refreshes about every 30 seconds, and the app refuses one that is too old. (A)
- **G44** Team leaders join one by one, with confirmation on the Game Master's phone. (A)

**Another code during a game**
- **G70** Whoever is in a game, except the Game Master, can scan a new code from the settings: **Scan a code**. It is meant for the code of
  a new leader. (A)
- **G71** A code of the same game, team and role keeps all tokens. What happens depends on the code: (A for the exact form)

| Code | What the player sees |
|---|---|
| Of a new leader | "You have a new leader. You keep your tokens". For a hunter, the number becomes **all** tokens again, because they must be handed in again |
| Of the same leader | "This is already your leader". Nothing changes |
| Of a leader with a lower number | A question: "This seems to be your old leader. Use this code anyway?" |
| Of another game, team or role | A question, to leave this game first. It says what happens to tokens that are not handed in: they go only with another **game** (G74) |
| For a leader: an older code | "This code was already used. Ask the Game Master for a new one". The same if the Game Master refuses a code |

- **G72** If a hunter hands in and the leader's phone refuses the player, or there is no answer twice in a row, the message also says: "Do
  you have a new leader? Scan the new code", with a button for it. (A)
- **G73** A **receiver** doesn't have to scan again after a new leader, and is not asked to.

**Android's own screen**
- **G78** On Android, the phone that joins as a leader or hands in lets **Android** look for the other phone. The same goes for **Tell the
  Game Master**. Android then shows its own small window, with a name such as "CTF team 01", and the player presses **OK**, at each
  hand-in. The app can't change that window, its language or its colours. "00" is the Game Master, and the teams are numbered in the order
  of the table of team colours. An iPhone doesn't have this window.
- **G79** Just before, the app says what is coming: "Your phone asks if it may connect. Press OK". If the player presses Cancel, nothing is
  sent, and the large button is there again. (A)

### Game Master (yellow-red stripes)

**G45** Creating a game is a deliberate action: settings, **Create a game**, and one confirmation. It is locked while a game is being
set up nearby: "There is already a game being set up nearby". After a clear warning it can be started anyway (A).

**Game**, before the start, step by step: (A for the order)
1. A new key, or go on with the last one. An old key is kept until all cards made with it are restored, or lost (G77).
2. The number of teams, 2 to 7, and for each an animal and **G81**: **hunted**, **hunters** or **leader decides**. It starts at "leader decides",
   and a tap gives the next one. It is in the code for the leader.
3. The kind of game: with or without a limit on the number of tokens.
4. Start and end time.

During the game it shows the time left, very large, and how many teams have joined.

**Cards**
- Switch: **Prepare** or **Restore**; it goes back to Prepare when the screen is left. (A)
   Then hold the cards against the phone one by one; a number counts along. Can be done long
  before a game, or in between. (A)
- **G46** Restoring asks for one confirmation, not one for every card. (A) During the game G60 applies as well.
- **G76** If a card was used for something else since it was prepared, the app asks first, for that card: "This card was used for
  something else. Overwrite it?" After "Overwrite", the same card must be held against the phone again. (A for the last sentence)
- **G77** Under Restore is how many cards are still out: "3 cards not back yet". Below it is a quieter button, **These cards are lost**.
  After one confirmation they are taken off the list. If such a card turns up later, it can't be restored any more, and the question says
  so. All cards that are still there must be restored first, because the app can't tell which ones are lost. (A) The button isn't there
  during the game, when the cards are with the carriers. (A)

**During the game**, Game shows the time left, a bar that fills from the start time to the end time, and the animals of all teams in one
row. A team that hasn't joined yet is grey. (A)

**Lost and found**
- **G62** On the Game screen, the Game Master can enter one web address for whoever finds a card. Any phone shows it, without the app. The
  app shows how many characters are left, refuses what is not an `https` address, and says "Everyone who holds a card can read this". It
  can be changed at any time, also during a game, and is kept for the next one. Leaving it empty is fine.
  The page behind it says where to hand in the card, and also links to the **online help** for the game. The help in the app stays, for
  use without internet (G4).
- **G63** It is written on every card that is prepared after that. Cards that were prepared earlier keep the old address until they are
  prepared again. The app itself doesn't show the address on a card.
- With **another** app open, a phone may show the web page when a card touches it. That is accepted; Help says to keep the app open. What is
  on the card is in section 9 of the [contract](../demo/CONTRACT.md).

**Teams**
- A row for each team: colour, animal, joined or not, handed in or not, and hunted, hunters or **unknown**. It is unknown if the
  Game Master left it to the leader, until the leader's phone has told it (G82) or the team hands in. Before that team joins, its row names no kind.
- **G83** The Game Master sees what became of the choice: "hunted (you: hunters)" if the leader changed it, with a message at that moment, or
  if what the team handed in shows it. "Hunted (not confirmed)" if the leader has joined but no leader of this team has told it yet. What a team
  hands in says more than either. (A for the texts)
- Tapping a team that hasn't joined shows the code for its leader.
- **G46a** **The Game Master can lead a team too:** tapping a team without a leader also offers **I lead this team myself**. That is
  possible for one team. Its tokens count without sending anything. In the list that team has a star. (A for all but the first
  sentence)
- **G47** Tapping a team that has joined offers **Replace leader**, for when a leader's phone is broken. After one confirmation, the old
  leader can no longer take part, and a code for a new leader appears. The team comes to the Game Master and sets up again in the normal
  way. Its members keep their tokens, also those they had handed in to the old leader. (A for the last sentence) The confirmation also
  says what the team must do: "Hunters scan the code of the new leader. Receivers don't have to do anything". The new leader's phone says
  the same after joining. The old leader's phone stops showing codes when it hears that it was replaced: "Another phone leads this team
  now". It then has only Team and Check, and loads or captures nothing more. (A for the texts, and for the last sentence)
- If all teams are of the same kind, a warning appears. It doesn't block anything. (A)
- After the end: **Receive tokens**, from every receiver and leader in turn, with a tick for each team. (A)
- **G75** (See H6 and H9 of the [next contract](../demo/next/CONTRACT.md).) After the end, a team's row also says how many of its phones have started and not finished: "2 phones, 1 not finished". Tapping
  it offers **Close team**, for a phone that broke halfway, or before it handed in anything. One confirmation says that what was received still counts. A closed team opens
  again by itself if one of its phones goes on, or if its leader is replaced. (A for the texts and the place)

**Result**, only after the end, and only on this phone: (A for the last part)
- **G48** The joint totals at the top, and below them **two rankings**: the best hunted team and the best hunters' team.

```
        Hunted 34  –  Hunters 27
  Best hunted team      Best hunters
  1  Blue – Owl    19   1  Red – Fox      14
  2  Green – Frog  15   2  Orange – Lynx  13
```

- Teams with the same number share a place. If there is only one kind of team, there is one ranking. (A)
- If a team hasn't handed in yet, that is shown above the result. (A)
- A team without tokens is in the ranking of its kind, with 0. If its kind is unknown, it is named below the rankings: "Nothing handed in:
  Pink – Bear". (A for the text)

### Team leader (team colour)

**Team**
- **G82** The leader answers once **while joining**, after scanning the code and before the phones connect: "Your team is set to hunted. Is that
  right?" with **Yes** and **No, we are hunters**. If the Game Master left it open: **We are hunted** or **We are hunters**. The phone tells
  the Game Master while joining. Who presses Cancel hasn't joined. (A for the texts)
  - **Change** on the Team screen gives the other kind, after a confirmation, until the start, also if the leader started early. Then the button is gone.
    If the confirmation was still open at the start, the app says: "The game has started. Hunted or hunters can't be changed any more". Who joins
    after the start can still answer once.
  - After a change, or if the connection broke just after joining, the phone offers **Tell the Game Master**, for when that phone is near. It may be skipped: nothing is blocked. It stays on the
    Team screen as a quieter button until it is done. (A)
  - A new leader is asked too, with the kind that was told last. A phone that still has tokens from hunters of this team isn't asked:
    those show that the team hunts. That also counts for a token that comes in while the question is open. (A)
  - A Game Master who leads a team isn't asked, because the choice was theirs. If it was left open, the Team screen asks. (A)
- **G49** The leader picks the role, and then shows the code for it: **Add hunters** in a hunters' team, **Add receiver** in a hunted team.
- **G50** There is no button to stop accepting players. Who doesn't show the code, accepts nobody.
- Hunted team: **Add cards**. Hold the carriers' cards against the phone one by one. (A)
- At the bottom is what is still missing: "You still need cards". It can't say whether the receiver has joined, because nothing goes back
  to the leader. (A)

**Hand out**, hunted team
- Large number: tokens handed out, or tokens left if there is a limit.
- **G51** Holding an empty card of the team against the phone loads a token, without a button.
- **G52** Before the start time: "The game starts at 20:30". At that time: **Start**, or **Wait** if there is a delay, and then **Start now**.
  Starting early asks for confirmation. (A for the exact buttons)

**Receive**, hunters' team
- Large number: tokens received.
- The phone receives **by itself**, without a button, so that hunters can hand in one after another (D8 of the next contract).
- After the end: **Hand in to the Game Master**. (A)

### Receiver (team colour)

- Large number: tokens received. "Hold a card against the phone."
- After the end: **Hand in to the Game Master**. (A)
- **G53** Receivers, and leaders of a hunters' team, broadcast their team's number over Bluetooth, for an external scoreboard. The
  screen says "Score is being sent", with a switch in the sheet. It doesn't say that a scoreboard receives it, because the
  phone can't know that. (A for the switch and text)

### Hunter (team colour)

- Large number: tokens I hold. "Hold a card against the phone."
- **G54** A hunter may take tokens from every other team. The message shows whose it was: "Token captured from Blue", with Blue's colour and
  animal in the panel. (A for the message)
- **Hand in to leader**, when there is something to hand in. After that the number is 0. The phone keeps a copy, see
  G74, and the sheet says "3 handed in". (A)
- **The hunter always starts handing in**, also when the leader is near. The leader's phone receives by itself.

### Settings

- **G68** Settings are about the app, not part of the game, so this screen steps out of the style of the game. It fills the whole screen,
  without tabs, strip or team colour, and uses the phone's own font, checkboxes, pull-downs and dialogs. A message from the game still
  appears over it.
- **G69** Whatever opens outside the app has an icon behind it that shows this: a square with an arrow going out.
- General: language and theme as pull-downs, sound as a checkbox (A). Then help (A) and about this app (A)
- Not in a game: **Create a game**
- In a game: **Scan a code** (G70), and **Leave the game**. The warning says how many tokens are not handed in, and how many cards must
  still be tapped again (A)
- **Help** has one or two sentences and a picture for each screen. (A; the pictures are still to do.) On Android it also says that the
  window of G78 comes, and to press OK.
  It explains what to do after a new leader.
- **G64** In a game, Settings also has **Online help** / **Online uitleg**, "Opens in your browser. Needs internet". It opens the web page of the game (G62)
  in the phone's browser. The address comes with the code that a player scans to join: from the Game Master to the leader, and from
  the leader to the team. Without an address it isn't there. After leaving the game it is forgotten.

## 9. Course of a game

| Moment | What happens |
|---|---|
| Before the start | The strip counts down. Hunters can already join and check cards |
| **Start** | At the fixed time. Only leaders of hunted teams have to press Start; the others see the time left |
| 10 minutes and 1 minute before the end | Warning: "Hand in your tokens" (A) |
| **End** | At the fixed time. A late start makes the game shorter; no phone needs an update |
| After the end | Capturing and loading stop. Handing in still works. Every phone says what is left to do (A) |

| Role | After the end (A) |
|---|---|
| Hunter with tokens | "Go to your leader. You still have 3 tokens" |
| Hunter without tokens | "Done. Go back to your leader" |
| Leader of hunters, receiver | "Hand in to the Game Master" |
| Leader of hunted | "Collect your cards", with how many there are |

A phone leaves the game by itself 5 minutes after the end, if everything is handed in (a receiver or a leader of hunters also hands in
"no tokens", so that the Game Master knows that the team is done), and otherwise only from the settings. (A)
Opening the app during a game goes straight back to it. (A)

- **G74** After a game is left, also by hand, the phone **keeps its tokens** until it joins another game, or until a day after the end.
  Leaders may still be walking to the Game Master, and one of their phones can break. The Join screen then shows, below the large button,
  "Your last game: 3 tokens", with a quieter button **Hand in again**. It goes to the same leader or Game Master as before. If the phone
  had several roles in that game, each has its own line. Scanning a
  code of the same game brings the tokens back, for a new leader. The key of the cards is deleted when the game is left, so no card can be
  read any more. (A for the form, and for leaving by hand)

### Countdown to the start

- **G91** Before the start, the **time left** is the large number on Hunt, Receive and Hand out, and on the Game screen of the Game Master. The
  number of tokens is always 0 then. Above it: "The game starts at 20:00". In the last 10 minutes a bar runs empty below it. (A)
- **G92** In the **last 10 seconds** the time is one number, in a ring that runs empty. Each number swells for a moment. The phone vibrates
  briefly at 3, 2 and 1, whichever screen of the app is open. (A)
- **G93** At 0 the team's animal jumps forward with "**Start!**", with one long vibration. The Game Master sees a star if that phone
  leads no team. After 2 seconds, or a tap, the normal screen is there. Cards already work from 0. (A)
  - For the leader of a hunted team it ends with "It is time to start" and the button **Start**, which swells twice: the leader has to
    press it. It comes where **Start now** was, under the thumb; **Wait** is above it. From any other
    screen the phone goes there by itself. If the leader started early, there is no countdown any more, only the message of the next line.
  - On another screen nothing jumps open. The strip counts down as always, and at 0 a message says "The game has started".
  - Who comes back to the app after the start, only gets that message.
- **G94** Every phone counts by its own clock, so phones next to each other can differ by some seconds. Whether that is a problem must be
  tried with several phones. (A)

## 10. Texts

The most important ones. The rest follows the same style: short, friendly, and always saying what to do.

| Situation | Kind | English | Nederlands |
|---|---|---|---|
| Captured | ✓ | Token captured from Blue | Token van Blauw gevangen |
| Delivered | ✓ | Token delivered | Token afgeleverd |
| Loaded | ✓ | Token loaded. Off you go! | Token geladen. Rennen maar! |
| Handed in | ✓ | 3 tokens handed in | 3 tokens ingeleverd |
| Joined | ✓ | You are a hunter | Je bent een jager |
| Card is empty | ! | This card is empty | Deze kaart is leeg |
| Moved too early | ! | Hold the card still and try again | Houd de kaart stil en probeer het opnieuw |
| Token half taken | ✕ | Hold the same card against the phone again! | Houd dezelfde kaart nog eens tegen de telefoon! |
| Already loaded | ! | This card already has a token | Deze kaart heeft al een token |
| Card of another team | ! | This card is not from your team | Deze kaart is niet van jouw team |
| Card of the own team, on Hunt | ! | This card is from your own team | Deze kaart is van je eigen team |
| Limit reached | ! | All tokens have been handed out | Alle tokens zijn uitgedeeld |
| Card with a wrong token | ✕ | This token is not valid | Dit token is niet geldig |
| Copied token | ✕ | This token was copied from another card. Take this card to the Game Master | Dit token is van een andere kaart gekopieerd. Breng deze kaart naar de spelleider |
| Copy cleared | ✓ | Card cleared. It was a copy | Kaart gewist. Het was een kopie |
| Preparing a copy | ! | This card is a copy. Choose Restore first | Deze kaart is een kopie. Kies eerst Herstel |
| Clearing a real token | Question | This card has a real token from Blue. Clear it anyway? | Deze kaart heeft een echt token van Blauw. Toch wissen? |
| Card of another game | ! | This card belongs to another game | Deze kaart is van een ander spel |
| Not a game card | ! | This is not a game card | Dit is geen spelkaart |
| Code too old, or a clock is wrong | ! | This code is too old, or the clock of one of the phones is wrong. Scan the new one | Deze code is te oud, of de klok van een van de telefoons staat verkeerd. Scan de nieuwe |
| New leader | ✓ | You have a new leader. You keep your tokens | Je hebt een nieuwe leider. Je houdt je tokens |
| Same leader | ! | This is already your leader | Dit is al je leider |
| Old leader | Question | This seems to be your old leader. Use this code anyway? | Dit lijkt je oude leider. Deze code toch gebruiken? |
| Handing in is refused | ✕ | This leader doesn't know you. Do you have a new leader? Scan the new code | Deze leider kent je niet. Heb je een nieuwe leider? Scan de nieuwe code |
| Replaced leader | ✕ | Another phone leads this team now | Een andere telefoon leidt dit team nu |
| Leader replaced, for the Game Master and the new leader | ! | Hunters scan the code of the new leader. Receivers don't have to do anything | Jagers scannen de code van de nieuwe leider. Ontvangers hoeven niets te doen |
| A code that was used, or refused | ✕ | This code was already used. Ask the Game Master for a new one | Deze code is al gebruikt. Vraag de spelleider om een nieuwe |
| The Game Master's phone refuses | ✕ | The Game Master's phone doesn't accept this. Go to the Game Master with this phone | De telefoon van de spelleider accepteert dit niet. Ga met deze telefoon naar de spelleider |
| Kind told | ✓ | The Game Master knows what kind of team you are | De spelleider weet wat voor team jullie zijn |
| Leader joins, kind is set | Question | Your team is set to hunted. Is that right? | Jullie team staat op gejaagd. Klopt dat? |
| Leader changed the kind | ! | Red changed it: this team is hunted | Rood heeft het gewijzigd: dit team wordt gejaagd |
| Before Android's window | – | Your phone asks if it may connect. Press OK | Je telefoon vraagt of hij mag koppelen. Druk op OK |
| Card used for something else | Question | This card was used for something else. Overwrite it? | Deze kaart is voor iets anders gebruikt. Overschrijven? |
| Cards that are lost | Question | Take 3 cards off the list? If one turns up, it can't be restored any more | 3 kaarten van de lijst halen? Als er een terugkomt, kan die niet meer worden hersteld |
| Close a team | Question | 1 phone has not finished. Close this team? What was received still counts | 1 telefoon is nog niet klaar. Dit team afsluiten? Wat ontvangen is, telt mee |
| Wrong code | ✕ | This is not a game code | Dit is geen spelcode |
| Not started | ! | The game hasn't started yet | Het spel is nog niet begonnen |
| Nobody answers | ! | No answer. Stand closer together and try again | Geen antwoord. Ga dichter bij elkaar staan en probeer het opnieuw |
| Bluetooth off | ! | Switch on Bluetooth | Zet bluetooth aan |
| NFC off | ! | Switch on NFC | Zet NFC aan |
| Start, large on the screen | – | Start! | Start! |
| Started, on another screen | ✓ | The game has started | Het spel is begonnen |
| Almost over | ! | 10 minutes left. Hand in your tokens | Nog 10 minuten. Lever je tokens in |
| Over | ✓ | The game is over | Het spel is afgelopen |

| Tab | English | Nederlands | Icon (A) |
|---|---|---|---|
| Join | Join | Meedoen | QR code |
| Check | Check | Bekijk | Magnifying glass |
| Hunt | Hunt | Jagen | Target |
| Receive | Receive | Ontvang | Tray with an arrow down |
| Hand out | Hand out | Uitdelen | Card with an arrow up |
| Team | Team | Team | Group |
| Game | Game | Spel | Stopwatch |
| Cards | Cards | Kaarten | Stack of cards with NFC waves |
| Teams | Teams | Teams | Paw print |
| Result | Result | Uitslag | Cup |

## 11. Not in this version

- The flag as an unmanned collector (on hold).
- The external scoreboard itself, and its radio. The app only broadcasts the number.
- Minimum distance or travel time.
- An overview of the live score on the Game Master's phone: there is no connection for that.
- Calling for help. A game needs other agreements for that.

## 12. The behavioural app

An app that looks and behaves as described, with nothing real behind it: no NFC, Bluetooth, camera or keys. It is meant to
judge the design, and to be filled with real functions later.

- **B1** Every screen, tab, message, colour, language and theme in this document, on a real Android phone.
- **B2** Everything from outside is pretended with a **Simulate** panel, clearly not part of the design: hold a card against the phone
  (token of a chosen team, empty, copied, of another game, used for something else, not a game card, moved too early), scan a code, a phone
  nearby answers, doesn't or refuses, Android's own window, NFC or
  Bluetooth off, low battery, and a phone that is set to remove animations.
- **B3** The time can be moved: to just before the start, the 10-minute warning, or the end.
- **B4** It can switch to any role and state at once, to judge screens separately.
- **B5** Everything that is pretended is behind one interface per function (cards, codes, contact between phones, storage, clock), so
  that the real functions of the demo can take its place without changing the screens.
- **B6** It installs next to the demo app, under another name.
- **B7** Texts are in language files from the start.

Version 3 was accepted for now on 31 December 2026. The design is final when the project owner has tried every role in both themes and both
languages, once in daylight and once in the dark, and has no more changes.

## 13. What this changes in the game

To settle in the [contract](../demo/CONTRACT.md) and protocol before real functions are filled in. It doesn't affect the
behavioural app. There is a [draft](../demo/next/CONTRACT.md) that settles these points. Its decisions are made, and its formats, rules and
card handling are built in Python, and the hunter's part for Android; Bluetooth and the rest of the apps are not.

- **One code for all hunters** holds the token file key, which the contract now says is never in a QR code. A photo of the code can
  be misused with a modified app, for as long as the keys of those cards are used.
- **The codes for joining also hold the web address** (G64), at most 48 characters. The app accepts only an `https` address, by the same
  rules as for the Game Master.
- **Hunters have no signed grant of their own**, because nothing goes back to the leader. The hunters' code must hold something that
  the leader and the Game Master can recognise.
- **Handing in to the leader** instead of the Master. The hunters' code holds the leader's public key.
- **The leader announces the team**, and the new player connects to the leader. In the demo it is the other way round.
- **Roles:** the collector becomes the receiver, or the leader. A team's own token counts as delivered, another team's as captured.
- **Seven teams.** A hunter's phone needs the public keys of all hunted teams, so the Game Master makes them when creating the game.
- **A new leader** must not give out numbers that the old one already used.
- **Prepared cards** belong to a key. A new key for each game means restoring and preparing all cards again.
