#!/usr/bin/env python3
"""A game on a Mac to try the hunter's app with, for one phone. It prepares, loads and restores REAL cards.

This computer leads both teams: red (1) is hunted and blue (2) hunts. The window shows the hunters' code of blue, for the app CTF hunter. The
game starts now and lasts two hours. It is gone when the window closes, but the card key and what was on the cards are kept in
prototype/keys/next-test/, together with real_card.py: restore every card at the end.

For a game with phones as leaders, joining and handing in over Bluetooth, use mac_master.py.

usage: phone_game.py [--check]   --check: only shows whether the window works, without a card
"""
import json
import subprocess
import sys
import tempfile
import time
import tkinter as tk
from pathlib import Path
from tkinter import messagebox, ttk

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

from real_card import KEYS, cards, need_free, snapshot, t  # noqa: E402
from test_cards import LINK, c, core, ntag21x, rules, x  # noqa: E402
from ntag424 import CardError  # noqa: E402
from smartcard.Exceptions import SmartcardException  # noqa: E402

HOURS = 2


def join(master, folder, team):
    now = int(time.time())
    phone = t.Phone().scan(master.leader_code(team, now), now)
    plain, _, _ = phone.send(master, x.JoinRequest(phone.code.invite, phone.public), phone.code.master_key, now)
    return rules.Leader.join(folder / f"leader-{team}.json", x.read_joined(plain), phone.code.master_key)


class Window(tk.Tk):
    def __init__(self, folder, stock):
        super().__init__()
        self.title("CTF - game to try the app")
        self.stock, now = stock, int(time.time())
        self.master_game = rules.GameMaster.create(folder / "master.json", (1, 2, 3, 4), now, now + HOURS * 3600, link=LINK,
                                                   card_master_key=stock.key)
        self.red = cards.TeamCards(join(self.master_game, folder, 1))
        self.blue = join(self.master_game, folder, 2)
        subprocess.run(["swiftc", "-o", str(folder / "qr"), str(HERE / "qr.swift")], check=True)
        self.qr = subprocess.Popen([str(folder / "qr")], text=True, stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        ttk.Label(self, text="Hunters of blue: scan this code with CTF hunter", font=("", 16)).pack(pady=(12, 0))
        self.code = tk.Label(self, bg="white")
        self.code.pack(padx=12, pady=12)
        row = ttk.Frame(self)
        row.pack()
        for name, action in (("Make card ready", self.ready), ("Load a token", self.load), ("Look", self.look), ("Restore card", self.restore)):
            ttk.Button(row, text=name, command=lambda action=action: self.on_card(action)).pack(side="left", padx=4)
        self.text = tk.StringVar(value="Put a card on the reader and choose what to do.")
        ttk.Label(self, textvariable=self.text, wraplength=560, padding=12).pack()
        self.refresh()

    def refresh(self):
        """J4: a new code every 30 seconds."""
        self.after(30_000, self.refresh)
        self.shown = c.code_text(self.blue.player_code(c.HUNTER, int(time.time())))
        self.qr.stdin.write(self.shown + "\n")
        self.qr.stdin.flush()
        rows = self.qr.stdout.readline().split()
        self.modules = len(rows)
        image = tk.PhotoImage(master=self, width=len(rows) + 8, height=len(rows) + 8)
        image.put("white", to=(0, 0, len(rows) + 8, len(rows) + 8))
        for y, line in enumerate(rows):
            for column, dark in enumerate(line):
                if dark == "1":
                    image.put("black", to=(column + 4, y + 4))
        self.image = image.zoom(7)
        self.code.configure(image=self.image)

    def on_card(self, action):
        self.text.set("Reading ...")
        self.update_idletasks()
        card = None
        try:
            card = core.KeyCard(5)
            need_free(card, self.stock)
            text = action(card)
        except SystemExit as exc:  # from need_free
            text = str(exc)
        except (CardError, SmartcardException, rules.RuleError, OSError) as exc:
            text = f"Not done: {exc}"
        finally:
            if card:
                card.close()
        self.text.set(f"{time.strftime('%H:%M:%S')}  {text}")
        print(self.text.get(), flush=True)

    def prepare(self, card):
        if card.uid.hex() not in self.stock.store.state["cards"]:
            path = KEYS / "next-test" / f"before-{card.uid.hex()}.json"
            before = json.dumps(snapshot(card))
            if path.exists() and path.read_text() != before:
                path.rename(path.with_name(f"{path.stem}-until-{int(time.time())}.json"))  # never thrown away
            path.write_text(before)
        self.stock.prepare(card, LINK, self.master_game.team_keys())
        return f"The card is ready for the game. {self.look(card)}"

    def ready(self, card):
        self.prepare(card)
        self.red.add(card, int(time.time()))
        return f"This card is a card of red now. {self.look(card)}"

    def load(self, card):
        token = self.red.load(card, int(time.time()))
        return f"Token {int.from_bytes(token[3:6])} is on the card."

    def look(self, card):
        seen = cards.look(card)
        if seen is None:
            return "Not a game card."
        record, _ = cards._open(card, ntag21x.is_tag(card), self.master_game.token_file_key())
        return f"Team {seen.team}, public status {'carries a token' if seen.carries else 'empty'}. {self.describe(record, card.uid)}"

    def describe(self, record, uid):
        if not record:
            return "On the card: nothing."
        token = c.Token.read(record, self.master_game.team_keys())
        if token is None or token.uid != uid:
            return "On the card: SOMETHING THAT IS NOT A VALID TOKEN."
        leaders = self.master_game.state["teams"][str(token.team)]["leaders"]
        real = token.leader < len(leaders) and token.made_with(bytes.fromhex(leaders[token.leader]["join_key"]))
        return f"On the card: token {token.counter} of leader {token.leader + 1}, {'with the right mark' if real else 'WITH A WRONG MARK'}."

    def restore(self, card):
        try:
            self.stock.restore(card, self.master_game.team_keys())
        except cards.CardRefused as exc:
            if exc.reason not in (cards.REAL_TOKEN, cards.CHANGED) or not messagebox.askyesno(
                    "Restore card", f"{exc}. Put back what was on it before the game? What is on it now is lost."):
                raise
            self.stock.restore(card, self.master_game.team_keys(), confirmed=True)
        saved = KEYS / "next-test" / f"before-{card.uid.hex()}.json"
        same = snapshot(card) == json.loads(saved.read_text())
        return "Restored, exactly as it was." if same else "RESTORED, BUT NOT AS IT WAS BEFORE. Keep prototype/keys/next-test/."


def main():
    with tempfile.TemporaryDirectory() as folder:
        own = KEYS / "next-test"
        own.mkdir(mode=0o700, parents=True, exist_ok=True)
        path = own / "cards.json"
        window = Window(Path(folder), cards.CardStock(path) if path.exists() else cards.CardStock.create(path))
        if "--check" in sys.argv:
            window.update()
            print(f"the window works; the code has {window.modules} modules")
            return
        window.mainloop()


if __name__ == "__main__":
    main()
