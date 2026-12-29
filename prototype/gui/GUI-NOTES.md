# GUI notes

> **Superseded by [GUI-DESIGN.md](GUI-DESIGN.md).** Kept as a record of the input up to the first write-up.

Working notes for the phone app, as collected on 29 December 2026. **Collecting continues:** this is not the design
document. That follows when the input is complete, and after that an app that behaves as described, with nothing real
behind it, to try out and accept.

- **Decided** was said or chosen by the project owner.
- **Assumed** was proposed, and stands until someone objects.
- **Open** still needs an answer.

## 1. Look and language

### Decided

- **Languages:** Dutch and English at first. The app follows the phone's language, and the user can choose another one.
  More languages can be added with a new version of the app, after peer review.
- **Themes:** light for the day, with normal bright colours, and dark for the night. The dark theme must not light up the
  surroundings, and its colours must still be recognisable. The app follows the phone, and the user can override it.
- **Backgrounds** show what kind of screen it is:

| Screen | Background |
|---|---|
| General: start, settings, joining | Grey tints |
| Tasks of the Game Master | Yellow-red diagonal stripes |
| Anything of a team | One solid colour: the team colour, with a distinct icon for the task |

- **Messages** are a green (success), orange (warning) or red (error) panel with a **white edge**. The edge sets a
  message apart from the background, so these colours may be team colours too.
- **Team colours** are simple ones that young scouts remember: red, blue, green and orange are fine.
- **Up to 7 teams:** a group has 5 patrols on average, plus 2 spare.
- **No names.** The app never asks for one, and shows only role and team.

### Assumed

- If the phone's language is not available, the app uses English.
- A message always has a symbol and a word as well, and a team always has a large symbol and a name. Colour is never the
  only sign: some players are colour-blind, and dark shades look alike.
- Colours are handed out in this order: red, blue, green, orange, yellow, purple, pink. The last three were not discussed.
- Text on the stripes is on a solid panel.
- In the dark theme the white edge is a dimmed light grey. Starting the app, the camera and pop-ups are dark too. A QR
  code is the exception.
- Success disappears after a few seconds. Warnings and errors stay until the player acts.
- Vibration by default, sound as an option: sound gives a hunter away at night.

## 2. Start screen and settings

### Decided

- **Creating a game** is a deliberate action, behind the settings button at the top right.

### Assumed

- The start screen has **Join a game** (large) and **Check a card**.
- Settings has language, theme and, at the bottom, **Create a game**, which asks for confirmation. It is not available
  during a game.
- Someone who opens the app during a game goes straight back into it, and can leave it from there.

## 3. Roles and phones

### Decided

| | Hunted team | Hunters' team |
|---|---|---|
| **Team leader** | Hands out tokens: loads the cards | Receives tokens from the hunters |
| **Other phones** | One **receiver**, who takes delivered tokens off the cards | The **hunters** |
| **Without a phone** | Carriers, with a card | |

The **Game Master** creates the game, accepts the team leaders and counts at the end. There is no separate collector any
more: in a hunters' team that is the leader, and in a hunted team it is called the receiver.

### Assumed

- The receiver and the leader of a hunters' team hand in to the Game Master.
- In a hunted team, leader and receiver stand in different places.

## 4. Setting up a game

### Decided

1. The Game Master creates a key, sets the number of teams, and prepares the cards.
2. The Game Master is ready for team leaders, and from there the participants join like a tree.
3. When a leader is ready for the team, its members are close by. They can join only by scanning the QR code of **their
   own** leader.
4. The Game Master and the team leaders **announce themselves**, and the apps of participants show that. A phone that sees
   this can't start another game.
5. There is no button to stop accepting players: a leader who doesn't show the code accepts nobody.
6. The leader first picks the role, and then shows the code for it.
7. **Hunters join with one code for the whole team**, without feedback to the leader. It is fast, so children don't get
   impatient.

### Assumed

- The start screen says which teams are ready, for example "Red and Blue are ready for players".
- A leader announces the team only while the code is on the screen.
- The leader checks that everyone is in by looking: every phone has turned to the team colour.
- The hunters' code refreshes by itself about every half minute, and the app refuses an old one. That makes a photo of it
  useless after a while.
- The receiver joins the same fast way, with a code of their own. **Team leaders** join one by one, with confirmation: the
  Game Master must know which teams are in, and a leader gets the key to make tokens.
- The leader chooses "We are hunted" or "We are hunters" first, and then sees only what fits. Until the start, this and
  the members can still be changed.
- A second Game Master close by may start anyway, after a clear warning.
- If a game gets a new key, the app keeps the old one until all cards made with it are restored.

## 5. During the game

### Decided

- **Loading is automatic:** holding an empty card against the leader's phone loads a token, without a button.
- **Start:** at a fixed time, and a leader can start by hand if there is a delay.
- **End:** at a fixed time. A late start makes the game shorter, and no phone needs an update.
- **Scoreboard:** receivers and leaders of hunters' teams broadcast their team's number of tokens over Bluetooth, so that
  an external scoreboard next to them can show score and progress. Such a scoreboard can have a radio to pass the progress
  on over larger distances.

### Assumed

- Only the leader who hands out tokens has to wait for the start. The other phones show a countdown.
- Only cards of the leader's own team are loaded, and only between start and end.
- The scoreboard gets only the number, never a token. What it shows is provisional: the Game Master's count decides.
- Every screen shows team, role and time left, and one very large number:

| Role | Large number | Actions |
|---|---|---|
| Hunter | Tokens I hold | Hold a card against the phone; **Hand in to leader**; Check a card |
| Leader, hunters' team | Tokens received | **Receive tokens**, one hunter after another |
| Leader, hunted team | Tokens handed out, or left if there is a limit | Hold an empty card against the phone |
| Receiver | Tokens received | Hold a card against the phone |

- An iPhone needs a button to scan a card; Android reacts by itself.
- A phone can report something only when it is close to the other one. Handing in also passes on the battery level.
- The app is not a means to call for help. A game needs other agreements for that.

## 6. End of the game

Nothing here is decided yet. Proposed:

- An orange message 10 minutes before the end: hand in your tokens.
- At the end time, taking and loading stops. Handing in keeps working.
- After that every phone says what is left to do: hand in, go back to the leader, or collect the cards.
- The Game Master receives the tokens with a tick per team, then sees the result, and can restore the cards.

## 7. Open questions

1. One warning before the end, or several, for example at 30, 10 and 1 minute?
2. When may a phone leave the game? Proposed: by itself when everything is handed in, otherwise after a warning.
3. The result: only on the Game Master's phone, or on every phone?
4. Are cards prepared separately, long before the game, or while creating it?
5. How do several teams play together? May a hunter take tokens from every other team, or only from hunted ones? Can there
   be several of each at the same time?
6. Does every team get a name and symbol of its own, such as the patrol's animal?

## 8. What this changes elsewhere

The demo and its [contract](../demo/CONTRACT.md) don't work like this yet. To sort out when the design document is done:

- **One code for all hunters** puts the token file key in a QR code, and gives a phone no signed grant of its own. The
  contract now says that this key is never in a QR code.
- **Handing in to a leader:** the demo only hands in to the Master. The hunters' code would hold the leader's public key.
- **Who connects to whom:** in the demo the phone that joins announces itself. Here the leader does.
- **Roles:** the collector becomes the leader or the receiver. The score follows the team: a team's own token is delivered,
  another team's is captured.
- **Seven teams** instead of two. The token already has room for that.

The flag as an unmanned collector is on hold, and not part of these notes.
