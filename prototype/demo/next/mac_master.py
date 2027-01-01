#!/usr/bin/env python3
"""The Game Master of the next version on a Mac: prepares cards, lets leaders join over Bluetooth, receives tokens, and counts.

It works on REAL cards. The game, the card key and what was on the cards are in prototype/keys/next-test/ (never in git), together with those of
tests/real_card.py. So the window can be closed and opened again: the game goes on. A new game moves the old file aside.

usage: mac_master.py
"""
import json
import queue
import sys
import threading
import time
import tkinter as tk
from pathlib import Path
from tkinter import messagebox, scrolledtext, ttk

import codes as c  # first: it makes the demo's modules findable
import cards
import exchange as x
import rules

import master_core as core
from mac_app import qr_image
from mac_ble import BleError
from mac_link import Link
from ntag424 import CardError
from smartcard.Exceptions import SmartcardException

KEYS = Path(__file__).resolve().parents[2] / "keys"
LINK = "https://example.org/ctf"
TEAMS = ("", "Red", "Blue", "Green", "Orange", "Yellow", "Purple", "Pink")
KINDS = {None: "unknown", x.HUNTED: "hunted", x.HUNTERS: "hunters"}
CHOICES = {"leader decides": None, "hunted": x.HUNTED, "hunters": x.HUNTERS}  # for a new game
NOBODY, JOINING, RECEIVING = 0, x.MASTER_JOIN, x.MASTER_RECEIVES
MODES = {JOINING: "Leaders can join", RECEIVING: "Receive tokens", NOBODY: "Bluetooth off"}
CODE_TIME, LOOK_TIME, CARD_WAIT = 30, 2, 10  # seconds: a new code (J4), looking after Bluetooth, and waiting for a card


def result_text(game, now):
    """G48: the joint totals, and two rankings."""
    result, lines = game.result(), []
    if now < game.state["end"]:
        lines.append("The game isn't over yet.")
    if result.missing:
        lines.append("Not handed in yet: " + ", ".join(TEAMS[team] for team in result.missing))
    lines.append(f"Hunted {result.delivered} - Hunters {result.captured}")
    for title, places in (("Best hunted team", result.hunted), ("Best hunters", result.hunters)):
        if places:
            lines += ["", title, *(f"  {place.place}  {TEAMS[place.team]}  {place.tokens}" for place in places)]
    if result.unplaced:
        lines += ["", "Nothing handed in: " + ", ".join(TEAMS[team] for team in result.unplaced)]
    return "\n".join(lines)


class Window(tk.Tk):
    def __init__(self, folder=KEYS / "next-test", start=None, reader=core.KeyCard, clock=time.time):
        """start, reader and clock: other ones for the tests."""
        super().__init__()
        self.title("CTF - Game Master")
        self.folder, self.path, self.reader, self.clock = folder, folder / "game.json", reader, clock
        folder.mkdir(mode=0o700, parents=True, exist_ok=True)
        stock = folder / "cards.json"
        self.stock = cards.CardStock(stock) if stock.exists() else cards.CardStock.create(stock)
        self.game = rules.GameMaster(self.path) if self.path.exists() else None
        self.calls = queue.Queue()  # Tk may only be used from the main thread
        self.link = Link(self.receive, start) if start else Link(self.receive)
        self.busy, self.closed, self.code = False, threading.Event(), None
        self.uuid, self.timers = "", {}
        self.radio_now = ("", "")  # what was announced the last time, and what was wrong with it

        box = ttk.Frame(self, padding=12)
        box.pack(fill="both", expand=True)
        self.head = tk.StringVar()
        ttk.Label(box, textvariable=self.head, font=("", 15)).pack(anchor="w")
        row = ttk.Frame(box)
        row.pack(anchor="w", pady=6)
        self.mode = tk.IntVar(value=NOBODY if not self.game else RECEIVING if self.now() >= self.game.state["end"] else JOINING)
        self.modes = {}
        for mode, name in MODES.items():
            self.modes[mode] = ttk.Radiobutton(row, text=name, value=mode, variable=self.mode, command=self.choose_mode)
            self.modes[mode].pack(side="left", padx=(0, 12))
        self.radio = tk.StringVar()
        ttk.Label(row, textvariable=self.radio).pack(side="left")

        middle = ttk.Frame(box)
        middle.pack(fill="x")
        left = ttk.Frame(middle)
        left.pack(side="left", anchor="n")
        columns = {"team": ("Team", 70), "leader": ("Leader", 90), "kind": ("Kind", 170), "tokens": ("Tokens", 60), "done": ("Handed in", 190)}
        self.table = ttk.Treeview(left, columns=list(columns), show="headings", height=7, selectmode="browse")
        for name, (title, width) in columns.items():
            self.table.heading(name, text=title, anchor="w")
            self.table.column(name, width=width, anchor="w")
        self.table.pack()
        self.table.bind("<<TreeviewSelect>>", lambda _: self.show_code())
        self.buttons = {}
        for line in ((("replace", "Replace leader", self.replace_leader), ("close", "Close team", self.close_team), ("result", "Result", self.show_result)),
                     (("prepare", "Prepare card", lambda: self.on_card(self.prepare)), ("look", "Look at card", lambda: self.on_card(self.look)),
                      ("restore", "Restore card", lambda: self.on_card(self.restore))),
                     (("new", "New game", self.ask_new_game),)):
            row = ttk.Frame(left)
            row.pack(anchor="w", pady=(6, 0))
            for name, label, action in line:
                self.buttons[name] = ttk.Button(row, text=label, command=action)
                self.buttons[name].pack(side="left", padx=(0, 6))
        right = ttk.Frame(middle)
        right.pack(side="left", padx=(16, 0), anchor="n")
        self.who = tk.StringVar()
        ttk.Label(right, textvariable=self.who, wraplength=330).pack()
        self.picture = tk.Label(right, background="white")
        self.log = scrolledtext.ScrolledText(box, state="disabled", wrap="word", font="TkFixedFont", height=10)
        self.log.pack(fill="both", expand=True, pady=(10, 0))
        self.protocol("WM_DELETE_WINDOW", self.quit_app)

        self.say("This game goes on where it was." if self.game else "There is no game yet. Press New game.")
        self.refresh()
        self._run_calls()
        self._new_code()
        self.keeper = threading.Thread(target=self._keep_announcing, daemon=True)
        self.keeper.start()

    def now(self):
        return int(self.clock())

    def quit_app(self):
        if self.busy:  # stopping halfway leaves a card with only some of its new keys
            messagebox.showinfo("Card", "Wait until the card is ready, and then close the window.", parent=self)
            return
        self.closed.set()
        self.link.close()  # waits until what came in is saved
        self.keeper.join(5)
        for timer in self.timers.values():
            self.after_cancel(timer)
        self.destroy()

    def _run_calls(self):
        self.timers["calls"] = self.after(50, self._run_calls)  # first, so that a mistake in a call doesn't end this
        while not self.calls.empty():
            self.calls.get()()

    def say(self, text):
        """May be called from any thread."""
        line = f"{time.strftime('%H:%M:%S')}  {text}"
        print(line, flush=True)
        self.calls.put(lambda: self._append(line + "\n"))

    def _append(self, line):
        self.log["state"] = "normal"
        self.log.insert("end", line)
        self.log["state"] = "disabled"
        self.log.see("end")

    # --- Bluetooth

    def choose_mode(self):
        self.say({JOINING: "Leaders can join now. Phones can't hand in.", RECEIVING: "Phones can hand in now, and leaders can still join.",
                  NOBODY: "Bluetooth is off for phones."}[self.mode.get()])
        self.refresh()

    def _keep_announcing(self):
        """Also goes on after Bluetooth was off."""
        while not self.closed.is_set():
            uuid = self.uuid
            try:
                trouble = self.link.announce(uuid)
            except (BleError, OSError) as exc:
                trouble = str(exc)
            except Exception as exc:  # otherwise this Mac would never announce itself again
                trouble = f"{type(exc).__name__}: {exc}"
            if (uuid, trouble) != self.radio_now and not self.closed.is_set():
                if trouble and trouble != self.radio_now[1]:
                    self.say(f"Phones can't connect: {trouble}")
                self.radio_now = uuid, trouble
                self.calls.put(self.show_radio)
            self.closed.wait(LOOK_TIME)

    def show_radio(self):
        uuid, trouble = self.radio_now
        self.radio.set("" if not self.uuid else f"NOT READY: {trouble}" if trouble else "Phones can connect now." if uuid == self.uuid else "Starting ...")

    def receive(self, message):
        """A whole message of a phone, on a thread of the link. Saved when this returns the answer."""
        game = self.game
        if game is None:
            return [x.UNREADABLE]
        reply = game.receive(message, self.now())
        try:
            self.say(self.describe(game, reply))
            self.calls.put(self.refresh)
        except Exception as exc:  # the phone must get its answer whatever happens here
            print(f"{type(exc).__name__}: {exc}", flush=True)
        return reply.parts

    @staticmethod
    def describe(game, reply):
        request, problem = reply.request, reply.problem
        if problem:
            return f"A message was REFUSED: {problem}"
        if isinstance(request, x.JoinRequest):
            for team, entry in game.state["teams"].items():
                if (entry["leaders"][-1]["phone"], entry["leaders"][-1]["invite"]) == (request.phone.hex(), request.invite.hex()):
                    return f"{TEAMS[int(team)]} has a leader now."
            return "A phone could NOT join: its code was used by another phone, or replaced."
        if isinstance(request, x.TeamKind):
            chosen = game.state["teams"][str(request.team)].get("set")
            return f"{TEAMS[request.team]} says: we are {KINDS[request.kind]}." + (
                f" CHANGED BY THE LEADER: you chose {KINDS[chosen]}." if chosen and chosen != request.kind else "")
        team, who = (request.entry.team, "A receiver") if isinstance(request, x.HandIn) else (request.team, "The leader")
        counts = [reply.statuses.count(status) for status in (x.ACCEPTED, x.ALREADY_ACCEPTED, x.REFUSED)]
        return (f"{who} of {TEAMS[team]} handed in {sum(counts)}: {counts[0]} accepted" + (f", {counts[1]} already accepted" if counts[1] else "")
                + (f", {counts[2]} REFUSED" if counts[2] else "") + ("; more follows." if request.more else "."))

    # --- the game

    def refresh(self):
        game = self.game
        self.uuid = "" if not game or self.mode.get() == NOBODY else x.Announcement(self.mode.get(), 0, c.game_id(x.public_bytes(game.message_key()))).uuid()
        self.show_radio()
        for name, button in self.buttons.items():
            button["state"] = "disabled" if self.busy or not game and name in ("replace", "close", "result", "prepare") else "normal"
        if not game:
            self.head.set("No game")
            return
        state, chosen = game.state, self.team()
        clock = lambda at: time.strftime("%H:%M", time.localtime(at))  # noqa: E731
        self.head.set(f"Game {c.game_id(x.public_bytes(game.message_key())).hex()}, {clock(state['start'])} to {clock(state['end'])}"
                      + (f", {state['limit']} tokens per leader" if state["limit"] else ""))
        result = game.result()
        rows = {str(team): self.row(game, team, result) for team in map(int, state["teams"])}
        if list(self.table.get_children()) != list(rows):
            self.table.delete(*self.table.get_children())
            for team in rows:
                self.table.insert("", "end", iid=team)
            chosen = chosen or 1
        for team, values in rows.items():
            self.table.item(team, values=values)
        if chosen and self.table.selection() != (str(chosen),):
            self.table.selection_set(str(chosen))
        self.show_code()

    @staticmethod
    def row(game, team, result):
        entry = game.state["teams"][str(team)]
        leaders, unfinished = entry["leaders"], game.unfinished(team)
        phones = [phone["done"] for phone in [leaders[-1], *entry["receivers"].values()] if phone["done"] is not None]
        tokens = sum(place.tokens for place in [*result.hunted, *result.hunters] if place.team == team)
        leader = f"leader {len(leaders)}" if leaders[-1]["phone"] else "not joined"
        kind = KINDS[entry["kind"]] if entry["kind"] or not entry["ever"] else " and ".join(
            {"delivered": "hunted", "captured": "hunters"}[how] for how in entry["ever"])
        if game.set_kind(team):
            kind += f" (you: {KINDS[game.set_kind(team)]})"
        if game.not_confirmed(team):
            kind += " (not confirmed)"
        done = "yes" if game.handed_in(team) else "no"
        return TEAMS[team], leader, kind, tokens, done + (f", {len(phones)} phones, {unfinished} not finished" if unfinished else "")

    def team(self):
        chosen = self.table.selection()
        return int(chosen[0]) if chosen else None

    def _new_code(self):
        self.show_code(renew=True)
        self.timers["code"] = self.after(CODE_TIME * 1000, self._new_code)

    def show_code(self, renew=False):
        """The code for the leader of the chosen team, if that team has none."""
        team, code = self.team(), None
        if self.game and team:
            try:
                code = self.game.leader_code(team, self.now())
            except rules.RuleError:
                pass  # it has a leader
        if code is None:
            self.code = None
            self.picture.pack_forget()
            self.who.set(f"{TEAMS[team]} has a leader." if team and self.game else "")
            return
        if not renew and self.code and (self.code.team, self.code.invite, self.code.master_key) == (code.team, code.invite, code.master_key):
            return  # it is on the screen
        if not self.code or (self.code.team, self.code.invite, self.code.master_key) != (code.team, code.invite, code.master_key):
            self.picture.pack_forget()  # the code of another team must not be under this one's name
        self.code, text = code, c.code_text(code)
        self.who.set(f"Leader of {TEAMS[team].lower()}: scan this code with CTF leader")

        def work():
            try:
                rows = self.link.qr(text)
            except (BleError, OSError) as exc:
                self.say(f"The code can't be shown: {exc}")
                self.calls.put(lambda: self._no_code(code))
                return
            self.calls.put(lambda: self._draw(code, rows))
        threading.Thread(target=work, daemon=True).start()

    def _no_code(self, code):
        if code is self.code:
            self.code = None  # try again the next time
            self.picture.pack_forget()

    def _draw(self, code, rows):
        if code is self.code:
            self.image = qr_image(self, rows)  # Tk doesn't keep it itself
            self.picture.configure(image=self.image)
            self.picture.pack(pady=(6, 0))

    def _change(self, question, action, done):
        if not messagebox.askyesno("Game Master", question, parent=self):
            return
        try:
            action()
            self.say(done)
        except (rules.RuleError, OSError) as exc:
            self.say(f"NOT DONE: {exc}")
        self.refresh()

    def replace_leader(self):
        """G47."""
        team = self.team()
        self._change(f"Replace the leader of {TEAMS[team].lower()}? The old leader can no longer take part. Hunters scan the code of the new leader. "
                     "Receivers don't have to do anything.", lambda: self.game.replace_leader(team, self.now()), f"{TEAMS[team]} needs a new leader.")

    def close_team(self):
        """G75."""
        team = self.team()
        self._change(f"Close {TEAMS[team].lower()}, although not every phone has handed in? What was received still counts.",
                     lambda: self.game.close(team), f"{TEAMS[team]} is closed.")

    def show_result(self):
        messagebox.showinfo("Result", result_text(self.game, self.now()), parent=self)

    # --- a new game

    def ask_new_game(self):
        dialog = self.dialog = tk.Toplevel(self)
        dialog.title("New game")
        dialog.transient(self)
        fields = {}
        for number, (name, label, value) in enumerate((("teams", "Number of teams (2 to 7)", "4"), ("wait", "Starts in how many minutes", "0"),
                                                       ("minutes", "Lasts how many minutes", "120"), ("limit", "Tokens per leader (0 = no limit)", "0"),
                                                       ("link", "Web address for lost cards", LINK))):
            ttk.Label(dialog, text=label).grid(row=number, column=0, sticky="w", padx=12, pady=4)
            fields[name] = ttk.Entry(dialog, width=32)
            fields[name].insert(0, value)
            fields[name].grid(row=number, column=1, padx=12, pady=4)
        ttk.Label(dialog, text="Hunted or hunters (a leader can\nchange it until the start)").grid(row=5, column=0, sticky="nw", padx=12, pady=4)
        box = ttk.Frame(dialog)
        box.grid(row=5, column=1, sticky="w", padx=12, pady=4)
        self.kinds = []
        for number, team in enumerate(TEAMS[1:]):
            ttk.Label(box, text=team).grid(row=number, column=0, sticky="w", padx=(0, 8))
            self.kinds.append(ttk.Combobox(box, values=list(CHOICES), state="readonly", width=14))
            self.kinds[-1].set("leader decides")
            self.kinds[-1].grid(row=number, column=1, pady=1)

        def only_these(*_):
            """Choices of teams that don't take part are off."""
            try:
                count = int(self.teams.get())
            except ValueError:
                count = 0
            for number, choice in enumerate(self.kinds):
                choice["state"] = "readonly" if number < count else "disabled"
        self.teams = tk.StringVar(value=fields["teams"].get())
        fields["teams"]["textvariable"] = self.teams
        self.teams.trace_add("write", only_these)
        only_these()
        if self.game:
            ttk.Label(dialog, wraplength=460, text="This ends the game that is there now. Its tokens can't be counted any more, all leaders "
                      "must join again, and cards must be prepared again.").grid(row=8, column=0, columnspan=2, padx=12, pady=8)

        def start():
            try:
                teams = int(fields["teams"].get())
                self.new_game(teams, int(fields["wait"].get()), int(fields["minutes"].get()), int(fields["limit"].get()),
                              fields["link"].get().strip(), [CHOICES[choice.get()] for choice in self.kinds[:max(teams, 0)]])
                dialog.destroy()
            except (ValueError, rules.RuleError, OSError) as exc:
                messagebox.showerror("New game", f"Not possible: {exc}", parent=dialog)
        self.start_button = ttk.Button(dialog, text="Start this game", command=start)
        self.start_button.grid(row=9, column=0, columnspan=2, pady=12)
        self.fields = fields
        dialog.wait_visibility()
        dialog.grab_set()  # nothing else, such as a card, until this is done

    def new_game(self, teams, wait, minutes, limit, link, kinds=()):
        """The new one is complete before the old one goes, and takes its place in one step."""
        if self.busy:
            raise ValueError("wait until the card is ready")
        if minutes < 1 or wait < 0:
            raise ValueError("it must last at least a minute, and can't start in the past")
        begin, fresh = self.now() + 60 * wait, self.folder / "new-game.json"
        fresh.unlink(missing_ok=True)  # never used: the last step below did not happen
        made = rules.GameMaster.create(fresh, tuple(range(1, teams + 1)), begin, begin + 60 * minutes, limit, link, card_master_key=self.stock.key,
                                       kinds=kinds)
        if self.game:  # a message that is being saved now goes first; a later one is refused, and stays on the phone
            self.game.store.give_way(fresh, self.folder / f"game-until-{time.time_ns()}.json")
        else:
            fresh.rename(self.path)
        made.store.path = self.path
        self.game = made
        self.mode.set(JOINING)
        self.table.delete(*self.table.get_children())
        self.say(f"A new game with {teams} teams.")
        self.refresh()

    # --- cards

    def on_card(self, action, uid=None, confirmed=False):
        """uid: the card that the Game Master said yes to."""
        self.busy, game = True, self.game
        self.refresh()
        self.say("Put the card on the reader and leave it there.")

        def work():
            card, question = None, None
            try:
                card = self.reader(CARD_WAIT)
                if uid not in (None, card.uid):
                    self.say("NOT DONE: this is another card.")
                    return
                self.check_free(card)
                self.say(action(card, game, confirmed))
            except cards.CardRefused as exc:
                if exc.reason in (cards.REAL_TOKEN, cards.CHANGED) and not confirmed:
                    question = action, card.uid, str(exc)
                else:
                    self.say(f"REFUSED: {exc}")
            except SmartcardException:
                self.say("CONNECTION LOST: put the card back and press the same button again.")
            except (CardError, rules.RuleError, OSError) as exc:
                self.say(f"NOT DONE: {exc}")
            except Exception as exc:  # otherwise the buttons would stay off
                self.say(f"ERROR: {type(exc).__name__}: {exc}")
            finally:
                if card:
                    card.close()
                self.calls.put(lambda: self._card_done(question))
        threading.Thread(target=work, daemon=True).start()

    def _card_done(self, question):
        """The buttons stay off until the question is answered, and after a yes until that is done too."""
        if question:
            action, uid, reason = question
            if messagebox.askyesno("Card", f"{reason[0].upper()}{reason[1:]}. Go on? What is on it now is lost.", parent=self):
                self.on_card(action, uid, confirmed=True)
                return
        self.busy = False
        self.refresh()

    @staticmethod
    def check_free(card):
        """The demo and the card tests have keys of their own."""
        demo = KEYS / "demo-master.json"
        if demo.exists() and card.uid.hex() in json.loads(demo.read_text()).get("cards", {}) or (KEYS / f"{card.uid.hex()}.json").exists():
            raise CardError("the demo or a card test still has keys for this card; restore it there first")

    def prepare(self, card, game, confirmed):
        kept = self.stock.prepare(card, game.state["link"] or "", game.team_keys(), confirmed)
        return (("The card carries a token of this game, so only its link was written." if kept else "The card is ready: a leader can add it.")
                + f" Cards out: {self.stock.count()}.")

    def look(self, card, _game, _confirmed):
        seen = cards.look(card)
        if seen is None:
            return "This is not a game card."
        return f"Card of {TEAMS[seen.team].lower() if seen.team else 'no team yet'}, {'carries a token' if seen.carries else 'empty'}."

    def restore(self, card, game, confirmed):
        copied = self.stock.restore(card, game.team_keys() if game else {}, confirmed)
        return f"Restored.{' It carried a copied token.' if copied else ''} Cards out: {self.stock.count()}."


if __name__ == "__main__":
    if len(sys.argv) > 1:
        sys.exit(__doc__)
    Window().mainloop()
