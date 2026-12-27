#!/usr/bin/env python3
"""Show or switch the ACR1252U's beeps: reader_sound.py status|off|on

The reader stores the setting itself, so it survives unplugging and applies on any computer.
Needs the driver to allow reader commands (see README). Doesn't touch any card.
ACS API manual v1.17, sections 5.4.5 and 5.4.6.
"""
import sys

from smartcard.Exceptions import SmartcardException
from smartcard.scard import SCARD_CTL_CODE, SCARD_LEAVE_CARD, SCARD_SHARE_DIRECT
from smartcard.System import readers

BEEPS = 0x38  # bit 3: card placed, bit 4: card removed, bit 5: power on; other bits are the LEDs


def behaviour(conn, value=None):
    """Read the LED and beep setting, or store a new one. Returns the setting."""
    command = [0xE0, 0x00, 0x00, 0x21] + ([0x00] if value is None else [0x01, value])
    reply = conn.control(SCARD_CTL_CODE(1), command)
    if len(reply) != 6 or reply[:5] != [0xE1, 0x00, 0x00, 0x00, 0x01]:
        sys.exit(f"Unexpected reply from the reader: {bytes(reply).hex(' ')}")
    return reply[5]


def main(action):
    picc = next((r for r in readers() if "ACR1252" in str(r) and "PICC" in str(r)), None)
    if picc is None:
        sys.exit("No ACR1252U found")
    conn = picc.createConnection()
    conn.connect(mode=SCARD_SHARE_DIRECT, disposition=SCARD_LEAVE_CARD)
    try:
        current = behaviour(conn)
        print(f"Setting: {current:02X} (beeps {'on' if current & BEEPS else 'off'})")
        if action != "status":
            wanted = current | BEEPS if action == "on" else current & ~BEEPS
            behaviour(conn, wanted)
            current = behaviour(conn)
            if current != wanted:
                sys.exit(f"FAILED: setting is {current:02X}, expected {wanted:02X}")
            print(f"Changed: {current:02X} (beeps {action})")
    except SmartcardException as exc:
        sys.exit(f"The driver refused the command; reader commands may not be enabled (see README): {exc}")
    finally:
        conn.disconnect()


if __name__ == "__main__":
    if len(sys.argv) != 2 or sys.argv[1] not in ("status", "off", "on"):
        sys.exit(f"usage: {sys.argv[0]} status|off|on")
    main(sys.argv[1])
