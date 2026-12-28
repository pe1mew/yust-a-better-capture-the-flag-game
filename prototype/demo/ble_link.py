"""Bluetooth side of the Master: find a phone that has a message for it, and connect.

Talks to BlueZ, the Bluetooth service of Linux, over D-Bus. No pairing is needed: the messages
are encrypted by the app itself.
"""
import struct
import time

import gi

gi.require_version("Gio", "2.0")
from gi.repository import Gio, GLib  # noqa: E402

SERVICE = "7c9e0001-5a1d-4c3b-9f27-c7fde3000001"
SELECT = "7c9e0002-5a1d-4c3b-9f27-c7fde3000001"
DATA = "7c9e0003-5a1d-4c3b-9f27-c7fde3000001"
ANSWER = "7c9e0004-5a1d-4c3b-9f27-c7fde3000001"
BLUEZ = "org.bluez"

# Waiting times in seconds, as agreed in PROTOCOL.md.
CONNECT_TIME = 30
SERVICES_TIME = 15  # for the phone to show its services
REQUEST_TIME = 10  # for one read or write
EXCHANGE_TIME = 60  # for the whole exchange, once connected
RETRY_TIME = 2  # before connecting again after a failure


class BleError(Exception):
    pass


class Bluez:
    def __init__(self):
        self.bus = Gio.bus_get_sync(Gio.BusType.SYSTEM)
        self.adapter = next((p for p, i in self.objects().items() if "org.bluez.Adapter1" in i), None)
        if self.adapter is None:
            raise BleError("this computer has no Bluetooth")
        if not self.objects()[self.adapter]["org.bluez.Adapter1"]["Powered"]:
            raise BleError("Bluetooth is off on this computer; switch it on and try again")

    def call(self, path, interface, method, args=None, timeout=REQUEST_TIME):
        try:
            result = self.bus.call_sync(BLUEZ, path, interface, method, args, None,
                                        Gio.DBusCallFlags.NONE, int(timeout * 1000))
        except GLib.Error as exc:
            Gio.DBusError.strip_remote_error(exc)
            raise BleError(f"Bluetooth: {exc.message}") from None
        return result.unpack() if result else ()

    def objects(self):
        return self.call("/", "org.freedesktop.DBus.ObjectManager", "GetManagedObjects")[0]

    def find_phone(self, seconds, stopped=lambda: False):
        """Path of the nearest phone with a message for us, or None. Gives up early when stopped()."""
        adapter = "org.bluez.Adapter1"
        filters = {"UUIDs": GLib.Variant("as", [SERVICE]), "Transport": GLib.Variant("s", "le")}
        self.call(self.adapter, adapter, "SetDiscoveryFilter", GLib.Variant("(a{sv})", (filters,)))
        self.call(self.adapter, adapter, "StartDiscovery")
        try:
            deadline = time.monotonic() + seconds
            while time.monotonic() < deadline and not stopped():
                # RSSI is only there for devices that are heard now, not for remembered ones.
                found = [(d["RSSI"], path) for path, i in self.objects().items()
                         if (d := i.get("org.bluez.Device1")) and "RSSI" in d and SERVICE in d.get("UUIDs", [])]
                if found:
                    return max(found)[1]
                time.sleep(0.3)
            return None
        finally:
            try:
                self.call(self.adapter, adapter, "StopDiscovery")
            except BleError:
                pass  # already stopped


class PhoneLink:
    """An open connection to one phone. Use as a context manager."""

    def __init__(self, bluez, path):
        self.bluez, self.path = bluez, path

    def __enter__(self):
        try:
            self.bluez.call(self.path, "org.bluez.Device1", "Connect", timeout=CONNECT_TIME)
            deadline = time.monotonic() + SERVICES_TIME
            while True:
                objects = self.bluez.objects()
                if objects.get(self.path, {}).get("org.bluez.Device1", {}).get("ServicesResolved"):
                    break
                if time.monotonic() > deadline:
                    raise BleError("the phone did not show its services")
                time.sleep(0.1)
            found = {i["org.bluez.GattCharacteristic1"]["UUID"]: (path, i["org.bluez.GattCharacteristic1"])
                     for path, i in objects.items()
                     if path.startswith(self.path + "/") and "org.bluez.GattCharacteristic1" in i}
            if not {SELECT, DATA, ANSWER} <= found.keys():
                raise BleError("this is not a phone with the demo app")
            self.paths = {uuid: path for uuid, (path, _) in found.items()}
            # A write can carry the connection's MTU minus 3; 23 is the minimum MTU.
            self.answer_size = min(found[ANSWER][1].get("MTU", 23) - 3, 500)
            self.deadline = time.monotonic() + EXCHANGE_TIME
            return self
        except BleError:
            self.__exit__()
            raise

    def __exit__(self, *_):
        # Forget the phone: it uses a new address every time.
        for path, interface, method, args in (
                (self.path, "org.bluez.Device1", "Disconnect", None),
                (self.bluez.adapter, "org.bluez.Adapter1", "RemoveDevice", GLib.Variant("(o)", (self.path,)))):
            try:
                self.bluez.call(path, interface, method, args)
            except BleError:
                pass

    def _check_time(self):
        if time.monotonic() > self.deadline:
            raise BleError("the phone took too long")

    def _write(self, uuid, data):
        self._check_time()
        options = {"type": GLib.Variant("s", "request")}  # wait until the phone confirms
        self.bluez.call(self.paths[uuid], "org.bluez.GattCharacteristic1", "WriteValue",
                        GLib.Variant("(aya{sv})", (data, options)))

    def read_chunk(self, number):
        self._write(SELECT, struct.pack(">H", number))
        return bytes(self.bluez.call(self.paths[DATA], "org.bluez.GattCharacteristic1", "ReadValue",
                                     GLib.Variant("(a{sv})", ({},)))[0])

    def write_answer(self, data):
        self._write(ANSWER, data)
