"""Bluetooth side of the Master on a Mac. It offers the same as ble_link.py does on Linux, plus QR codes.

The work is done by a small helper app, mac/Helper.swift, which is built here when needed. That takes Apple's
command line tools (xcode-select --install), but no extra Python packages.
"""
import base64
import hashlib
import json
import plistlib
import shutil
import socket
import struct
import subprocess
import tempfile
import threading
import time
from pathlib import Path

# Waiting times in seconds, as agreed in PROTOCOL.md. The same as in ble_link.py.
CONNECT_TIME = 30
SERVICES_TIME = 15  # for the phone to show its services
REQUEST_TIME = 10  # for one read or write
EXCHANGE_TIME = 60  # for the whole exchange, once connected
RETRY_TIME = 2  # before connecting again after a failure

PERMISSION_TIME = 60  # for the user to answer when macOS asks for permission
START_TIME = 15  # for the helper to start

SOURCE = Path(__file__).resolve().parent / "mac" / "Helper.swift"
APP = SOURCE.parent / "build" / "CTF demo Bluetooth.app"
INFO = {
    "CFBundleIdentifier": "nl.pe1mew.ctfdemo.bluetooth",
    "CFBundleName": "CTF demo Bluetooth",
    "CFBundleExecutable": "helper",
    "CFBundlePackageType": "APPL",
    "CFBundleShortVersionString": "1.0",
    "LSUIElement": True,
    "NSBluetoothAlwaysUsageDescription": "The Master uses Bluetooth to let phones join and to receive their tokens.",
}


class BleError(Exception):
    pass


def build(source=SOURCE, app=APP, info=INFO):
    """Build a helper, unless it is up to date: macOS asks for permission again after every build."""
    wanted = hashlib.sha256(source.read_bytes() + json.dumps(info, sort_keys=True).encode()).hexdigest()
    stamp = app.parent / "source.sha256"
    if app.exists() and stamp.exists() and stamp.read_text() == wanted:
        return
    shutil.rmtree(app, ignore_errors=True)
    (app / "Contents" / "MacOS").mkdir(parents=True)
    (app / "Contents" / "Info.plist").write_bytes(plistlib.dumps(info))
    for command in (["swiftc", "-O", "-swift-version", "5", "-o", app / "Contents" / "MacOS" / "helper", source],
                    ["codesign", "--force", "--sign", "-", app]):
        try:
            result = subprocess.run(command, capture_output=True, text=True)
        except FileNotFoundError:
            raise BleError("Apple's command line tools are missing: run xcode-select --install") from None
        if result.returncode:
            raise BleError(f"the Bluetooth helper could not be built: {result.stderr.strip()[-500:]}")
    stamp.write_text(wanted)


def launch(path, source=SOURCE, app=APP, info=INFO):
    build(source, app, info)
    result = subprocess.run(["open", "-n", "-g", app, "--args", path], capture_output=True, text=True)
    if result.returncode:
        raise BleError(f"the Bluetooth helper did not start: {result.stderr.strip()}")


class Mac:
    """The helper. It starts at the first request, and stops when this is closed."""

    def __init__(self, start=launch):
        self._start, self._socket, self._buffer, self._id = start, None, b"", 0
        self._lock = threading.Lock()

    def _open(self):
        folder = tempfile.mkdtemp(prefix="ctf")  # only this user can get in
        try:
            with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as server:
                server.bind(f"{folder}/s")
                server.listen(1)
                server.settimeout(START_TIME)
                self._start(f"{folder}/s")
                try:
                    self._socket = server.accept()[0]
                except TimeoutError:
                    raise BleError("the Bluetooth helper did not start") from None
        finally:
            shutil.rmtree(folder, ignore_errors=True)

    def close(self):
        current, self._socket, self._buffer = self._socket, None, b""
        if current:
            current.close()

    def request(self, command, timeout=REQUEST_TIME, **values):
        with self._lock:
            if self._socket is None:
                self._open()
            self._id += 1
            deadline = time.monotonic() + timeout
            try:
                self._socket.settimeout(timeout)
                self._socket.sendall(json.dumps({"id": self._id, "command": command, **values}).encode() + b"\n")
                while True:
                    line, found, rest = self._buffer.partition(b"\n")
                    if found:
                        self._buffer = rest
                        answer = json.loads(line)
                        if answer["id"] == self._id:  # otherwise a late answer to a request that was given up
                            break
                        continue
                    self._socket.settimeout(max(0.01, deadline - time.monotonic()))
                    data = self._socket.recv(65536)
                    if not data:
                        raise ConnectionError
                    self._buffer += data
            except TimeoutError:
                raise BleError("Bluetooth: no answer in time") from None
            except OSError:
                self.close()
                raise BleError("the Bluetooth helper stopped; try again") from None
        if "error" in answer:
            raise BleError(f"Bluetooth: {answer['error']}")
        return answer

    def qr(self, text):
        """The QR code as rows of "0" and "1", where 1 is dark. The first request may have to build the helper."""
        return self.request("qr", text=text)["rows"]

    def ready(self, say=lambda text: None, stopped=lambda: False):
        """Wait until Bluetooth can be used. The first time, macOS asks the user for permission."""
        deadline, told = time.monotonic() + PERMISSION_TIME, False
        while not stopped():
            state = self.request("state")["state"]
            if state == "on":
                return
            if state == "off":
                raise BleError("Bluetooth is off on this computer; switch it on and try again")
            if state == "unsupported":
                raise BleError("this computer has no Bluetooth")
            if state == "denied":
                raise BleError("'CTF demo Bluetooth' may not use Bluetooth. Allow it in System Settings, "
                               "Privacy & Security, Bluetooth, and start the Master again")
            if state == "asking" and not told:
                say("macOS asks whether 'CTF demo Bluetooth' may use Bluetooth: choose Allow")
                told = True
            if time.monotonic() > deadline:
                raise BleError("Bluetooth is not ready; was the question about permission answered?")
            time.sleep(0.3)

    def find_phone(self, seconds, stopped=lambda: False):
        """The nearest phone with a message for us, or None. Gives up early when stopped()."""
        self.request("scan")
        try:
            deadline = time.monotonic() + seconds
            while time.monotonic() < deadline and not stopped():
                phone = self.request("found")["phone"]
                if phone:
                    return phone
                time.sleep(0.3)
            return None
        finally:
            try:
                self.request("stop")
            except BleError:
                pass  # already stopped


class PhoneLink:
    """An open connection to one phone. Use as a context manager."""

    def __init__(self, mac, phone):
        self.mac, self.phone = mac, phone

    def __enter__(self):
        try:
            self.mac.request("connect", CONNECT_TIME, phone=self.phone)
            self.answer_size = min(self.mac.request("services", SERVICES_TIME)["size"], 500)
            self.deadline = time.monotonic() + EXCHANGE_TIME
            return self
        except BleError:
            self.__exit__()
            raise

    def __exit__(self, *_):
        try:
            self.mac.request("disconnect")
        except BleError:
            pass

    def _request(self, command, data=None):
        if time.monotonic() > self.deadline:
            raise BleError("the phone took too long")
        values = {} if data is None else {"data": base64.b64encode(data).decode()}
        return self.mac.request(command, **values)

    def read_chunk(self, number):
        self._request("select", struct.pack(">H", number))
        return base64.b64decode(self._request("read")["data"])

    def write_answer(self, data):
        self._request("answer", data)
