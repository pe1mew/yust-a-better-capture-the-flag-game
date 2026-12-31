# Contributing Guidelines

Thank you for considering contributing to this capture-the-flag game. It is a prototype: the card and Bluetooth technique works, the app's
screens are designed and accepted for now, and the two are not connected yet.

## What to contribute, and where

| You want to | Do this |
|---|---|
| Question a game rule or role | Open an issue. Quote the rule number or section of [GUI-DESIGN.md](prototype/gui/GUI-DESIGN.md). [design/README.md](design/README.md) says where other subjects are. |
| Give feedback on the app's screens or texts | Open an issue. Quote the rule number (`G…`, `B…`) of [GUI-DESIGN.md](prototype/gui/GUI-DESIGN.md) if there is one. |
| Report a weakness in the cards, tokens or messages | Open an issue. Quote the rule number of [CONTRACT.md](prototype/demo/CONTRACT.md) or the section of [PROTOCOL.md](prototype/demo/PROTOCOL.md). |
| Try the demo on another phone, card or computer | Follow the [demo README](prototype/demo/README.md) and report what you used and what happened. |
| Change code | Open an issue first, so that nobody does the same work twice. |

Discussion in English or Dutch is welcome; the documents are in English, and the app is in both.

**Never put these in an issue or a commit:** names or photos of players, who are children; the unique numbers (UIDs) of cards; and anything
from `prototype/keys/`, `prototype/backups/` or `prototype/inventory/`.

## Getting started

1. **Fork the repository**: click "Fork" on the repository's page.
2. **Clone your fork** and go to the branch with the prototype:
   ```sh
   git clone https://github.com/<your-user>/yust-a-better-capture-the-flag-game.git
   cd yust-a-better-capture-the-flag-game
   git checkout prototype
   ```
3. **Create a branch** with a descriptive name:
   ```sh
   git checkout -b your-topic
   ```

## Making changes

- **Cards, tokens and messages:** a changed format gets a new version number, together with `CONTRACT.md`, `PROTOCOL.md` and the worked
  examples in `prototype/demo/tests/examples.json`. The Master (Python), the Android app (Java) and the iPhone app (Swift) must agree.
- **Real cards:** a script that writes to a card can lock it for good. Read the [prototype README](prototype/README.md) first, and keep
  `prototype/keys/`: without it, prepared cards can't be restored.
- **Screens:** every text is in English and in Dutch. The app needs no internet and never asks for a name.
- **Tests:** there is no CI, so run the tests yourself. They need no reader, card or phone; the commands are in [CLAUDE.md](CLAUDE.md),
  under *How to Work Here*. Say in the pull request which you ran.
- **Real hardware:** write that something works on a card or phone only if it ran there, and name the card and phone.
- Add a line under `[Unreleased]` in [changelog.md](changelog.md).

## Commit messages

One imperative sentence as the subject, without a prefix, for example `Give the GUI a calmer layout and one even tab bar`. Then a short
body in plain English on what changed and why. Keep commits focused.

## Submitting a pull request

1. **Push to your fork**:
   ```sh
   git push origin your-topic
   ```
2. **Open a pull request** against `prototype` with a clear description: which rules or sections change, and why.

## Review process

- Pull requests are reviewed by the maintainer.
- Be open to feedback and make the requested changes.
- Keep your branch up to date with `prototype` before merging.

## Licence of your contribution

What you contribute gets the licence that [license.md](license.md) gives to that kind of material.

## Working with AI coding agents

`CLAUDE.md` in the repository root is the orientation file for AI coding agents and follows the
[agent-ready-projects](https://github.com/ducroq/agent-ready-projects) layout. Agents log problems in `memory/gotcha-log.md` and keep
`memory/MEMORY.md` as an index. These files are committed and shared; review changes to them like any other.

## Community standards

- Follow the [Code of Conduct](code_of_conduct.md).
- Be respectful and collaborative.
