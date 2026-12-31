"""Bluetooth of the Game Master on a Mac: starts mac/Helper.swift, tells it what to announce, and answers the phones."""
import base64
import json
import shutil
import socket
import tempfile
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import codes  # noqa: F401  first: it makes the demo's modules findable
from receiver import Receiver

import mac_ble
from mac_ble import BleError

REQUEST_TIME = 10
SOURCE = Path(__file__).resolve().parent / "mac" / "Helper.swift"
APP = SOURCE.parent / "build" / "CTF Game Master Bluetooth.app"
INFO = {**mac_ble.INFO, "CFBundleIdentifier": "nl.pe1mew.ctfnext.bluetooth", "CFBundleName": "CTF Game Master Bluetooth",
        "NSBluetoothAlwaysUsageDescription": "The Game Master uses Bluetooth to let leaders join and to receive tokens."}
STATES = {"off": "Bluetooth is off on this Mac", "unsupported": "this Mac has no Bluetooth", "starting": "Bluetooth is starting",
          "asking": "macOS asks whether 'CTF Game Master Bluetooth' may use Bluetooth: choose Allow",
          "denied": "'CTF Game Master Bluetooth' may not use Bluetooth. Allow it in System Settings, Privacy & Security, Bluetooth"}


def launch(path):
    mac_ble.launch(path, SOURCE, APP, INFO)


class Link:
    """The helper. It starts at the first request, again if it stopped, and stops when this is closed. For several threads."""

    def __init__(self, act, start=launch, clock=time.monotonic):
        """act: see Receiver."""
        self._start, self._clock, self._socket, self._id, self._answers, self._closed = start, clock, None, 0, {}, False
        self._workers = ThreadPoolExecutor(2)
        self._receiver = Receiver(act, self._work)
        self._one, self._sending, self._news = threading.Lock(), threading.Lock(), threading.Condition()

    def _work(self, task):
        self._workers.submit(task)

    def close(self):
        """What came in completely is still saved."""
        with self._news:
            current, self._socket, self._closed = self._socket, None, True
        if current:
            try:
                current.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass  # it had stopped already
        self._workers.shutdown()

    # --- to the helper

    def _open(self):
        folder = tempfile.mkdtemp(prefix="ctf")  # only this user can get in
        try:
            with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as server:
                server.bind(f"{folder}/s")
                server.listen(1)
                server.settimeout(mac_ble.START_TIME)
                self._start(f"{folder}/s")
                try:
                    current = server.accept()[0]
                except TimeoutError:
                    raise BleError("the Bluetooth helper did not start") from None
        finally:
            shutil.rmtree(folder, ignore_errors=True)
        current.settimeout(None)
        with self._news:
            if self._closed:
                current.close()
                raise BleError("Bluetooth was closed")
            self._socket = current
        threading.Thread(target=self._listen, args=(current,), daemon=True).start()
        return current  # self._socket can be empty again by now

    def _send(self, current, values):
        with self._sending:
            current.sendall(json.dumps(values).encode() + b"\n")

    def request(self, command, **values):
        with self._one:
            if self._closed:
                raise BleError("Bluetooth was closed")
            current = self._socket or self._open()
            self._id += 1
            number = self._id
            try:
                self._send(current, {"id": number, "command": command, **values})
            except OSError:
                self._lost(current)
            with self._news:
                self._news.wait_for(lambda: number in self._answers or self._socket is not current, REQUEST_TIME)
                answer = self._answers.pop(number, None)
                self._answers.clear()  # of requests that were given up
                if answer is None:
                    raise BleError("the Bluetooth helper stopped" if self._socket is not current else "Bluetooth: no answer in time")
        if "error" in answer:
            raise BleError(f"Bluetooth: {answer['error']}")
        return answer

    def qr(self, text):
        """Rows of 0 and 1, where 1 is dark."""
        rows = self.request("qr", text=text)["rows"]
        if not rows:
            raise BleError("the code could not be drawn")
        return rows

    def announce(self, uuid):
        """Let phones find this Mac, or not if uuid is empty. Repeat this every few seconds: then it goes on after Bluetooth was off. Returns
        what is wrong, or nothing if phones can connect."""
        now = self.request("announce", uuid=uuid)
        if now["state"] != "on":
            return STATES.get(now["state"], now["state"])
        return "" if now["announcing"] or not uuid else now["problem"] or STATES["starting"]

    # --- from the helper

    def _lost(self, current):
        with self._news:
            if self._socket is current:
                self._socket = None
            self._news.notify_all()

    def _listen(self, current):
        try:
            with current, current.makefile("rb") as lines:
                for line in lines:
                    values = json.loads(line)
                    if "ask" in values:
                        self._send(current, {"ask": values["ask"], **self._phone(values)})
                    else:
                        with self._news:
                            self._answers[values["id"]] = values
                            self._news.notify_all()
        except (OSError, ValueError):
            pass  # the helper stopped
        finally:
            self._lost(current)

    def _phone(self, values):
        """One read or write of a phone."""
        now, data = self._clock(), base64.b64decode(values["data"])
        connection = self._receiver.connection(values["phone"], now)
        if values["what"] == "read":
            value = connection.read(values["offset"], now)
            return {"good": False} if value is None else {"good": True, "data": base64.b64encode(value).decode()}
        return {"good": connection.write(data, now, values["room"]) if values["what"] == "message" else connection.select(data, now)}
