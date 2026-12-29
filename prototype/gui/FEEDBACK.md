# Feedback on the behavioural app

Collected while trying version 1 of the app (GUI design version 2). Nothing here is built yet. When collecting is done, it goes
into [GUI-DESIGN.md](GUI-DESIGN.md) and the app in one go.

## 1. Hunting mode

*29 December 2026. Agreed.*

Wish: capture tokens when a card is held against a phone that is off or locked. That is not possible: a card gets its
power from the phone, and phones stop reading cards when the screen is off. (From general knowledge; a locked Galaxy S23 with its
screen on was not tested.)

Instead, a mode in which the app stays open but only *looks* switched off:

- For the **hunter**, the **receiver**, and the **leader who hands out tokens**. It is switched on from their own screen: Hunt, Receive or
  Hand out. So the rule holds that only the active screen changes a card (G33 to G35).
- The screen is almost black, with only a very dim number and the time left.
- Touching it does nothing, so that nothing goes wrong in a pocket. Holding for a second brings the normal screen back.
- A card that is held against the phone is handled as on that screen. The answer is a **vibration** only: one long for success, two
  short for anything else. Nothing lights up.
- Proposed: if the power button switches the screen off, the phone vibrates as a warning, because nothing is captured then.

To keep in mind:

- The screen stays on, which costs battery. Advise a full battery or a power bank for a whole evening.
- An iPhone needs a tap before every card, because of Apple's own scan window. The mode helps less there.

To decide: what happens when a card is only *half* taken? With two short vibrations the player can't tell that the same card must
come back. Proposed: a different vibration, three long ones, until that card is back.

## 2. Artwork

*29 December 2026. After the behaviour is accepted.*

The animals (the phone's own emoji), icons, font and app icon are placeholders. Emoji differ per phone and are too bright in the
dark theme. Later: an own set of 12 animals and icons in one style, a font, a name and an app icon. First two or three styles as
examples to choose from.

## 3. Copied cards

*29 December 2026. Agreed.*

A copied NTAG215 can't be prepared or loaded until it is cleared. **Only the Game Master can clear it**, with Restore on the Cards
screen; it needs no function of its own. Clearing removes a token, so other roles can't do it, and a copy may mean cheating, which
is for the Game Master to deal with.

| Who | What happens | English | Nederlands |
|---|---|---|---|
| Hunter, receiver: on Hunt or Receive | ✕, nothing is taken | This token was copied from another card. Take this card to the Game Master | Dit token is van een andere kaart gekopieerd. Breng deze kaart naar de spelleider |
| Leader: on Hand out | ✕, nothing is loaded | The same | Hetzelfde |
| Game Master: on Check | Shown large | This card is a copy | Deze kaart is een kopie |
| Game Master: Cards, Restore | ✓, cleared | Card cleared. It was a copy | Kaart gewist. Het was een kopie |
| Anyone: an NTAG424 with keys of another game | !, can't be cleared by anyone here | This card belongs to another game | Deze kaart is van een ander spel |

- **The Game Master can do this during the game too**, not only before and after it.
- After clearing, the card is prepared again like any other. It then belongs to no team, so the leader adds it again with Add cards.
- Proposed, to prevent mistakes during the game:
  - A copy is cleared without asking. A card with a **real** token asks first: "This card has a real token from Blue. Clear it anyway?" /
    "Deze kaart heeft een echt token van Blauw. Toch wissen?"
  - During the game, Restore goes back to Prepare after one card. Before and after the game it stays on, for a whole stack.
- This replaces "This token is not valid" for copies only. That message stays for a token with a wrong signature.
- A copy can only be recognised while it carries a token, because the token names the card it was made for. A copied empty card looks
  like any other, and does no harm.
- To decide: what others than the Game Master see on Check. Their phone can recognise a copy only after joining, if it reads the token
  itself and not just the public status. Proposed: the same message as on Hunt.
- The Simulate panel needs a card "copied token".

## 4. Lost and found

*29 December 2026. Agreed; the contents are specified in section 9 of the [contract](../demo/CONTRACT.md).*

A card can carry a link or telephone number for whoever finds it. In the app:

- Proposed: the Game Master enters it once in the Game screen, under "Lost and found" / "Gevonden voorwerpen": a web address or nothing.
  The web page is the choice for now; a telephone number can be added later. The app shows how many characters are left, and remembers it for the next game.
- It is written on every card that is prepared after that. Cards that were prepared earlier keep what they had.
- Next to the field: "Everyone who holds a card can read this" / "Iedereen die een kaart vasthoudt, kan dit lezen".
- Check shows it too, small, under the status, so that the Game Master can see whether it is right. (Proposed.)
