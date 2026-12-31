# Design

Design and architecture of the game.

**Status:** restarted on 2026-12-12 with a clean sheet. The first design round is kept in
[`archive/`](archive/README.md) as input; parts of it may be reused.

| Document | What it holds |
|---|---|
| [`game-design.md`](game-design.md) | The game from a functional point of view: concept, roles, flow, rules, scoring |
| [`architecture.md`](architecture.md) | How it is built: devices, communication, security, data |
| [`decisions.md`](decisions.md) | Decisions, including which archived parts are reused |
| [`archive/`](archive/README.md) | The first design round, kept unchanged |

## Conventions

- **Issue severity:** 🔴 breaks the game or can be exploited · 🟠 needs a decision · 🟢 minor.
- **Reusing an archived part:** copy it into the new document, adapt it there, and record it in
  `decisions.md` with a link to the source. The archive itself stays unchanged.
