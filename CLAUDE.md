---
stack: Python 3.11+ (Master, card tests), Java without libraries (two Android apps, minSdk 26), Swift (iPhone demo app, iOS 16+; Bluetooth helper on macOS)
status: Prototype
repo: github.com/pe1mew/yust-a-better-capture-the-flag-game
framework: agent-ready-projects v1.57.0
---

# A better capture-the-flag game

A capture-the-flag game for scouts, played outdoors and at night. Carriers bring tokens on NFC cards to their team's receiver; hunters
take tokens off those cards with a phone. The Game Master counts at the end. Everything works without internet.

There are two halves that are **not connected yet**: `prototype/demo` really works with cards and Bluetooth, but for two teams and with a
computer as Master. `prototype/gui` shows how the app should look and behave, for up to seven teams, with everything outside it pretended.

## Before You Start

| When | Read |
|------|------|
| Picking up where the last session left off | `memory/MEMORY.md` — **the index itself, not the topic files it lists**; those stay on demand. Nothing loads this file on its own. |
| Starting any session (framework drift) | Compare the `framework: agent-ready-projects vX.Y.Z` line in this file's header against https://github.com/ducroq/agent-ready-projects/blob/master/CHANGELOG.md (or local clone if present). If the project is behind the latest released version, briefly surface the drift to the user before starting work. `/update-drift`, or `templates/update-drift.md` <!-- placeholder --> pasted as a prompt, does this triage. Don't auto-update — adopting changes is the engineer's call. |
| Changing anything that reads or writes a card, a token, a key or a receipt | `prototype/demo/CONTRACT.md` — numbered rules (T, C, F, K, L) for what must hold, also when a card is pulled away |
| Changing joining, handing in, the QR code or Bluetooth | `prototype/demo/PROTOCOL.md` — byte formats, refusals and waiting times |
| Changing a screen, text, tab or the behaviour of the GUI app | `prototype/gui/GUI-DESIGN.md` — numbered rules (G, B); new feedback goes into `prototype/gui/FEEDBACK.md` first |
| Connecting the GUI app to the real card and Bluetooth code | `prototype/gui/GUI-DESIGN.md`, section 13 — what the contract and protocol must settle first |
| Building anything for more than two teams, the join codes, or a phone as Game Master | `prototype/demo/next/CONTRACT.md` and `prototype/demo/next/PROTOCOL.md` — drafts of the next version; formats, hand-in rules and card handling are built in Python, the hunter's and leader's parts also for Android, with Bluetooth, and the Game Master for a Mac; the rest of the apps is not; section 8 of the contract has the decisions |
| Setting up, running or demonstrating the Master or the demo app | `prototype/demo/README.md` — setup on Linux and Mac, demo steps, keys, what is and isn't tested on real hardware |
| Installing an app on a phone, reading its log, or preparing a store release | `documentation/RUNBOOK-ANDROID.md` or `documentation/RUNBOOK-IOS.md` — commands per app, common problems, and what is still to decide for the stores |
| Running a script on a real card, or judging what a card can do | `prototype/README.md` — which scripts write to the card, and the measured results |
| Deciding on game rules, roles or scoring | `design/README.md` — which document has which part of the design, and ideas that are still open. The rules are in `prototype/gui/GUI-DESIGN.md`; `design/archive/game1-v3.md` is older |
| Questioning why tokens, NTAG424 cards or signatures were chosen | `design/archive/life-token-design.md` — the attacks it must stop, and the alternatives |
| Stuck or debugging something weird | `memory/gotcha-log.md` — problem-fix archive; log a fix when found |
| **Before committing** | Diff-driven review, lenses chosen by what changed — `/review-changes` where your tool has skills, otherwise paste `templates/review-changes.md` <!-- placeholder --> as a prompt. This row is what fires it: nothing else prompts either party mid-flow. It reads this repo's `.claude/review-profile.md`, and stops without it. |
| A task is done, before clearing the context | `/savepoint`, or paste `templates/savepoint.md` <!-- placeholder -->. It reads this file's `## Savepoint` block and proposes one if absent. |
| Ending a session | `memory/gotcha-log.md` — review, promote patterns, retire stale entries. Then `/curate`, or paste `templates/curate.md` <!-- placeholder -->. |
| Periodic — monthly, after restructuring, and when cutting a release | `/audit-context` (structural health across the layers) and `/release` (bump classification, preconditions, changelog draft; stops before tagging), or paste `templates/audit-context.md` <!-- placeholder --> / `templates/release.md` <!-- placeholder --> |

## Hard Constraints

- **Lead with the point; no narrative.** Each entry is a fact or a rule in a line or two.
- **Never delete, overwrite or commit `prototype/keys/`.** Without that key file, onboarded cards can't be changed or restored.
- **Never commit card UIDs or card backups.** `prototype/backups/` and `prototype/inventory/` are ignored for that reason.
- **Ask before writing to a real card**, and never repeat a refused login: the card counts failures (C10). Read key versions first.
- **Save first, then change the card, then read back.** A token is stored as pending before the card is touched (C7, C8), so no broken
  connection can lose it or count it twice.
- **The Master counts each token once, and capture beats collect** (T5).
- **A changed format gets a new version number**, together with `CONTRACT.md`, `PROTOCOL.md` and new worked examples in
  `prototype/demo/tests/examples.json` (made by `make_examples.py`).
- **Python, Java and Swift must agree.** The Master and both demo apps each implement the card and message formats; change all three, and
  let `test_demo.py` check each app against the Master.
- **No Android imports in the GUI's `engine/` or in the demo classes that `test_demo.py` compiles, nor in those
  of `next/android/` that `test_hunter.py` and `test_leader.py` compile, and nothing iPhone-only in
  `ios/CTFDemo/Core/`**: the tests build them on a computer.
- **Every GUI text is in both `values/strings.xml` and `values-nl/strings.xml`**, never fixed in the code (G9).
- **The app needs no internet and never asks for a name** (G3, G4). Players are children.
- **Never claim that something works on real hardware unless it ran there.** The READMEs list what is tested on cards and phones, what only
  in simulation, and what not at all. Keep those lists true.
- **Never claim tests pass without running them, and don't change a test to make it pass.** If a test is wrong, say so.

## Architecture

```
design/                  map of the design, and the archive from before the prototype
documentation/           runbooks for Android and iPhone; manuals of the ACR1252U reader (PDF)
prototype/
  01_…07_*.py, ntag424.py   card tests on the reader; ntag424.py is also used by the demo
  demo/
    master_core.py          keys, cards, tokens, counting ─┐ shared by both Masters
    messages.py             joining and handing in         ─┘
    master_app.py + ble_link.py      window and Bluetooth on Linux (GTK, BlueZ)
    mac_app.py + mac_ble.py          window and Bluetooth on a Mac (Tk, mac/Helper.swift)
    android/                         the demo app: Capture (cards), Exchange (messages), MessageServer (Bluetooth)
    ios/                             the same app for iPhone: CTFDemo/Core (cards, messages) and CTFDemo/Phone (NFC, Bluetooth, screen)
    tests/                           Master and app code against each other, on simulated cards and connections
    next/                            the next version: drafts, formats and rules in Python with tests, and trial apps
  gui/
    android/…/engine/       behaviour without Android; Ports.java is the border with the outside world
    android/…/sim/          the pretended outside world; the demo's real functions should replace it
    artwork/                scripts that draw the animals, icons and app icon
```

The phone announces itself over Bluetooth LE and the Master connects to it. Messages are encrypted and signed by the apps, without pairing.

## Key Paths

| Path | What it is |
|------|-----------|
| `prototype/demo/master_core.py` | The Master's logic, without a window |
| `prototype/demo/messages.py` | Encrypted messages: join, hand-in, refusals |
| `prototype/demo/ntag21x.py` | Cheaper cards: NTAG213, 215, 216 |
| `prototype/demo/android/app/src/main/java/nl/pe1mew/ctfdemo/Capture.java` | Taking a token off a card |
| `prototype/demo/android/app/src/main/java/nl/pe1mew/ctfdemo/Exchange.java` | The phone's side of the messages |
| `prototype/demo/ios/CTFDemo/Core/` | The same card and message code for iPhone, also built on a Mac by the tests |
| `prototype/demo/next/codes.py`, `exchange.py` | Formats of the next version: codes, passes, tokens, messages |
| `prototype/demo/next/cards.py` | Cards of the next version: preparing, restoring, adding to a team, loading and taking tokens |
| `prototype/demo/next/android/` | The app of the next version, for hunters (`Player`, `Taker`, `HandIn`, `HunterActivity`) and leaders (`Leader`, `TeamCards`, `Visit`, `LeaderActivity`). `Receiver` and `Sender` are Bluetooth without the radio; `Visit` is what a leader does at the Game Master. Only `*Activity`, `Bluetooth*`, `Chooser` and `KeystoreIdentity` use Android |
| `prototype/demo/next/rules.py` | Rules of the next version: joining, handing in, counting, replacing a leader |
| `prototype/demo/next/mac_master.py` | The Game Master of the next version on a Mac: window, codes for leaders, counting. `mac_link.py` and `mac/Helper.swift` are its Bluetooth, `receiver.py` its side of the protocol |
| `prototype/demo/tests/test_demo.py` | Main test: cards and messages, with every connection cut |
| `prototype/demo/tests/test_mac.py` | The Mac's window and Bluetooth link |
| `prototype/gui/android/app/src/main/java/nl/pe1mew/ctfgui/engine/Game.java` | All behaviour of the GUI app |
| `prototype/gui/android/app/src/main/java/nl/pe1mew/ctfgui/engine/Ports.java` | Interfaces that the real functions must fill |
| `prototype/gui/android/tests/EngineTest.java` | Tests of the GUI's rules, by G-number |

## How to Work Here

There is no CI, so run the tests yourself. They need no reader, card or phone. Use Python 3.11 or newer with `pyscard` and `cryptography`,
and a JDK of 17 or newer; `$JDK` is its folder.

```bash
# Demo: the two parts can run at the same time
python3 prototype/demo/tests/test_demo.py "$JDK" cards
python3 prototype/demo/tests/test_demo.py "$JDK" bluetooth

# Formats and rules of the next version
python3 prototype/demo/next/tests/test_next.py
python3 prototype/demo/next/tests/test_rules.py
python3 prototype/demo/next/tests/test_cards.py    # or one kind at a time, such as NTAG424 or blank-NTAG213: they can run at the same time

# The hunter's app against the Python version; the parts (formats, NTAG424, NTAG213 ...) can run at the same time
python3 prototype/demo/next/tests/test_hunter.py "$JDK"

# The leader's part of that app, in the same way and with the same parts, and one more: link (handing in over a pretended connection)
python3 prototype/demo/next/tests/test_leader.py "$JDK"

# The Game Master on a Mac against that app, over a pretended connection. The parts (connection, visits, packets-23, packets-185, packets-517,
# helper, window) can run at the same time; window needs a screen
python3 prototype/demo/next/tests/test_master.py "$JDK"

# The Game Master of the next version on a Mac: leaders join and hand in over Bluetooth. Prepares and restores REAL cards. Ask first
python3 prototype/demo/next/mac_master.py

# A game on a Mac for one phone, as a hunter. Prepares, loads and restores REAL cards. Ask first
python3 prototype/demo/next/tests/phone_game.py

# Check a pile of REAL cards on the reader, one after another; only reads
python3 prototype/demo/next/tests/check_cards.py

# On a REAL card on the reader: writes to it and restores it. Ask first. Add --simulate NTAG424 to try the script itself
python3 prototype/demo/next/tests/real_card.py look    # only reads; then chain, cut, pull or restore

# Only on a Mac: the iPhone app's code, then the window and Bluetooth link
python3 prototype/demo/tests/test_demo.py swift cards
python3 prototype/demo/tests/test_demo.py swift bluetooth
python3 prototype/demo/tests/test_mac.py "$JDK"

# GUI behaviour
(cd prototype/gui/android && javac -d /tmp/engine app/src/main/java/nl/pe1mew/ctfgui/engine/*.java tests/EngineTest.java && java -cp /tmp/engine EngineTest)

# Build and install an app (JAVA_HOME and ANDROID_HOME set, phone connected)
(cd prototype/demo/android && ./gradlew installDebug)    # or prototype/gui/android

# Start the Master (reader connected)
python3 prototype/demo/master_app.py    # Linux
python3 prototype/demo/mac_app.py       # Mac
```

## Commit Conventions

One imperative sentence as the subject, without a prefix ("Give the GUI a calmer layout and one even tab bar"), then a short body in plain
English on what changed and why. A notable change also gets a line under `[Unreleased]` in `changelog.md`. The prototype is developed on the `prototype` branch and merged into `main` when the project owner asks.
