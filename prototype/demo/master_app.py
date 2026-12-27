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

import handin  # noqa: E402
from ble_link import BleError, Bluez, PhoneLink  # noqa: E402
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
            ("qr", "2. Show setup QR", self.show_qr),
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
        self.keys_label.set_text(f"Keys are ready. Cards onboarded: {count}. "
                                 f"Tokens received: {len(self.master.received())}" if have_keys
                                 else "No keys yet. Start with step 1.")
        for name, button in self.buttons.items():
            button.set_sensitive(not busy and (not have_keys if name == "create" else have_keys))

    def say(self, text):
        """Add a line to the log. May be called from the card thread."""
        GLib.idle_add(self._append, f"{time.strftime('%H:%M:%S')}  {text}\n")

    def _append(self, line):
        text = self.log.get_buffer()
        text.insert(text.get_end_iter(), line)
        self.log.scroll_to_mark(text.create_mark(None, text.get_end_iter(), False), 0, False, 0, 0)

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

    def show_qr(self):
        try:
            import segno
        except ImportError:
            self.say("The QR package is missing: sudo apt install python3-segno")
            return
        image = io.BytesIO()
        segno.make(self.master.setup_text(), error="m", micro=False).save(image, kind="png", scale=6, border=4)
        loader = GdkPixbuf.PixbufLoader()
        loader.write(image.getvalue())
        loader.close()
        dialog = Gtk.Dialog(title="Scan with the demo app", transient_for=self, modal=True)
        dialog.add_button("Close", Gtk.ResponseType.CLOSE)
        area = dialog.get_content_area()
        area.add(Gtk.Image.new_from_pixbuf(loader.get_pixbuf()))
        area.add(Gtk.Label(label="This QR contains the card master key. Demo use only.", margin=8))
        area.show_all()
        dialog.run()
        dialog.destroy()

    def reset_card(self):
        if self.ask("Restore this card to factory settings?",
                    "The card gets its factory keys back, and any token on it is removed. "
                    "You can onboard it again later."):
            self.with_card("Restore to factory", self.master.reset)

    def receive_tokens(self):
        self.say(f"--- Receive tokens: tap 'Hand in tokens' on the phone (waiting {PHONE_WAIT} seconds)")

        def work():
            bluez = Bluez()
            path = bluez.find_phone(PHONE_WAIT)
            if path is None:
                raise BleError("no phone found that wants to hand in")
            self.say("Phone found, connecting")
            start = time.monotonic()
            with PhoneLink(bluez, path) as link:
                results = handin.receive(self.master, link)
            words = {handin.COUNTED: "counted", handin.ALREADY_COUNTED: "already counted from another phone",
                     handin.REFUSED: "REFUSED, not valid"}
            for team, counter, status in results:
                self.say(f"Token {counter} of team {team}: {words[status]}")
            self.say(f"Hand-in complete in {time.monotonic() - start:.1f} seconds, receipt sent")

        self.in_background(work)

    def in_background(self, work):
        """Run a slow action in a thread, so the window keeps responding."""
        self.update(busy=True)

        def guarded():
            try:
                work()
            except (BleError, handin.HandInError) as exc:
                self.say(f"STOPPED: {exc}")
                self.say("If the phone still shows tokens to hand in, just try again")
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
