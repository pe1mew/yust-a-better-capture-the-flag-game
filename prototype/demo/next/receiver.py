"""The Game Master's side of a Bluetooth connection, without Bluetooth itself; see PROTOCOL.md, section 3. The same rules as Receiver.java.

Every phone has its own Connection, so that several can hand in at once. The time is in seconds, from a clock that only counts up.
"""
import threading

import codes  # noqa: F401  first: it makes the demo's modules findable
import exchange as x

from messages import MessageError

IDLE = 15  # forget a message that got no new part for this long
FORGET = 600  # and forget the phone itself; macOS doesn't tell when one leaves


class Connection:
    def __init__(self, act, work, now):
        self._act, self._work, self._last = act, work, now
        self._joiner, self._answer, self._selected, self._message = x.Joiner(), None, 0, 0
        self._lock = threading.Lock()

    def write(self, part, now, room=x.MAX_PART):
        """Part of a message. False: the write must fail. room: the most that this phone can read at once."""
        with self._lock:
            if part[:2] == b"\0\0" or now - self._last > IDLE:
                self._joiner, self._answer, self._selected = x.Joiner(), None, 0
                self._message += 1  # an answer that is still being made is for nobody now
            self._last = now
            try:
                whole = self._joiner.add(part)
            except MessageError:
                return False
            number = self._message
        if whole is None:
            return True
        try:
            self._work(lambda: self._ready(number, self._act(whole), room))  # saved from there on, also if this phone is gone
        except RuntimeError:  # the window is closing
            return False
        return True

    def _ready(self, number, parts, room):
        with self._lock:
            if number == self._message:
                if parts != [x.UNREADABLE] and room < x.MAX_PART:
                    parts = x.parts(b"".join(part[x.PART_HEADER.size:] for part in parts), room)
                self._answer = parts

    def select(self, value, now):
        """Which part of the answer comes next. False: there is no such part."""
        with self._lock:
            self._last = now
            number = int.from_bytes(value)
            if len(value) != 2 or number >= (1 if self._answer is None else len(self._answer)):
                return False
            self._selected = number
            return True

    def read(self, offset, now):
        """The selected part of the answer, from this byte on. Empty if it isn't ready yet, and None if there is no such byte."""
        with self._lock:
            self._last = now
            value = b"" if self._answer is None else self._answer[self._selected]
            return value[offset:] if offset <= len(value) else None

    def is_gone(self, now):
        return now - self._last > FORGET


class Receiver:
    """act: what to do with a whole message; returns the parts of the answer. work: runs a function on another thread, because checking 500
    tokens takes a while."""

    def __init__(self, act, work):
        self._act, self._work, self._phones = act, work, {}

    def connection(self, phone, now):
        """For one thread."""
        self._phones = {name: each for name, each in self._phones.items() if name == phone or not each.is_gone(now)}
        return self._phones.setdefault(phone, Connection(self._act, self._work, now))
