# Design

Where each part of the design is, and what is still worth using from the first design round.

On another computer the design was restarted with a clean sheet on 12 December 2026. The prototype went on in the meantime and answers what
that sheet asked. So the prototype's documents are the design now, and the first round is in the [archive](archive/README.md).

## Where the design is

| Subject | Document |
|---|---|
| Roles, course of a game, rules, scoring and screens | [GUI-DESIGN.md](../prototype/gui/GUI-DESIGN.md) |
| Cards, tokens and keys: what must always hold | [CONTRACT.md](../prototype/demo/CONTRACT.md), and the [next version](../prototype/demo/next/CONTRACT.md) for seven teams |
| Joining, handing in and Bluetooth | [PROTOCOL.md](../prototype/demo/PROTOCOL.md), and the [next version](../prototype/demo/next/PROTOCOL.md) |
| Decisions, and what isn't solved | [Next contract](../prototype/demo/next/CONTRACT.md), sections 8 and 9 |
| What cards can do, measured | [prototype/README.md](../prototype/README.md) |
| Game rules and decisions of the first round | [archive/game1-v3.md](archive/game1-v3.md), section 2. Where it differs from the documents above, those are newer |
| Which cheating the tokens must stop, and why this way | [archive/life-token-design.md](archive/life-token-design.md) |

## Ideas from the first round that are not in the design

None of these is decided. They come from the [conversation notes](archive/conversation-notes.md) and [game 1](archive/game1-v3.md).

| Idea | What it could help with |
|---|---|
| **Check code:** after scanning, both screens show the same few digits or words, and the players compare them out loud (notes, section 6) | Someone who shows a false code of a game or team |
| **Copies that are merged:** each phone keeps a set of tokens, and two sets are simply added together (notes, section 2) | The phone of a leader or Game Master that breaks (next contract, section 9). Each token already counts once, so a copy does no harm |
| **Minimum travel time or distance** between issuing and receiving (game 1, N3) | A leader and receiver who stand next to each other. The GUI design has it on its list for later |
| **A cheap station:** ESP32 with a PN532 reader module (notes, section 3) | The flag as an unmanned receiver, which is on hold in the GUI design. The parts and price were not checked |

Considered and not chosen: joining with two scans, so that a photo of a code is useless. All hunters scan one code, because joining must be
fast (next contract, D1).

## The archive

It stays as it was. To reuse something, copy it into the document where that subject is now, and adapt it there.
