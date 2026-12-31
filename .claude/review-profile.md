# Review Profile

Read by `review-changes` Step 1. This is this repo's half of that skill; the skill stops without it.

## Risk tiers

| Tier | File patterns | Depth |
|------|-------------|-------|
| **HIGH** | `prototype/demo/CONTRACT.md`, `prototype/demo/PROTOCOL.md`, `prototype/demo/*.py`, `prototype/demo/next/*.py`, `prototype/demo/next/*.md`, `prototype/ntag424.py`, `prototype/06_replace_keys.py`, `prototype/demo/android/app/src/main/**`, `prototype/demo/ios/**`, `prototype/demo/tests/examples.json`, `prototype/demo/tests/make_examples.py`, `**/.gitignore`, `.claude/review-profile.md` | Full battery (3-4 lenses) |
| **MEDIUM** | `CLAUDE.md`, `design/**`, `prototype/*.py`, `prototype/**/README.md`, `prototype/demo/mac/**`, `prototype/demo/tests/**`, `prototype/gui/GUI-DESIGN.md`, `prototype/gui/android/**` | Two lenses (adversarial + doc-accuracy) |
| **LOW** | `memory/**`, `documentation/**`, `prototype/gui/artwork/**`, `prototype/gui/FEEDBACK.md`, `prototype/gui/GUI-NOTES.md` | One lens (adversarial) |

`**` crosses directory levels. The most specific matching pattern wins; otherwise the highest tier.

HIGH is what can lock a real card for good, lose or double-count a token, leak a key, or break agreement between the Master and the apps.

## Guarantee surfaces

- `prototype/demo/CONTRACT.md`: rules T1–T10, C1–C12, F1–F5, K1–K6 and L1–L6 keep their meaning; a changed table gets a new version.
- `prototype/demo/PROTOCOL.md`: an app built from it works with the Master. It matches the code and `examples.json`.
- `prototype/demo/master_core.py`: no number is issued twice, each token counts once, and an interrupted onboarding or restore can be
  repeated until it succeeds. Nothing on a card depends on unsaved data.
- `prototype/demo/messages.py`: nothing is accepted without a valid grant and signature, and results are saved before the phone hears them.
- `prototype/demo/ntag21x.py`: writes only pages 4 to 39, and never the marker of a tag with a token except to empty it.
- `prototype/06_replace_keys.py`: a card can always be restored after an interruption; it holds `KeyCard`, which the Master uses.
- `prototype/demo/android/app/src/main/java/nl/pe1mew/ctfdemo/Capture.java`: the token is saved as pending before the card is emptied.
- `**/.gitignore`: keys, card backups and inventories stay out of git.

## Test baseline

Python 3.11 or newer with `pyscard` and `cryptography`; the Python 3.9 of macOS gives false failures. `$JDK` is the folder of a JDK of 17
or newer.

```bash
python3 prototype/demo/tests/test_demo.py "$JDK" cards
python3 prototype/demo/tests/test_demo.py "$JDK" bluetooth
python3 prototype/demo/next/tests/test_next.py
python3 prototype/demo/next/tests/test_rules.py
python3 prototype/demo/tests/test_mac.py "$JDK"    # only on a Mac
python3 prototype/demo/tests/test_demo.py swift cards        # only on a Mac
python3 prototype/demo/tests/test_demo.py swift bluetooth    # only on a Mac
(cd prototype/gui/android && javac -d /tmp/engine app/src/main/java/nl/pe1mew/ctfgui/engine/*.java tests/EngineTest.java && java -cp /tmp/engine EngineTest)
```

## Always-full-depth carve-outs (project additions)

- Any change to the order of saving, writing and reading back a card: a swap of two lines can lose a token.
- `prototype/demo/tests/sim_card.py`: a simulated card that is too kind hides real failures.

## Project lenses

- `two-implementations` — fires on: `prototype/demo/*.py`, `prototype/demo/android/app/src/main/**`, `prototype/demo/ios/**`, `prototype/demo/PROTOCOL.md`
  *The card and message formats exist three times: in Python, Java and Swift. For each changed format, length, constant, status or waiting time, find
  the other implementations and the row in PROTOCOL.md or CONTRACT.md. Report MISMATCH with both places, or MATCH with what you compared.*
- `both-languages` — fires on: `prototype/gui/android/app/src/main/**`
  *Every text is in values/strings.xml and values-nl/strings.xml with the same placeholders, and none is fixed in the code. Report the
  names that are missing or differ.*

## Project additions to the shipped lens prompts

- **adversarial**: pull the card away, or break the Bluetooth connection, before and after every changed step. Is a token lost, counted twice
  or a card left that can't be restored? Would a modified app or a photographed QR code gain anything?
- **doc-accuracy**: check claims about real hardware. A README may only say that something works on a card or phone if it ran there.
