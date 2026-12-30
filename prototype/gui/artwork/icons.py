"""Draws the icons of the tabs in the style of the animals: solid shapes in one colour, on a grid of 100 by 100.

    python3 icons.py          writes icons/<name>.svg for each tab, icons/examples.png, and the drawings for the app

Shapes may not overlap: with the even-odd rule, the part they share would be a hole.
"""
from math import asin, cos, degrees, radians, sin, tan

import cairo

from animals import APP, DARK_ANIMAL, DARK_TEXT, HERE, TEAMS, both, box, circle, shape, symmetric, text


def arc(x, y, r, start, end):
    """Along a circle, from the point where the path is now. In degrees, clockwise from the right."""
    out, steps = "", max(1, round(abs(end - start) / 60))
    step = radians((end - start) / steps)
    k = 4 / 3 * tan(step / 4) * r
    for i in range(steps):
        a = radians(start) + i * step
        b = a + step
        out += (f"C{x + r * cos(a) - k * sin(a):.2f} {y + r * sin(a) + k * cos(a):.2f} {x + r * cos(b) + k * sin(b):.2f} "
                f"{y + r * sin(b) - k * cos(b):.2f} {x + r * cos(b):.2f} {y + r * sin(b):.2f} ")
    return out


def at(x, y, r, angle):
    return f"{x + r * cos(radians(angle)):.2f} {y + r * sin(radians(angle)):.2f} "


def band(x, y, inside, outside, start, end):
    return "M" + at(x, y, outside, start) + arc(x, y, outside, start, end) + "L" + at(x, y, inside, end) + arc(x, y, inside, end, start) + "Z"


def card(left, top, right, bottom, r=0):
    if not r:
        return f"M{left} {top} L{right} {top} L{right} {bottom} L{left} {bottom} Z"
    return (f"M{left + r} {top} L{right - r} {top} " + arc(right - r, top + r, r, -90, 0) + f"L{right} {bottom - r} "
            + arc(right - r, bottom - r, r, 0, 90) + f"L{left + r} {bottom} " + arc(left + r, bottom - r, r, 90, 180)
            + f"L{left} {top + r} " + arc(left + r, top + r, r, 180, 270) + "Z")


def cross(r, half, tip):
    """A circle with a tick at the top, right, bottom and left."""
    a = degrees(asin(half / r))
    out = "M" + at(50, 50, r, -90 + a)
    for side, (x, y) in enumerate(((1, 0), (0, 1), (-1, 0), (0, -1))):
        start = -90 + 90 * side
        out += arc(50, 50, r, start + a, start + 90 - a)
        px, py = y * half, -x * half                       # half the tick, against the clock
        out += f"L{50 + x * tip + px} {50 + y * tip + py} L{50 + x * tip - px} {50 + y * tip - py} L" + at(50, 50, r, start + 90 + a)
    return out + "Z"


def star(x, y, r):
    return "M" + " L".join(at(x, y, r if i % 2 == 0 else r * 0.45, -90 + 36 * i) for i in range(10)) + "Z"


GRIP = degrees(asin(9 / 36))
ICONS = {
    # QR code
    "join": " ".join([card(*at_, 7) + " " + card(at_[0] + 10, at_[1] + 10, at_[2] - 10, at_[3] - 10, 2) + " "
                      + card(at_[0] + 16, at_[1] + 16, at_[2] - 16, at_[3] - 16)
                      for at_ in ((4, 4, 46, 46), (54, 4, 96, 46), (4, 54, 46, 96))]
                     + [card(x, y, x + 14, y + 14) for x, y in ((54, 54), (82, 54), (68, 68), (54, 82), (82, 82))]),
    # Magnifying glass
    "check": " ".join(["M" + at(41, 41, 36, 45 + GRIP) + arc(41, 41, 36, 45 + GRIP, 405 - GRIP)
                       + "L93 80.500 C97 84.500 97 89 93 93 C89 97 84.500 97 80.500 93 Z", circle(41, 41, 23)]),
    # Target
    "hunt": " ".join([cross(37, 6.5, 48), circle(50, 50, 24), circle(50, 50, 11)]),
    # Tray with an arrow down
    "receive": " ".join(["M41 4 L59 4 L59 34 L77 34 L50 65 L23 34 L41 34 Z",
                         symmetric("M50 95 L14 95 C8 95 5 92 5 86 L5 56 L20 56 L20 79 L50 79")]),
    # Card with an arrow up
    "hand_out": " ".join([card(17, 3, 83, 97, 10), "M50 20 L73 48 L59 48 L59 79 L41 79 L41 48 L27 48 Z"]),
    # Group
    "team": " ".join([circle(50, 29, 16), symmetric("M50 51 C32 51 24 63 24 86 L50 86"),
                      both(circle(17, 37, 11), "M17 53 C6 53 1 62 1 79 L17 79 C18 69 21 62 27 56 C24 54 21 53 17 53 Z")]),
    # Stopwatch
    "game": " ".join([card(37, 2, 63, 12, 3), circle(50, 57, 40), "M45.500 31 L54.500 31 L54.500 54 L71 66 L65.500 73.500 L45.500 59 Z"]),
    # Stack of cards, the front one with the NFC waves
    "cards": " ".join([card(5, 29, 69, 96, 8), circle(20, 62.5, 5.5), band(20, 62.5, 15, 22.5, -45, 45), band(20, 62.5, 32, 39.5, -42, 42),
                       "M29 20 L29 12 " + arc(37, 12, 8, 180, 270) + "L87 4 " + arc(87, 12, 8, -90, 0) + "L95 63 " + arc(87, 63, 8, 0, 90)
                       + "L78 71 L78 28 " + arc(70, 28, 8, 0, -90) + "Z"]),
    # Paw print: each team is an animal
    "teams": " ".join([symmetric("M50 47 C38 47 33 58 26 66 C16 77 21 93 35 93 C41 93 44 90 50 90"),
                       both("M36 7 C28 7 24 15 25 24 C26 33 31 39 37 39 C43 39 47 32 46 23 C45 14 42 7 36 7 Z",
                            "M12 33 C5 34 3 41 5 49 C7 57 13 62 19 60 C25 58 26 51 24 44 C22 37 18 32 12 33 Z")]),
    # Cup
    "result": " ".join([symmetric("M50 5 L25 5 L25 13 L6 13 C6 35 14 47 29 50 C33 57 38 61 44 63 L44 78 L31 78 C27 78 25 81 25 85 L25 95 L50 95"),
                        both("M25 22 L15.500 22 C16.500 31 20 37 26.500 40 C25 34 25 28 25 22 Z"), star(50, 32, 16)]),
}
# Not a tab: for the button of hunting mode.
MOON = "M62 6 C36 10 18 30 18 54 C18 78 38 96 62 96 C74 96 84 92 92 84 C64 86 44 70 44 46 C44 30 50 16 62 6 Z"
# For the settings: back, and "this opens outside the app".
BACK = "M48 14 L57 23 L36 44 L88 44 L88 56 L36 56 L57 77 L48 86 L12 50 Z"
OUTSIDE = ("M14 22 L46 22 L46 34 L26 34 L26 76 L68 76 L68 56 L80 56 L80 88 L14 88 Z "
           "M56 10 L90 10 L90 44 L78 44 L78 30.5 L47 61.5 L38.5 53 L69.5 22 L56 22 Z")
ORDER = ("join", "hunt", "receive", "hand_out", "team", "check", "game", "cards", "teams", "result")


def examples(file):
    """Each icon large and as small as on a tab, on the background of a team and of the Game Master, light and dark."""
    cell, across = 200, 5
    surface = cairo.ImageSurface(cairo.FORMAT_RGB24, cell * across, 4 * 260)
    to = cairo.Context(surface)
    for number, name in enumerate(ORDER):
        light, night, _ = TEAMS[(0, 1, 2, 5, 1)[number % 5]]
        for dark in (False, True):
            x, y = number % across * cell, (number // across + 2 * dark) * 260
            back = (night if dark else light) if number < 5 else "#1E1E1E" if dark else "#FFFFFF"
            ink = "#FFFFFF" if number < 5 else "#111111"
            box(to, x, y, cell, 260, back)
            shape(to, ICONS[name], x + 40, y + 25, 120, DARK_ANIMAL if dark else ink)
            text(to, x + cell / 2, y + 182, 20, DARK_TEXT if dark else ink, name.replace("_", " ").capitalize())
            shape(to, ICONS[name], x + 50, y + 200, 40, DARK_ANIMAL if dark else ink)
            shape(to, ICONS[name], x + 122, y + 208, 24, DARK_ANIMAL if dark else ink)
    surface.write_to_png(str(file))


if __name__ == "__main__":
    out = HERE / "icons"
    out.mkdir(exist_ok=True)
    for name, path in {**ICONS, "moon": MOON, "back": BACK, "outside": OUTSIDE}.items():
        (out / f"{name}.svg").write_text(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100"><path fill-rule="evenodd" d="{path}"/></svg>\n')
        (APP / f"ic_{name}.xml").write_text(
            '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp"\n'
            '    android:viewportWidth="100" android:viewportHeight="100">\n    <!-- Made by artwork/icons.py -->\n'
            f'    <path android:fillColor="#FFFFFF" android:fillType="evenOdd" android:pathData="{path}" />\n</vector>\n')
    examples(out / "examples.png")
