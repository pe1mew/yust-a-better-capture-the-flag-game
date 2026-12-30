"""Shows three fonts on screens of the app.

    python3 fonts.py          writes fonts/examples.html, which loads the fonts from Google Fonts
"""
from animals import ANIMALS, HERE
from icons import ICONS

FONTS = (("A", "Rubik", "sturdy, with slightly rounded corners"), ("B", "Nunito", "round and friendly"),
         ("C", "Atkinson Hyperlegible Next", "made to be read easily"))


def drawing(path, size):
    return f'<svg viewBox="0 0 100 100" width="{size}" height="{size}"><path fill="currentColor" fill-rule="evenodd" d="{path}"/></svg>'


def tab(name, word, kind=""):
    return f'<div class="tab {kind}">{drawing(ICONS[name], 22)}<span>{word}</span></div>'


def hunt(dark):
    return f'''<div class="phone {'dark' if dark else ''}"><div class="tabs">{tab("hunt", "Jagen", "on")}{tab("check", "Bekijk")}</div>
<div class="red">{drawing(ICONS["hunt"], 42)}<div class="number">14</div><div class="big">tokens gevangen</div>
<div class="line">Houd een kaart tegen de telefoon</div><div class="button">Lever in bij je leider</div></div>
<div class="strip"><i>{drawing(ANIMALS["fox"], 26)}</i><b>41:58</b></div></div>'''


def column(letter, font, what):
    ranks = "".join(f'<div class="rank" style="background:{back};color:{ink}"><b>{n}</b>{drawing(ANIMALS[animal], 26)}<b>{team}</b><b class="end">{score}</b></div>'
                    for n, animal, team, score, back, ink in ((1, "wolf", "Paars – Wolf", 128, "#6A1B9A", "#FFF"),
                                                              (2, "hedgehog", "Geel – Egel", 96, "#FDD835", "#000"),
                                                              (3, "squirrel", "Groen – Eekhoorn", 71, "#2E7D32", "#FFF")))
    return f'''<section style="font-family:'{font}'"><h1>{letter}&ensp;{font.replace(" Next", "")}</h1><p>{what}</p>
<div class="pair">{hunt(False)}{hunt(True)}</div>
<div class="message"><div class="tick">✓</div><b>Gelukt</b><h2>Token van Blauw – Uil gevangen</h2></div>
{ranks}<div class="small">Nog niet elk team heeft ingeleverd. Begin 19:20, einde 20:20</div>
<div class="letters">0O 1lI 5S 6 8B 3</div></section>'''


STYLE = '''*{box-sizing:border-box;margin:0;font-variant-numeric:tabular-nums}body{background:#CFD8DC;color:#111;width:1290px}main{display:flex;gap:18px;padding:14px}
section{width:408px;background:#FFF;border-radius:14px;padding:14px}h1{font-size:25px;font-weight:700}p{font-size:15px;margin-bottom:10px}
svg{display:block}.pair{display:flex;gap:8px}.phone{width:186px;background:#CFD8DC;border-radius:12px;overflow:hidden}
.tabs{display:flex;gap:3px;padding:5px 5px 0}.tab{width:58px;height:46px;border-radius:9px 9px 0 0;background:#C6282899;color:#FFF;font-size:12px;
display:flex;flex-direction:column;align-items:center;justify-content:center;gap:1px}.tab.on{background:#C62828;font-weight:700}
.red{background:#C62828;color:#FFF;height:290px;display:flex;flex-direction:column;align-items:center;text-align:center;padding:14px 8px 10px}
.number{font-size:78px;font-weight:700;line-height:1.05}.big{font-size:18px}.line{font-size:14px;margin-top:8px}
.button{margin-top:auto;width:100%;background:#FFF;color:#111;border:2px solid #111;border-radius:20px;padding:7px 2px;font-size:14px;font-weight:700}
.strip{display:flex;align-items:center;gap:9px;padding:7px}.strip i{background:#C62828;color:#FFF;border-radius:6px;padding:1px 5px}.strip b{font-size:19px}
.dark{background:#0A0A0A;color:#C8C8C8}.dark .red,.dark .strip i,.dark .tab.on{background:#4F0D0D;color:#C8C8C8}.dark .tab{background:#4F0D0D88;color:#9A9A9A}
.dark .button{background:#2C2C2C;color:#C8C8C8;border-color:#8A8A8A}.dark svg{color:#A8A8A8}
.message{background:#1B7837;color:#FFF;border-radius:12px;text-align:center;padding:8px;margin:10px 0}.message h2{font-size:21px;font-weight:700}.tick{font-size:22px}
.rank{display:flex;align-items:center;gap:9px;border-radius:8px;padding:5px 11px;margin-top:5px;font-size:19px}.end{margin-left:auto}
.small{font-size:14px;margin-top:9px}.letters{font-size:27px;margin-top:4px;letter-spacing:1px}'''

if __name__ == "__main__":
    families = "&".join("family=" + font.replace(" ", "+") + ":wght@400;700" for _, font, _ in FONTS)
    out = HERE / "fonts"
    out.mkdir(exist_ok=True)
    (out / "examples.html").write_text(
        f'<!DOCTYPE html><html lang="nl"><meta charset="utf-8"><title>Fonts</title><link rel="stylesheet" href="https://fonts.googleapis.com/css2?{families}&display=block">'
        f'<style>{STYLE}</style><main>{"".join(column(*font) for font in FONTS)}</main></html>\n')
