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

- **Demo:** the whole chain ran on real hardware, on Linux with a Galaxy S23 and on a Mac with a Galaxy S9. What is and isn't tested is in
  `prototype/demo/README.md`, under Results.
- **Master on a Mac** (`mac_app.py`, `mac_ble.py`, `mac/Helper.swift`): written and tried on 31 December. Not committed at that moment;
  `git log -- prototype/demo/mac_app.py` tells whether it is now.
- **GUI app:** design version 3 is built. It waits for acceptance by the project owner: every role, both themes and languages, by day and
  in the dark (`prototype/gui/GUI-DESIGN.md`, section 12).
- **Next, not started:** a new version of the contract and protocol, so that the GUI app can use the demo's real functions. The shared join
  code for all hunters comes first, because it would put the token file key in a QR code, which the contract forbids.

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

- Cards: NTAG424 DNA, with NTAG213, 215 and 216 as cheaper cards with less protection → `prototype/demo/CONTRACT.md`, section 7
- Lost and found is a web page, not a telephone number → `prototype/demo/CONTRACT.md`, section 9
- The iPhone app comes after the GUI design is accepted → `prototype/gui/FEEDBACK.md`
