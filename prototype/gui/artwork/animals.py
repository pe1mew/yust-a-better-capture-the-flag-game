"""Draws the team animals as silhouettes: one solid shape in one colour, on a grid of 100 by 100.

    python3 animals.py        writes an SVG for each animal, examples.png, and the drawings for the app

Each animal is one path with the even-odd rule: a shape inside another one is a hole. Android can use that path as it is.
"""
import re
from pathlib import Path

import cairo

HERE = Path(__file__).parent
APP = HERE.parent / "android/app/src/main/res/drawable"


def mirror(path):
    """The same path, from left to right. Only for absolute M, L, C and Z."""
    x = [True]

    def swap(match):
        x[0] = not x[0]
        return match.group() if x[0] else f"{100 - float(match.group()):g}"
    return re.sub(r"-?\d+(\.\d+)?", swap, path)


def circle(x, y, r):
    k = r * 0.5523
    return (f"M{x - r:g} {y:g} C{x - r:g} {y - k:g} {x - k:g} {y - r:g} {x:g} {y - r:g} C{x + k:g} {y - r:g} {x + r:g} {y - k:g} {x + r:g} {y:g} "
            f"C{x + r:g} {y + k:g} {x + k:g} {y + r:g} {x:g} {y + r:g} C{x - k:g} {y + r:g} {x - r:g} {y + k:g} {x - r:g} {y:g} Z")


def both(*paths):
    return " ".join(p + " " + mirror(p) for p in paths)


def symmetric(half):
    """Closes a left half, drawn from the middle at the top to the middle at the bottom, with its mirror image."""
    parts = [(c, [float(v) for v in n.split()]) for c, n in re.findall(r"([MLC])([^MLC]*)", half)]
    points = [parts[0][1]]
    back = []
    for command, n in parts[1:]:
        pairs = [n[k:k + 2] for k in range(0, len(n), 2)]
        for k in range(0, len(pairs), 3 if command == "C" else 1):
            piece = pairs[k:k + (3 if command == "C" else 1)]
            back.append((command, [points[-1]] + piece))
            points.append(piece[-1])
    out = half
    for command, piece in reversed(back):
        out += f" {command}" + " ".join(f"{100 - x:g} {y:g}" for x, y in reversed(piece[:-1]))
    return out + " Z"


FOX = " ".join([
    # round forehead, ears at the sides, wide cheeks and a long muzzle
    symmetric("M50 20 C45 20 40 21 36 23.500 L13 3 C9 17 11 31 18 41 L3 58 C20 62 32 71 37 84 C39 92 44 96 50 96"),
    both("M17.500 13 C16.500 22 18 29 21.500 35 C24 32 26.500 29.500 29 27.500 Z",        # inside of the ears
         "M12 56.500 L29 46.500 C37 42.500 44.500 48 44.500 57 L46.500 84 C45.500 85.500 43 86 41.500 84.500 C37 70 27 61 12 56.500 Z",  # patches
         circle(32.5, 56.5, 4.8)),                                                   # eyes, solid again
])

OWL = " ".join([
    # body with ear tufts, then the feet
    "M17 5 C26 12 37 15 50 15 C63 15 74 12 83 5 C86 14 86 22 84 30 C89 40 91 52 88 64 C85 78 76 88 65 91 C68 92 69 94 68 96 L54 96 C53 94 53 93 54 92 L46 92 C47 93 47 94 46 96 L32 96 C31 94 32 92 35 91 "
    "C24 88 15 78 12 64 C9 52 11 40 16 30 C14 22 14 14 17 5 Z",
    both(circle(33, 36, 14), circle(34.5, 36, 7),                                   # large round eyes
         "M20 56 C20 68 24 77 32 83 C28 75 26 66 26 57 C24 57 22 57 20 56 Z"),       # wings
    "M50 42 L56 51 L50 60 L44 51 Z",                                                # beak
])

FROG = " ".join([
    symmetric("M50 28 C48.5 28 47.5 28 46 28.5 C44 21 38 16 30 16 C18 16 10 28 14 40 C9 45 6 53 6 62 C6 78 26 88 50 88"),
    both(circle(30, 33, 10), circle(30, 33, 5), circle(45, 53, 1.8)),
    "M15 61 C28 73 72 73 85 61 C78 83 22 83 15 61 Z",
])

TIGER = " ".join([
    symmetric("M50 36 L46.5 16 L41 16.5 L42 31 L35 18 C30 11 24 7 16 9 C6 14 6 30 12 38 C10.5 42 10 47 10 51 L27 58 L10.5 61 "
              "C11 65 12 68 13 71 L30 71 L17 79 C24 89 36 94 50 94"),
    both(circle(20, 22, 5), "M27 48 C30 41 40 42 42 51 C38 55 30 54 27 48 Z"),
    "M41 65 C44 63 56 63 59 65 C59 70 54 73 51.500 74 L51.500 78 C55 82 61 81 64 78 C62 86 54 87 50 83 C46 87 38 86 36 78 "
    "C39 81 45 82 48.500 78 L48.500 74 C46 73 41 70 41 65 Z",
])

BEAR = " ".join([
    symmetric("M50 18 C42 18 36 19 31 22 C27 11 13 11 9 21 C6 30 11 37 17 39 C12 46 10 54 10 61 C10 81 28 92 50 92"),
    both(circle(20, 26, 5), circle(33, 50, 4.5)),
    "M50 56 C62 56 69 62 69 71 C69 80 61 86 50 86 C39 86 31 80 31 71 C31 62 39 56 50 56 Z",
    "M41 63 C44 60 56 60 59 63 C60 68 54 71 51.500 72 L51.500 79 L48.500 79 L48.500 72 C46 71 40 68 41 63 Z",
])

WOLF = " ".join([  # only straight lines and sharp corners, against the round fox
    symmetric("M50 18 L43 20 L21 2 L16 33 L8 45 L12 48 L3 60 L14 66 L13 74 L26 79 L38 96 L50 98"),
    both("M25 13 L22.500 32 L35 25 Z"),                                              # inside of the ears
    symmetric("M50 55 L45 45 L33 37 L20 46 L15 57 L23 61 L22 67 L32 71 L42 89 L50 91"),  # light face below a dark mask
    both("M26 50 L40 57 L37.500 61.500 L30 58.500 Z"),                                # slanted eyes, solid again
    "M40 72 L45 70 L55 70 L60 72 L52 81 L52 86 L48 86 L48 81 Z",                    # nose
])

BEE = " ".join([
    symmetric("M50 12 C47 12 45 12.5 43 14 C41 9 37 6 32 4 C29 4 29 8 31.5 8.5 C36 10 38 12 39.5 17 C37 24 41 30 50 30"),
    both(circle(44.5, 21, 2.4)),
    "M34 45 C36 37 43 34 50 34 C57 34 64 37 66 45 Z",
    "M32 50 L68 50 C70 54 70 58 69.500 62 L30.500 62 C30 58 30 54 32 50 Z",
    "M31.500 67 L68.500 67 C67 72 65 76 62 80 L38 80 C35 76 33 72 31.500 67 Z",
    "M41 85 L59 85 C56 89 52 92 50 97 C48 92 44 89 41 85 Z",
    both("M29 42 C19 27 4 24 2 36 C1 47 15 55 27 54 C26 50 27 46 29 42 Z",
         "M26 59 C16 58 7 64 10 72 C13 79 24 74 28 67 C27 64 26 62 26 59 Z"),
])

RABBIT = " ".join([
    symmetric("M50 46 C47 46 45 46 43 47 C43 30 40 8 30 4 C19 4 21 32 31 52 C24 58 20 66 20 74 C20 89 34 96 50 96"),
    both("M30 13 C26 16 28 36 35 48 C39 44 38 20 30 13 Z", circle(37, 68, 4.5), "M44.5 85 L49 85 L49 91 L44.5 91 Z"),
    "M44 76 C47 74.500 53 74.500 56 76 C56 79 52 81.500 50 81.500 C48 81.500 44 79 44 76 Z",
])

EAGLE = " ".join([
    "M24 95 C20 78 12 66 12 46 C12 22 31 7 52 7 C68 7 80 15 84 27 C93 30 98 39 96 53 C95 59 91 59 90 55 C88 49 84 47 77 48 "
    "C71 49 67 51 65 55 C67 63 73 69 81 74 L70 76 L76 86 L63 83 L64 95 L53 87 L47 97 L38 87 Z",
    "M54 25 L73 31 C71 39 60 39 54 25 Z",
    "M79 24 C74 31 74 39 77 45 L80.500 44.500 C78 39 78 32 82 26 Z",
])

HEDGEHOG = " ".join([
    "M94 70 C97 74 94 78 90 78 C85 79 81 81 76 83 L76 90 L63 90 L62 84 L42 84 L41 90 L28 90 L28 84 L17 83 L5 80 L14 72 L3 63 "
    "L15 59 L6 47 L18 46 L14 33 L27 35 L27 20 L38 27 L44 13 L52 24 L62 14 L65 27 L77 23 L75 37 C84 45 89 58 94 70 Z",
    circle(79, 58, 3.6),
    "M66 36 C57 50 58 68 68 80 L72 79 C62 67 62 52 69 40 Z",
    " ".join(f"M{x} {y} L{x + 13} {y + 5} L{x + 9} {y + 10} Z" for x, y in ((28, 43), (44, 34), (21, 60), (41, 55))),
])

SQUIRREL = " ".join([
    "M33 9 C37 13 39 17 39 22 C46 26 48 33 44 40 C54 48 59 62 56 76 C59 81 59 87 57 93 L20 93 C18 88 23 85 29 85 L33 85 "
    "C27 80 26 72 28 66 L18 62 C15 60 17 55 21 56 L31 58 C33 54 32 50 29 47 C21 48 12 46 10 40 C10 34 17 26 25 22 C26 17 29 12 33 9 Z",
    circle(27, 33, 3.2),
    "M50 62 C39 62 33 72 37 83 L41 83 C38 74 43 66 51 66 Z",
    "M64 93 C69 80 69 66 61 52 C53 36 56 11 76 7 C92 5 99 20 95 35 C91 30 83 30 81 36 C79 44 92 54 92 70 C92 85 81 93 64 93 Z",
])

TURTLE = " ".join([
    "M9 62 C9 38 23 21 42 21 C61 21 75 38 75 62 Z",
    "M42 29 L52 37 L48 50 L36 50 L32 37 Z M23 41 L29 52 L25 57 L15 57 C16 50 19 45 23 41 Z M61 41 L55 52 L59 57 L69 57 C68 50 65 45 61 41 Z",
    "M5 67 L78 67 C81 62 79 52 81 46 C83 39 92 37 96 43 C99 49 97 56 92 58 C91 68 86 76 77 78 L77 89 L61 89 L59 79 L33 79 L31 89 "
    "L15 89 L15 78 C11 76 7 72 5 67 Z",
    circle(89.5, 47, 2.4),
])

# In the order of the app.
ANIMALS = {"fox": FOX, "owl": OWL, "frog": FROG, "tiger": TIGER, "bear": BEAR, "wolf": WOLF, "bee": BEE, "rabbit": RABBIT,
           "eagle": EAGLE, "hedgehog": HEDGEHOG, "squirrel": SQUIRREL, "turtle": TURTLE}
# Light, dark, and the colour of text on the light one. See GUI-DESIGN.md, section 2.
TEAMS = (("#C62828", "#4F0D0D", "#FFFFFF"), ("#1565C0", "#0B2C5C", "#FFFFFF"), ("#2E7D32", "#0F3B16", "#FFFFFF"),
         ("#F57C00", "#6B3300", "#000000"), ("#FDD835", "#5A5200", "#000000"), ("#6A1B9A", "#33124D", "#FFFFFF"),
         ("#F48FB1", "#6B2A48", "#000000"))
DARK_TEXT = "#C8C8C8"
DARK_ANIMAL = "#A8A8A8"  # a large shape gives more light than text does


def paint(to, color):
    to.set_source_rgb(*(int(color[i:i + 2], 16) / 255 for i in (1, 3, 5)))


def shape(to, path, x, y, size, color):
    to.save()
    to.translate(x, y)
    to.scale(size / 100, size / 100)
    to.set_fill_rule(cairo.FILL_RULE_EVEN_ODD)
    for command, numbers in re.findall(r"([MLCZ])([^MLCZ]*)", path):
        n = [float(v) for v in numbers.split()]
        if command == "M":
            to.move_to(*n)
        elif command == "L":
            to.line_to(*n)
        elif command == "C":
            for i in range(0, len(n), 6):
                to.curve_to(*n[i:i + 6])
        else:
            to.close_path()
    paint(to, color)
    to.fill()
    to.restore()


def text(to, x, y, size, color, value, middle=True):
    to.select_font_face("sans-serif", cairo.FONT_SLANT_NORMAL, cairo.FONT_WEIGHT_BOLD)
    to.set_font_size(size)
    to.move_to(x - (to.text_extents(value).width / 2 if middle else 0), y)
    paint(to, color)
    to.show_text(value)


def box(to, x, y, width, height, color, radius=0):
    paint(to, color)
    if radius:
        for cx, cy, turn in ((x + width - radius, y + radius, -1), (x + width - radius, y + height - radius, 0),
                             (x + radius, y + height - radius, 1), (x + radius, y + radius, 2)):
            to.arc(cx, cy, radius, turn * 1.5708, (turn + 1) * 1.5708)
        to.close_path()
    else:
        to.rectangle(x, y, width, height)
    to.fill()


def examples(file):
    """All animals on a team colour, light and dark: large, and as small as in the strip."""
    cell, across = 200, 6
    rows = (len(ANIMALS) + across - 1) // across
    surface = cairo.ImageSurface(cairo.FORMAT_RGB24, cell * across, 2 * rows * (cell + 60))
    to = cairo.Context(surface)
    for number, (name, path) in enumerate(ANIMALS.items()):
        light, night, ink = TEAMS[number % len(TEAMS)]
        for dark in (False, True):
            x, y = number % across * cell, (number // across + (rows if dark else 0)) * (cell + 60)
            box(to, x, y, cell, cell + 60, night if dark else light)
            shape(to, path, x + 30, y + 18, 140, DARK_ANIMAL if dark else ink)
            text(to, x + cell / 2, y + 188, 20, DARK_TEXT if dark else ink, name.capitalize())
            shape(to, path, x + 48, y + 206, 40, DARK_ANIMAL if dark else ink)
            shape(to, path, x + 118, y + 212, 28, DARK_ANIMAL if dark else ink)
    surface.write_to_png(str(file))


if __name__ == "__main__":
    for name, path in ANIMALS.items():
        (HERE / f"{name}.svg").write_text(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100"><path fill-rule="evenodd" d="{path}"/></svg>\n')
        (APP / f"animal_{name}.xml").write_text(
            '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="48dp" android:height="48dp"\n'
            '    android:viewportWidth="100" android:viewportHeight="100">\n    <!-- Made by artwork/animals.py -->\n'
            f'    <path android:fillColor="#FFFFFF" android:fillType="evenOdd" android:pathData="{path}" />\n</vector>\n')
    examples(HERE / "examples.png")
