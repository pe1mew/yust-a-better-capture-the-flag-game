"""Tests the Mac's window and Bluetooth link, with the app's own code as the phone and a pretended helper.

Run on a Mac: test_mac.py <path to a JDK>. Needs no reader, card or phone, and doesn't touch the real key file.
"""
import base64
import json
import socket
import sys
import tempfile
import threading
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
sys.path.insert(0, str(Path(__file__).resolve().parent))

from test_demo import Phone, SimLink, expect, give_tokens  # noqa: E402
import mac_app  # noqa: E402
import mac_ble  # noqa: E402
import messages  # noqa: E402

PACKET = 100


class PretendHelper:
    """Answers like mac/Helper.swift, with a SimLink to the phone's code instead of Bluetooth."""

    def __init__(self, phone):
        self.phone, self.link, self.cut, self.near, self.sizes = phone, None, None, False, []
        self.stops = False

    def start(self, path):
        self.socket = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.socket.connect(path)
        threading.Thread(target=self.run, daemon=True).start()

    def run(self):
        lines = self.socket.makefile("rb")
        for line in lines:
            if self.stops:
                lines.close()
                self.socket.close()
                return
            request = json.loads(line)
            try:
                answer = self.answer(request)
            except (ConnectionError, messages.MessageError) as exc:
                answer = {"error": f"broken: {exc}"}
            # A late answer to an older request must be ignored.
            late = {"id": request["id"] - 1, "error": "late"}
            for reply in (late, {"id": request["id"], **answer}):
                self.socket.sendall(json.dumps(reply).encode() + b"\n")

    def answer(self, request):
        data = base64.b64decode(request.get("data", ""))
        match request["command"]:
            case "qr":
                self.text = request["text"]
                return {"rows": ["101", "010", "101"]}
            case "state":
                return {"state": "on"}
            case "found":
                return {"phone": "a phone" if self.near else None}
            case "connect":
                self.phone._say("connect")
                self.link, self.cut = SimLink(self.phone, cut=self.cut), None
            case "services":
                return {"size": PACKET}
            case "select":
                self.part = self.link.read_chunk(int.from_bytes(data))
            case "read":
                return {"data": base64.b64encode(self.part).decode()}
            case "answer":
                self.sizes.append(len(data))
                self.link.write_answer(data)
                self.near = not self.link.answer.startswith("done")  # then the phone stops announcing itself
        return {}


def wait(window, done, seconds=20):
    deadline = time.monotonic() + seconds
    while not done() and time.monotonic() < deadline:
        window.update()
        time.sleep(0.01)
    window.update()
    return done()


def main(folder):
    phone = Phone(folder)
    helper = PretendHelper(phone)
    window = mac_app.Window(Path(folder) / "keys" / "keys.json", mac_ble.Mac(helper.start))
    log = lambda: window.log.get("1.0", "end")  # noqa: E731
    idle = lambda: str(window.buttons["show"]["state"]) == "normal"  # noqa: E731
    master = window.master_core

    expect("only Create keys works at first",
           [n for n, b in window.buttons.items() if str(b["state"]) == "normal"] == ["create"])
    window.buttons["create"].invoke()
    expect("after that the others work", idle() and str(window.buttons["create"]["state"]) == "disabled")
    window.link.insert(0, "example.org/ctf")
    window.save_link()
    expect("the link is saved", master.found_url() == "https://example.org/ctf")

    window.buttons["hunter"].invoke()
    expect("the QR is on screen and the buttons wait", window.dialog.winfo_exists() and not idle())
    window.dialog.children["!button"].invoke()
    expect("closing the QR stops waiting", wait(window, idle) and "Closed before a phone joined" in log())

    window.buttons["hunter"].invoke()
    setup = json.loads(helper.text)
    expect("the QR holds the setup", setup["ctfdemo"] == 5 and setup["role"] == messages.HUNTER)
    mac_app.RETRY_TIME = 0.1
    phone._say(f"join {setup['mk']} {setup['inv']} {setup['role']}")
    helper.cut, helper.near = 3, True
    expect("the phone joins, also after a broken connection", wait(window, idle)
           and "could not join yet" in log() and "Phone joined as hunter" in log())
    expect("the QR closes by itself", not window.dialog.winfo_exists())
    expect("answers fit in one packet", 0 < max(helper.sizes) <= PACKET, max(helper.sizes))

    give_tokens(phone, master, 3)
    phone._say(f"handin {setup['mk']}")
    helper.cut, helper.near = 2, True
    window.buttons["receive"].invoke()
    expect("a hand-in that breaks off is reported", wait(window, idle) and "STOPPED: Bluetooth: broken" in log())
    expect("and nothing is lost", phone.ask("count") == "3")
    window.buttons["receive"].invoke()
    expect("the next try counts the tokens once", wait(window, idle) and master.score() == (0, 3)
           and log().count(": counted") == 3 and phone.ask("count") == "0")
    expect("the window shows the score", "captured: 3" in window.keys_label["text"])

    helper.stops = True
    window.buttons["receive"].invoke()
    expect("a helper that stopped is reported", wait(window, idle) and "helper stopped" in log())

    window.quit_app()
    print("ALL PASSED (mac)")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as folder:
        main(folder)
