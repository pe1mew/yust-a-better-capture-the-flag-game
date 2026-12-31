# Archive — first design round

Everything from the first design round, kept unchanged. [`../README.md`](../README.md) says where the design
is now, and which ideas from here are still open.

## Contents

| File | What it holds |
|---|---|
| [`scratchBook_NFC.md`](scratchBook_NFC.md) | Early notes: cloning cheap tags, single-use signed tokens, the decoy strategy and three levers against it |
| [`life-token-design.md`](life-token-design.md) | Token model for the flag game: token format, Path A (cheap tags + shared ledger), Path B (NTAG424, offline), binding, hardening, station reliability |
| [`game1-v1.md`](game1-v1.md) | Game 1 as first described, with the round-1 analysis: issues A1–G3 and solutions. Commit `e6efdb9` |
| [`game1-v2.md`](game1-v2.md) | Game 1 with the round-1 decisions and the round-2 analysis: issues N1–N9 and solutions. Never committed; recovered from git at the restart |
| [`game1-v3.md`](game1-v3.md) | Game 1 v3, the latest: roles, QR sign-up chain, BLE hand-in, NTAG424 token format, Master tally, decisions of rounds 1–2, open issues N7–N13. Was `design/game1.md`, commit `e2c44e0` |
| [`conversation-notes.md`](conversation-notes.md) | Knowledge from the conversation that never made it into the documents: CIA basics, ledger vs blockchain, readers, Android, card memory, QR forging, how the concept evolved |

The ACR1252U datasheets and API documentation stay in [`documentation/`](../../documentation/).

## Context and constraints from round 1

As they were then. The current design differs: seven teams, iPhones too, and cheaper NTAG21x cards again.

- Players are scouts; the game is played in a forest at twilight or in the dark.
- Every player has a smartphone (Android assumed).
- NFC cards carry the tokens. Started with cheap NTAG21x tags; game1 v3 chose NTAG424 DNA.
- Connectivity in the field is poor or absent.
- Hardware at hand: ACR122U reader; ACR1252U documentation collected.
- Design principle from game1: the app enforces token integrity; play rules are oral agreements
  between the teams.

## Reuse index

| Topic | Where |
|---|---|
| Single-use signed token, serial, verification steps | `life-token-design.md` §3 |
| Shared ledger, first-consume-wins (with communication) | `life-token-design.md` §4 Path A; `conversation-notes.md` §2 |
| Offline model with NTAG424 DNA (without communication) | `life-token-design.md` §4 Path B; `game1-v3.md` §4 |
| Binding a token to its card | `life-token-design.md` §5 |
| Hardening: TTL, rate limits, tag locking, clocks | `life-token-design.md` §6 |
| Stations as reliable tally and clock keepers | `life-token-design.md` §7 |
| Decoy strategy and the levers against it | `scratchBook_NFC.md` |
| Round-1 issues: roles, win condition, supply, cheating, identity, communication | `game1-v1.md` §2–§3 |
| Round-2 issues in detail: capture beats collect, distance checks, game end, offline budget, safe zones | `game1-v2.md` §3 |
| Roles and devices; game configuration and sign-up chain in QR codes | `game1-v3.md` §1 |
| NTAG424 keys, token, card operations, Master's final tally | `game1-v3.md` §4 |
| Open issues: card preparation, keys in the app, signed grants, data loss, tearing, BLE | `game1-v3.md` §3 |
| Readers, tools, Android support, QR forging | `conversation-notes.md` §3–§6 |
