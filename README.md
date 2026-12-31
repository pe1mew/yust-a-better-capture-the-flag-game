# A better capture-the-flag game

A capture-the-flag game for scouts, played outdoors and at night. Carriers bring tokens on NFC cards to their team's receiver; hunters take
tokens off those cards with a phone. The Game Master counts at the end. A token can't be forged, and a copy doesn't count twice. Everything
works without internet, and the app never asks for a name.

The app is called **nfCTF**, short for NFC-Capture The Flag. It is a framework for capture-the-flag games, and games derived from them, in
which smuggling tokens past the hunters is a fundamental part.

## Status (31 December 2026)

**This is a prototype. It can't be played yet**, and there is no app to install from a store. It has two halves that are not connected:

- **The demo** (`prototype/demo`) really works with cards and Bluetooth, but only for two teams and with a computer as Game Master. It ran
  on Linux and on a Mac, with two Android phones and an iPhone. The [demo README](prototype/demo/README.md) lists what is tested on real
  hardware, what only in simulation, and what not at all.
- **The GUI app** (`prototype/gui`) shows how the game should look and behave, for up to seven teams. Everything outside it is pretended. The
  design is accepted for now.

The next version of the formats, for seven teams and a phone as Game Master, is [drafted](prototype/demo/next/CONTRACT.md). Its
formats and rules are built in Python and tested. There is an Android app for hunters and leaders, and a Game Master for a Mac.
With those, a whole game ran on two phones and four real cards.

The [changelog](changelog.md) lists what changed and when.

## What you need for the demo

- An ACS ACR1252U card reader, on Linux or a Mac.
- NTAG424 DNA cards, or NTAG213, 215 or 216 tags, which are cheaper and less protected.
- An Android phone or an iPhone with NFC and Bluetooth.

The [demo README](prototype/demo/README.md) has the setup and the steps.

**Keep the folder `prototype/keys/`.** Preparing a card replaces its keys. Without that folder, the card can't be changed or restored.

## Repository structure

```
design/                 where each part of the design is, and the archive of the first design round
documentation/          runbooks for Android and iPhone, and manuals of the card reader by its maker
prototype/              card tests on the reader
  demo/                 the Master, the Android app, the iPhone app and their tests
    next/               draft of the next contract and protocol, its rules and card handling in Python, and two trial apps
  gui/                  the GUI design, its app and the artwork
memory/                 working memory for AI coding agents
CLAUDE.md               orientation file for AI coding agents
```

Development happens on the branch `prototype`, which is merged into `main` now and then.

## The documents

| Document | Read it when |
|---|---|
| [design/README.md](design/README.md) | You want to know where a part of the design is, or which ideas are still open |
| [design/archive/life-token-design.md](design/archive/life-token-design.md) | You want to know which cheating the tokens must stop, and why this way |
| [prototype/README.md](prototype/README.md) | You want to know what the cards can do, or run a script on a card |
| [prototype/demo/README.md](prototype/demo/README.md) | You set up or show the demo |
| [prototype/demo/CONTRACT.md](prototype/demo/CONTRACT.md) | You work on anything that reads or writes a card or token |
| [prototype/demo/PROTOCOL.md](prototype/demo/PROTOCOL.md) | You work on joining, handing in, the QR code or Bluetooth |
| [prototype/gui/GUI-DESIGN.md](prototype/gui/GUI-DESIGN.md) | You want to know the game rules, roles and scoring, or change a screen or text |

The documents in `design/archive/` are from before the prototype. Where they differ from the others, the others are newer.

## Contributing

See [contributing.md](contributing.md) and the [Code of Conduct](code_of_conduct.md).

## License

See [license.md](license.md) for details.

The code in this repository is licensed under the Apache License 2.0 (see [LICENSE](LICENSE) and [NOTICE](NOTICE)), and the app's artwork
(animals, icons and app icon) under CC BY-SA 4.0. The documentation and other non-code content are licensed under a Creative Commons
Attribution-NonCommercial 4.0 International License (http://creativecommons.org/licenses/by-nc/4.0/) by Remko Welling, PE1MEW
(https://github.com/pe1mew). The font and the manuals of the card reader belong to others.

<a rel="license" href="http://creativecommons.org/licenses/by-nc/4.0/"><img alt="Creative Commons License" style="border-width:0" src="https://i.creativecommons.org/l/by-nc/4.0/88x31.png" /></a>

Android is a trademark of Google LLC. Apple, iPhone and Mac are trademarks of Apple Inc. NTAG is a trademark of NXP B.V.

## Disclaimer

This project is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
