#!/usr/bin/env python3
"""The demo Master on a Mac. The same steps as master_app.py on Linux, with a window and Bluetooth for the Mac.

Keys, cards, tokens and messages are in the shared master_core.py and messages.py.
"""
import queue
import threading
import time
import tkinter as tk
from tkinter import messagebox, scrolledtext, ttk

from smartcard.Exceptions import SmartcardException

import messages
from mac_ble import RETRY_TIME, BleError, Mac, PhoneLink
from master_core import STATE_FILE, CardError, KeyCard, Master

CARD_WAIT = 20  # seconds to wait for a card after pressing a button
PHONE_WAIT = 60  # seconds to wait for a phone that hands in
QR_SCALE, QR_BORDER = 5, 4


class Window(tk.Tk):
    def __init__(self, path=STATE_FILE, bluetooth=None):
        super().__init__()
        self.title("CTF demo - Master")
        self.geometry("680x560")
        self.calls = queue.Queue()  # Tk may only be used from the main thread
        self.master_core = Master(path, say=self.say)
        self.bluetooth = bluetooth or Mac()
        core = self.master_core

        box = ttk.Frame(self, padding=12)
        box.pack(fill="both", expand=True)
        self.keys_label = ttk.Label(box)
        self.keys_label.pack(anchor="w", pady=(0, 8))

        grid = ttk.Frame(box)
        grid.pack(fill="x")
        grid.columnconfigure((0, 1), weight=1, uniform="buttons")
        self.buttons = {}
        for index, (name, label, action) in enumerate([
            ("create", "1. Create keys", self.create_keys),
            ("hunter", "2. Add a hunter's phone", lambda: self.add_phone(messages.HUNTER)),
            ("collector", "2. Add a collector's phone", lambda: self.add_phone(messages.COLLECTOR)),
            ("onboard", "3. Onboard card", lambda: self.with_card("Onboard", core.onboard)),
            ("load", "4. Load token", lambda: self.with_card("Load token", core.load_token)),
            ("receive", "5. Receive tokens", self.receive_tokens),
            ("show", "Read card", lambda: self.with_card("Read card", core.show)),
            ("reset", "Restore card to factory", self.reset_card),
        ]):
            button = ttk.Button(grid, text=label, command=action)
            button.grid(row=index // 2, column=index % 2, sticky="ew", padx=4, pady=4)
            self.buttons[name] = button

        row = ttk.Frame(box)
        row.pack(fill="x", pady=8)
        ttk.Label(row, text="Lost and found: https://").pack(side="left")
        self.link = ttk.Entry(row)
        self.link.insert(0, core.found_url().removeprefix("https://"))
        self.link.bind("<Return>", lambda _: self.save_link())
        self.link.pack(side="left", fill="x", expand=True, padx=4)
        self.link_button = ttk.Button(row, text="Save link", command=self.save_link)
        self.link_button.pack(side="left")

        self.log = scrolledtext.ScrolledText(box, state="disabled", wrap="word", font="TkFixedFont", height=10)
        self.log.pack(fill="both", expand=True)
        self.protocol("WM_DELETE_WINDOW", self.quit_app)
        self.refresh()
        self._run_calls()

    def _run_calls(self):
        while not self.calls.empty():
            self.calls.get()()
        self.after(50, self._run_calls)

    def quit_app(self):
        self.bluetooth.close()
        self.destroy()

    def refresh(self, busy=False):
        core = self.master_core
        have_keys = core.state is not None
        count = len(core.state["cards"]) if have_keys else 0
        delivered, captured = core.score()
        self.keys_label["text"] = (f"Keys are ready. Cards onboarded: {count}. "
                                   f"Tokens delivered: {delivered}, captured: {captured}" if have_keys
                                   else "No keys yet. Start with step 1.")
        for part in (self.link, self.link_button):
            part["state"] = "normal" if have_keys and not busy else "disabled"
        for name, button in self.buttons.items():
            enabled = not busy and (not have_keys if name == "create" else have_keys)
            button["state"] = "normal" if enabled else "disabled"

    def say(self, text):
        """Add a line to the log. May be called from any thread."""
        line = f"{time.strftime('%H:%M:%S')}  {text}\n"
        self.calls.put(lambda: self._append(line))

    def _append(self, line):
        self.log["state"] = "normal"
        self.log.insert("end", line)
        self.log["state"] = "disabled"
        self.log.see("end")

    def save_link(self):
        try:
            self.master_core.set_found_url(self.link.get())
            self.link.delete(0, "end")
            self.link.insert(0, self.master_core.found_url().removeprefix("https://"))
        except (CardError, OSError) as exc:
            self.say(f"NOT SAVED: {exc}")

    def create_keys(self):
        try:
            self.master_core.create_keys()
            self.say(f"Saved in {self.master_core.path}")
            self.say("Keep that file: without it, onboarded cards can't be changed or restored")
        except (CardError, OSError) as exc:
            self.say(f"STOPPED: {exc}")
        self.refresh()

    def add_phone(self, role):
        """Show a setup QR for one phone, and let that phone join while the QR is on screen."""
        name = messages.ROLES[role]
        try:
            rows = self.bluetooth.qr(self.master_core.setup_text(role))
        except (BleError, OSError) as exc:
            self.say(f"STOPPED: {exc}")
            return
        dialog = tk.Toplevel(self)
        dialog.title(f"Add a {name}")
        dialog.transient(self)
        dialog.resizable(False, False)
        dialog.image = qr_image(dialog, rows)  # Tk doesn't keep it itself
        tk.Label(dialog, image=dialog.image, background="white").pack()
        ttk.Label(dialog, justify="center", padding=8,
                  text=f"Scan this with the demo app to join as {name}.\n"
                       "It works for one phone, and closes when that phone has joined.").pack()
        closed = threading.Event()

        def close():
            closed.set()
            dialog.destroy()

        ttk.Button(dialog, text="Close", command=close).pack(pady=(0, 12))
        dialog.protocol("WM_DELETE_WINDOW", close)
        self.dialog = dialog

        def work():
            self.say(f"--- Add a {name}: waiting for the phone to scan the QR")
            self.bluetooth.ready(self.say, closed.is_set)
            while not closed.is_set():
                phone = self.bluetooth.find_phone(PHONE_WAIT, closed.is_set)
                if phone is None:
                    continue
                try:
                    if self.exchange(phone)[:2] == ("join", name):
                        self.calls.put(close)
                        return
                except (BleError, messages.MessageError) as exc:
                    self.say(f"Phone could not join yet: {exc}")
                    closed.wait(RETRY_TIME)
            self.say("Closed before a phone joined")

        self.in_background(work)

    def reset_card(self):
        if messagebox.askokcancel("Restore this card to factory settings?",
                                  "The card gets its factory keys back, and any token on it is removed. "
                                  "You can onboard it again later.", parent=self):
            self.with_card("Restore to factory", self.master_core.reset)

    def exchange(self, phone):
        """Handle one message from a phone and log what happened."""
        self.say("Phone found, connecting")
        start = time.monotonic()
        with PhoneLink(self.bluetooth, phone) as link:
            outcome = messages.receive(self.master_core, link)
        seconds = time.monotonic() - start
        if outcome[0] == "join":
            self.say(f"Phone joined as {outcome[1]}, grant sent ({seconds:.1f} s)" if outcome[1]
                     else "REFUSED to join: this QR was already used or replaced by a newer one")
            return outcome
        words = {messages.COUNTED: "counted", messages.ALREADY_COUNTED: "already counted earlier",
                 messages.REFUSED: "REFUSED"}
        self.say(f"Hand-in by a {outcome[1]}, grant and signature valid ({seconds:.1f} s)")
        for team, counter, status in outcome[2]:
            self.say(f"  token {counter} of team {team}: {words[status]}")
        return outcome

    def receive_tokens(self):
        self.say(f"--- Receive tokens: tap 'Hand in tokens' on the phone (waiting {PHONE_WAIT} seconds)")

        def work():
            self.bluetooth.ready(self.say)
            phone = self.bluetooth.find_phone(PHONE_WAIT)
            if phone is None:
                raise BleError("no phone found that wants to hand in")
            self.exchange(phone)

        self.in_background(work)

    def in_background(self, work):
        """Run a slow action in a thread, so the window keeps responding."""
        self.refresh(busy=True)

        def guarded():
            try:
                work()
            except (BleError, messages.MessageError) as exc:
                self.say(f"STOPPED: {exc}")
                self.say("The phone keeps its tokens until they are counted, so just try again")
            except Exception as exc:  # a crash here would leave the buttons disabled
                self.say(f"ERROR: {type(exc).__name__}: {exc}")
            finally:
                self.calls.put(self.refresh)

        threading.Thread(target=guarded, daemon=True).start()

    def with_card(self, name, action):
        self.say(f"--- {name}: put the card on the reader and leave it there")

        def work():
            card = None
            try:
                card = KeyCard(wait=CARD_WAIT)
                self.say(f"Card {card.uid.hex(' ').upper()}")
                action(card)
            except CardError as exc:
                self.say(f"STOPPED: {exc}")
            except SmartcardException:
                self.say("CONNECTION LOST: put the card back and press the same button again")
            finally:
                if card:
                    card.close()

        self.in_background(work)


def qr_image(parent, rows):
    """Black on white, also when the Mac is in dark mode, with the white edge that a QR code needs."""
    rows = [row.strip() for row in rows]
    size = len(rows) + 2 * QR_BORDER
    image = tk.PhotoImage(master=parent, width=size, height=size)
    image.put("white", to=(0, 0, size, size))
    for y, row in enumerate(rows):
        for x, dark in enumerate(row):
            if dark == "1":
                image.put("black", to=(x + QR_BORDER, y + QR_BORDER))
    return image.zoom(QR_SCALE)


if __name__ == "__main__":
    Window().mainloop()
