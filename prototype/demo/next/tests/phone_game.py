#!/usr/bin/env python3
"""A game on a Mac to try the Android app of the next version with. It prepares, loads and restores REAL cards.

The hunted team is red (1) and the hunters are blue (2). The game starts now and lasts two hours. It is gone when the window closes, but the
card key and what was on the cards are kept in prototype/keys/next-test/, together with real_card.py: restore every card at the end.

Without "leader", the window shows the code of a hunters' leader, for the app CTF hunter. With "leader", it shows the code for the leader
of red, for the app CTF leader: that phone adds the cards and loads them. The app has no Bluetooth yet, so its message and the answer
go over the USB cable, with adb. After that the window shows the code of blue, whose leader is this computer: a second phone scans it
with CTF hunter, and takes the tokens that the first one loaded. Both phones may be connected at the same time.

With "handin", a phone leads the hunters, and this computer leads red: it makes cards of red ready and loads them. A second phone scans the
hunters' code on the first phone, takes the tokens, and hands them in to the first phone over Bluetooth.

usage: phone_game.py [leader | handin] [--check]   --check: only shows whether the window works, without a card
"""
import json
import os
import shutil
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
SHARED = "/sdcard/Android/data/nl.pe1mew.ctfnext/files/"  # where the app puts its message, and looks for the answer


class Cable:
    """The phones at the other end of the USB cables. Stands in for Bluetooth."""

    def __init__(self):
        self.adb = shutil.which("adb") or f"{os.environ.get('ANDROID_HOME', Path.home() / 'Library/Android/sdk')}/platform-tools/adb"
        self.last = {}  # the last message of every phone
        self.phone = None  # the one that sent the last message

    def _run(self, *words, phone=None):
        return subprocess.run([self.adb, *(("-s", phone) if phone else ()), *words], capture_output=True, timeout=10)

    def phones(self):
        lines = [line.split() for line in self._run("devices").stdout.decode().splitlines()[1:]]
        return [words[0] for words in lines if words[1:] == ["device"]]

    def message(self):
        """A message that we didn't have yet, or nothing."""
        try:
            for phone in self.phones():
                read = self._run("exec-out", f"cat {SHARED}join-question.bin 2>/dev/null", phone=phone)
                if not read.returncode and read.stdout and read.stdout != self.last.get(phone):
                    self.phone, self.last[phone] = phone, read.stdout
                    return read.stdout
        except (OSError, subprocess.TimeoutExpired):
            pass
        return b""

    def answer(self, data):
        """The name changes last, so that the app never sees half an answer."""
        with tempfile.NamedTemporaryFile() as file:
            file.write(data)
            file.flush()
            for words in (("push", file.name, f"{SHARED}join-answer.tmp"), ("shell", f"mv {SHARED}join-answer.tmp {SHARED}join-answer.bin")):
                if self._run(*words, phone=self.phone).returncode:
                    raise OSError("the answer could not be sent to the phone")


def join(master, folder, team):
    now = int(time.time())
    phone = t.Phone().scan(master.leader_code(team, now), now)
    plain, _, _ = phone.send(master, x.JoinRequest(phone.code.invite, phone.public), phone.code.master_key, now)
    return rules.Leader.join(folder / f"leader-{team}.json", x.read_joined(plain), phone.code.master_key)


class Window(tk.Tk):
    def __init__(self, folder, stock, phone_team=None):
        super().__init__()
        self.title("CTF - game to try the app")
        self.stock, self.phone_team, now = stock, phone_team, int(time.time())
        self.master_game = rules.GameMaster.create(folder / "master.json", (1, 2, 3, 4), now, now + HOURS * 3600, link=LINK,
                                                   card_master_key=stock.key)
        self.red = None if phone_team == 1 else cards.TeamCards(join(self.master_game, folder, 1))
        self.blue = None if phone_team == 2 else join(self.master_game, folder, 2)
        if self.blue:
            self.hunter = cards.Taker.for_player(rules.Player.join(folder / "hunter.json", self.blue.player_code(c.HUNTER, now)))
        subprocess.run(["swiftc", "-o", str(folder / "qr"), str(HERE / "qr.swift")], check=True)
        self.qr = subprocess.Popen([str(folder / "qr")], text=True, stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        self.who = tk.StringVar()
        ttk.Label(self, textvariable=self.who, font=("", 16)).pack(pady=(12, 0))
        self.code = tk.Label(self, bg="white")
        self.code.pack(padx=12, pady=12)
        row = ttk.Frame(self)
        row.pack()
        for name, action in (("Prepare card", self.prepare), ("Look", self.look), ("Take the token", self.take),
                             ("Restore card", self.restore), ("Replace leader", None)) if phone_team == 1 else (
                ("Make card ready", self.ready), ("Load a token", self.load), ("Look", self.look), ("Restore card", self.restore),
                *((("Replace leader", None),) if phone_team else ())):
            ttk.Button(row, text=name, command=lambda action=action: self.on_card(action) if action else self.replace_leader()).pack(side="left", padx=4)
        self.text = tk.StringVar(value="Put a card on the reader and choose what to do.")
        ttk.Label(self, textvariable=self.text, wraplength=560, padding=12).pack()
        self.timer = None
        self.refresh()
        if phone_team:
            self.cable = Cable()
            self.listen()

    def listen(self):
        """Answers the phone, as the Game Master will do over Bluetooth."""
        message = self.cable.message()
        if message:
            joiner = x.Joiner()
            reply = self.master_game.receive(message, int(time.time()))
            try:
                self.cable.answer([joiner.add(part) for part in reply.parts][-1])
                self.text.set("The phone could not join. Scan the code again." if self.leader_code() else
                              "The phone leads red now. Prepare cards here, and add and load them with the phone. A second phone can "
                              "scan the code above, and take the tokens." if self.phone_team == 1 else
                              "The phone leads blue now. Make cards ready here, and load a token on each. On the phone, press Code for "
                              "hunters, and scan that with CTF hunter on the second phone.")
            except (OSError, subprocess.TimeoutExpired, x.MessageError) as exc:
                self.text.set(f"The phone could not join: {exc}")
            print(self.text.get(), flush=True)
            self.refresh()
        self.after(500, self.listen)

    def replace_leader(self):
        """G47. Also when the phone did not get the answer."""
        self.master_game.replace_leader(self.phone_team, int(time.time()))
        self.text.set(f"{self.team_name()} needs a new leader. Leave the old game on the phone first, and scan the code.")
        self.refresh()

    def team_name(self):
        return {1: "Red", 2: "Blue"}[self.phone_team]

    def leader_code(self):
        """The code for the phone that must lead. None if it does already, or if this computer leads both teams."""
        try:
            return self.master_game.leader_code(self.phone_team, int(time.time())) if self.phone_team else None
        except rules.RuleError:
            return None

    def refresh(self):
        """J4: a new code every 30 seconds. First for the leader, if that must be a phone, and then for the hunters of blue."""
        if self.timer:
            self.after_cancel(self.timer)
        self.timer = self.after(30_000, self.refresh)
        code = self.leader_code()
        if not code and not self.blue:
            self.who.set("Hunters of blue: scan the code on the leader's phone")
            self.code.configure(image="")
            return
        self.who.set(f"Leader of {self.team_name().lower()}: scan this code with CTF leader" if code else
                     "Hunters of blue: scan this code with CTF hunter")
        code = code or self.blue.player_code(c.HUNTER, int(time.time()))
        self.shown = c.code_text(code)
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

    def take(self, card):
        """As a hunter of blue, so that the card can be loaded again."""
        return f"Token {self.hunter.take(card, int(time.time())).token.counter} was taken. {self.look(card)}"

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
        window = Window(Path(folder), cards.CardStock(path) if path.exists() else cards.CardStock.create(path),
                        1 if "leader" in sys.argv else 2 if "handin" in sys.argv else None)
        if "--check" in sys.argv:
            window.update()
            print(f"the window works; the code has {window.modules} modules")
            return
        window.mainloop()


if __name__ == "__main__":
    main()
