"""Draws the app icon in the style of the animals and the tab icons. Chosen: idea A on red and blue.

    python3 app_icon.py       writes app_icon/examples.png with the ideas, app_icon/app_icon.svg, and the drawings for the app

On a grid of 108 by 108, as Android wants it. A phone cuts it to its own shape: only a circle of 66 in the middle always shows.
"""
import cairo

from animals import APP, HERE, box, circle, shape, text
from icons import ICONS, band

RED, BLUE, NIGHT, YELLOW = "#C62828", "#1565C0", "#141414", "#FDD835"
# A flag that waves, on a pole with a round top. On a grid of 100 by 100, like the other drawings.
CLOTH = "M28 10 C42 0 55 3 67 9 C78 14 88 14 100 9 L100 66 C88 72 77 71 66 66 C54 60 42 58 28 67 Z"
POLE = circle(13, 10, 10) + " M6 25 L20 25 L20 93 C20 102 6 102 6 93 Z"


def small(path, x, y, size):
    """The same path, smaller and in another place."""
    out, is_x = [], True
    for part in path.replace("M", " M ").replace("L", " L ").replace("C", " C ").replace("Z", " Z ").split():
        if part in "MLCZ":
            out.append(part)
        else:
            out.append(f"{(x if is_x else y) + float(part) * size / 100:.2f}")
            is_x = not is_x
    return " ".join(out)


IDEAS = {
    "A  Flag with a paw": POLE + " " + CLOTH + " " + small(ICONS["teams"], 39, 12.5, 49),
    "B  Flag with NFC waves": POLE + " " + CLOTH + " " + circle(42, 35, 6) + " " + band(42, 35, 14, 22, -42, 42) + " " + band(42, 35, 31, 39, -31, 31),
    "C  Card with a flag": ("M24 3 L76 3 C82 3 86 7 86 13 L86 87 C86 93 82 97 76 97 L24 97 C18 97 14 93 14 87 L14 13 C14 7 18 3 24 3 Z "
                            + small(POLE + " " + CLOTH, 23, 21, 55)),
}


def ground(to, x, y, size, kind):
    if kind == "split":                                    # the two sides: hunters and hunted
        box(to, x, y, size, size, RED)
        to.move_to(x + size, y)
        to.line_to(x + size, y + size)
        to.line_to(x, y + size)
        to.close_path()
        to.set_source_rgb(*(int(BLUE[i:i + 2], 16) / 255 for i in (1, 3, 5)))
        to.fill()
    else:
        box(to, x, y, size, size, kind)


def icon(to, path, x, y, size, kind, ink, round_):
    """As on a phone: only the middle 72 of the 108 shows."""
    to.save()
    if round_:
        to.arc(x + size / 2, y + size / 2, size / 2, 0, 6.2832)
    else:
        r = size * 0.28
        for cx, cy, turn in ((x + size - r, y + r, -1), (x + size - r, y + size - r, 0), (x + r, y + size - r, 1), (x + r, y + r, 2)):
            to.arc(cx, cy, r, turn * 1.5708, (turn + 1) * 1.5708)
        to.close_path()
    to.clip()
    ground(to, x, y, size, kind)
    drawing = size * 0.62
    shape(to, path, x + (size - drawing) / 2, y + (size - drawing) / 2, drawing, ink)
    to.restore()


def examples(file):
    surface = cairo.ImageSurface(cairo.FORMAT_RGB24, 1200, 3 * 260)
    to = cairo.Context(surface)
    box(to, 0, 0, 700, 780, "#E4E9EC")
    box(to, 700, 0, 500, 780, "#20262A")
    for row, (name, path) in enumerate(IDEAS.items()):
        y = row * 260
        text(to, 30, y + 34, 20, "#111111", name, False)
        icon(to, path, 30, y + 55, 180, "split", "#FFFFFF", False)
        icon(to, path, 250, y + 55, 180, YELLOW, "#111111", True)
        icon(to, path, 470, y + 55, 180, NIGHT, "#FFFFFF", False)
        icon(to, path, 740, y + 55, 180, "split", "#FFFFFF", True)
        for i, kind in enumerate(("split", YELLOW, NIGHT)):
            icon(to, path, 960 + i * 78, y + 75, 60, kind, "#111111" if kind == YELLOW else "#FFFFFF", False)
            icon(to, path, 974 + i * 78, y + 165, 32, kind, "#111111" if kind == YELLOW else "#FFFFFF", False)
    surface.write_to_png(str(file))


if __name__ == "__main__":
    out = HERE / "app_icon"
    out.mkdir(exist_ok=True)
    examples(out / "examples.png")
    size = 72 * 0.62
    flag = small(IDEAS["A  Flag with a paw"], 54 - size / 2, 54 - size / 2, size)
    halves = ((RED, "M0 0 L108 0 L108 108 L0 108 Z"), (BLUE, "M108 0 L108 108 L0 108 Z"))
    (out / "app_icon.svg").write_text('<svg xmlns="http://www.w3.org/2000/svg" viewBox="18 18 72 72">'
                                      + "".join(f'<path fill="{c}" d="{p}"/>' for c, p in halves)
                                      + f'<path fill="#FFFFFF" fill-rule="evenodd" d="{flag}"/></svg>\n')
    for name, paths in (("launcher_back", halves), ("launcher_flag", (("#FFFFFF", flag),))):
        (APP / f"{name}.xml").write_text(
            '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="108dp" android:height="108dp"\n'
            '    android:viewportWidth="108" android:viewportHeight="108">\n    <!-- Made by artwork/app_icon.py -->\n'
            + "".join(f'    <path android:fillColor="{c}" android:fillType="evenOdd" android:pathData="{p}" />\n' for c, p in paths)
            + "</vector>\n")
