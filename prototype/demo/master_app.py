#!/usr/bin/env python3
"""Demo Master: create keys, onboard cards, load tokens, and receive captured tokens from phones."""
import io
import threading
import time

import gi

gi.require_version("Gtk", "3.0")
gi.require_version("GdkPixbuf", "2.0")
from gi.repository import GdkPixbuf, GLib, Gtk  # noqa: E402
from smartcard.Exceptions import SmartcardException  # noqa: E402

import messages  # noqa: E402
from ble_link import RETRY_TIME, BleError, Bluez, PhoneLink  # noqa: E402
from master_core import CardError, KeyCard, Master  # noqa: E402

CARD_WAIT = 20  # seconds to wait for a card after pressing a button
PHONE_WAIT = 60  # seconds to wait for a phone that hands in


class Window(Gtk.Window):
    def __init__(self):
        super().__init__(title="CTF demo - Master", default_width=620, default_height=520, border_width=12)
        self.master = Master(say=self.say)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        self.add(box)

        self.keys_label = Gtk.Label(xalign=0)
        box.pack_start(self.keys_label, False, False, 0)

        grid = Gtk.Grid(row_spacing=8, column_spacing=8, column_homogeneous=True)
        box.pack_start(grid, False, False, 0)
        self.buttons = {}
        for index, (name, label, action) in enumerate([
            ("create", "1. Create keys", self.create_keys),
            ("hunter", "2. Add a hunter's phone", lambda: self.add_phone(messages.HUNTER)),
            ("collector", "2. Add a collector's phone", lambda: self.add_phone(messages.COLLECTOR)),
            ("onboard", "3. Onboard card", lambda: self.with_card("Onboard", self.master.onboard)),
            ("load", "4. Load token", lambda: self.with_card("Load token", self.master.load_token)),
            ("receive", "5. Receive tokens", self.receive_tokens),
            ("show", "Read card", lambda: self.with_card("Read card", self.master.show)),
            ("reset", "Restore card to factory", self.reset_card),
        ]):
            button = Gtk.Button(label=label, hexpand=True)
            button.connect("clicked", lambda _, act=action: act())
            grid.attach(button, index % 2, index // 2, 1, 1)
            self.buttons[name] = button

        row = Gtk.Box(spacing=8)
        row.pack_start(Gtk.Label(label="Lost and found: https://"), False, False, 0)
        self.link = Gtk.Entry(placeholder_text="example.org/ctf", hexpand=True)
        self.link.set_text(self.master.found_url().removeprefix("https://"))
        self.link.connect("activate", lambda _: self.save_link())
        row.pack_start(self.link, True, True, 0)
        save = Gtk.Button(label="Save link")
        save.connect("clicked", lambda _: self.save_link())
        row.pack_start(save, False, False, 0)
        self.link_row = row
        box.pack_start(row, False, False, 0)

        self.log = Gtk.TextView(editable=False, cursor_visible=False, monospace=True,
                                wrap_mode=Gtk.WrapMode.WORD_CHAR, margin=6)
        scroll = Gtk.ScrolledWindow()
        scroll.add(self.log)
        box.pack_start(scroll, True, True, 0)
        self.connect("destroy", Gtk.main_quit)
        self.update()

    def update(self, busy=False):
        have_keys = self.master.state is not None
        count = len(self.master.state["cards"]) if have_keys else 0
        delivered, captured = self.master.score()
        self.keys_label.set_text(f"Keys are ready. Cards onboarded: {count}. "
                                 f"Tokens delivered: {delivered}, captured: {captured}" if have_keys
                                 else "No keys yet. Start with step 1.")
        self.link_row.set_sensitive(have_keys and not busy)
        for name, button in self.buttons.items():
            button.set_sensitive(not busy and (not have_keys if name == "create" else have_keys))

    def say(self, text):
        """Add a line to the log. May be called from the card thread."""
        GLib.idle_add(self._append, f"{time.strftime('%H:%M:%S')}  {text}\n")

    def _append(self, line):
        text = self.log.get_buffer()
        text.insert(text.get_end_iter(), line)
        self.log.scroll_to_mark(text.create_mark(None, text.get_end_iter(), False), 0, False, 0, 0)

    def save_link(self):
        try:
            self.master.set_found_url(self.link.get_text())
            self.link.set_text(self.master.found_url().removeprefix("https://"))
        except (CardError, OSError) as exc:
            self.say(f"NOT SAVED: {exc}")

    def ask(self, title, text):
        dialog = Gtk.MessageDialog(transient_for=self, modal=True, text=title, secondary_text=text,
                                   message_type=Gtk.MessageType.QUESTION, buttons=Gtk.ButtonsType.OK_CANCEL)
        answer = dialog.run()
        dialog.destroy()
        return answer == Gtk.ResponseType.OK

    def create_keys(self):
        try:
            self.master.create_keys()
            self.say(f"Saved in {self.master.path}")
            self.say("Keep that file: without it, onboarded cards can't be changed or restored")
        except (CardError, OSError) as exc:
            self.say(f"STOPPED: {exc}")
        self.update()

    def add_phone(self, role):
        """Show a setup QR for one phone, and let that phone join while the QR is on screen."""
        try:
            import segno
        except ImportError:
            self.say("The QR package is missing: sudo apt install python3-segno")
            return
        name = messages.ROLES[role]
        image = io.BytesIO()
        segno.make(self.master.setup_text(role), error="m", micro=False).save(image, kind="png", scale=5, border=4)
        loader = GdkPixbuf.PixbufLoader()
        loader.write(image.getvalue())
        loader.close()
        dialog = Gtk.Dialog(title=f"Add a {name}", transient_for=self, modal=True)
        dialog.add_button("Close", Gtk.ResponseType.CLOSE)
        area = dialog.get_content_area()
        area.add(Gtk.Image.new_from_pixbuf(loader.get_pixbuf()))
        area.add(Gtk.Label(label=f"Scan this with the demo app to join as {name}.\n"
                                 "It works for one phone, and closes when that phone has joined.", margin=8))
        area.show_all()
        closed = threading.Event()

        def work():
            self.say(f"--- Add a {name}: waiting for the phone to scan the QR")
            bluez = Bluez()
            while not closed.is_set():
                path = bluez.find_phone(PHONE_WAIT, closed.is_set)
                if path is None:
                    continue
                try:
                    if self.exchange(bluez, path)[:2] == ("join", name):
                        GLib.idle_add(dialog.response, Gtk.ResponseType.CLOSE)
                        return
                except (BleError, messages.MessageError) as exc:
                    self.say(f"Phone could not join yet: {exc}")
                    closed.wait(RETRY_TIME)
            self.say("Closed before a phone joined")

        self.in_background(work)
        dialog.run()
        closed.set()
        dialog.destroy()

    def reset_card(self):
        if self.ask("Restore this card to factory settings?",
                    "The card gets its factory keys back, and any token on it is removed. "
                    "You can onboard it again later."):
            self.with_card("Restore to factory", self.master.reset)

    def exchange(self, bluez, path):
        """Handle one message from a phone and log what happened."""
        self.say("Phone found, connecting")
        start = time.monotonic()
        with PhoneLink(bluez, path) as link:
            outcome = messages.receive(self.master, link)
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
            bluez = Bluez()
            path = bluez.find_phone(PHONE_WAIT)
            if path is None:
                raise BleError("no phone found that wants to hand in")
            self.exchange(bluez, path)

        self.in_background(work)

    def in_background(self, work):
        """Run a slow action in a thread, so the window keeps responding."""
        self.update(busy=True)

        def guarded():
            try:
                work()
            except (BleError, messages.MessageError) as exc:
                self.say(f"STOPPED: {exc}")
                self.say("The phone keeps its tokens until they are counted, so just try again")
            except Exception as exc:  # a crash here would leave the buttons disabled
                self.say(f"ERROR: {type(exc).__name__}: {exc}")
            finally:
                GLib.idle_add(self.update)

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


if __name__ == "__main__":
    Window().show_all()
    Gtk.main()
