# Memory

Last audit: never

<!-- NOT loaded automatically: the first row of "Before You Start" in CLAUDE.md leads here. (The MEMORY.md that Claude Code
     loads by itself is another file, in ~/.claude/projects/.) Keep it an index of about 60 lines; details go in topic files.
     At the end of a session: promote from the gotcha log, retire what is stale, update Current State. -->

## Topic Files

| File | When to load | Key insight |
|------|-------------|-------------|
| `memory/gotcha-log.md` | Stuck or debugging | Problem-fix archive |

## Current State

*31 December 2026, branch `prototype`.*

- **Demo:** the whole chain ran on real hardware, on Linux with a Galaxy S23, and on a Mac with a Galaxy S9 and an iPhone XR. What is and isn't tested is in
  `prototype/demo/README.md`, under Results.
- **iPhone demo app** (`prototype/demo/ios`): works on a real iPhone XR, with both kinds of card (31 December).
- **GUI app:** design version 3 is built, and accepted for now by the project owner on 31 December 2026. Final after trying every role,
  both themes and languages, by day and in the dark (`prototype/gui/GUI-DESIGN.md`, section 12). Version 4 of the design adds G70 to G79 from
  the next contract. They are in the app since 31 December, and not judged yet (`prototype/gui/FEEDBACK.md`).
  Version 5 (G81 to G83, hunted or hunters) is in the app since 1 January 2027, and not judged either. Version 6 (G84 to G94, movements and the
  countdown) was accepted on that day on a Galaxy S23; only how its vibrations feel is not judged.
- **Next version of the contract and protocol:** draft of 31 December in `prototype/demo/next/`. The formats
  (`codes.py`, `exchange.py`) and the rules for handing in and counting (`rules.py`) are built and tested in Python, and so is
  everything with cards (`cards.py`), also on a real NTAG424 and NTAG215 (`next/tests/real_card.py`). The hunter's part
  is also built for Android (`next/android/`), tested against Python, and on the S9 with a real NTAG424 and NTAG215
  (no half taken token yet). The leader's part is in the same app (joining, codes, adding cards, loading), tested against Python, and on the S9 with a real NTAG215 and NTAG424.
  An S23 scanned its codes, took its tokens as receiver, and captured them as hunter of another team. Handing in is built in the same
  Java code, over Bluetooth from hunter to leader. The S23 handed in to the S9 (4 tokens); no broken connection to a leader, Cancel or several hunters tried on phones yet.
  A Mac can announce itself and receive (`next/trial/README.md`), so it is the Game Master over Bluetooth now: `next/mac_master.py`,
  tested with the app's code over a pretended connection. A whole game with the S9, S23 and four real cards gave the right result
  (the start of the next contract says what was not tried). A leader was replaced in a second game; a Huawei could not announce itself, so not receive, but could the next day, and a hunter handed in 2 tokens to it; why isn't proven (gotcha log).
  Since 1 January 2027 the Game Master chooses hunted or hunters per team and the leader can change it until the start (D4); codes have version 7. Phones can only hand in while the Mac is on **Receive tokens**. Not built: a phone as Game Master, and the rest of the apps.
  Not tried: a real NTAG213 or 216. Its decisions
  D1 to D8 are made (section 8 of the contract). The hunters' code holds the token file key, for fast joining, and handing in goes to the
  leader. Not solved: a Game Master's phone that breaks.

## Known gaps between the GUI app and the demo

Found on 31 December by comparing `Ports.java` and `Game.java` with the demo. Remove a line when it is solved.

- A scanned code (`Ports.Code`) has no start or end time, token limit, animals or keys. `Game.join` fills in its own times and animal.
- `Contact.handIn` passes only a number, not the tokens.
- "Add cards" only raises a counter: the card isn't given a team, and the same card counts twice.
- Preparing and restoring cards, issuing tokens and counting exist only in Python; the GUI design does them on a phone.

## Recently Promoted

<!-- "if [situation], then [what to do] — promoted from gotcha-log YYYY-MM-DD". Remove once it is in its destination. -->

## Key File Paths

- `prototype/keys/demo-master.json`: the Master's secrets on this computer (ignored by git). Each computer has its own.
- `prototype/demo/tests/examples.json`: worked examples that every new app must reproduce.
- `prototype/demo/tests/PhoneRunner.java`: runs the app's real card and message code on a computer, for the tests.

## Active Decisions

- The app is called **nfCTF** (NFC-Capture The Flag), decided on 31 December 2026: a framework for games in which smuggling tokens past
  hunters is a fundamental part. The demo and trial apps, package names and repository keep their names for now.
- Cards: NTAG424 DNA, with NTAG213, 215 and 216 as cheaper cards with less protection → `prototype/demo/CONTRACT.md`, section 7
- Lost and found is a web page, not a telephone number → `prototype/demo/CONTRACT.md`, section 9
- The iPhone version of the GUI app can be made, now that the design is accepted for now → `prototype/gui/FEEDBACK.md`
