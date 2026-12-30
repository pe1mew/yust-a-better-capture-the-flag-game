"""Shows a calmer layout for three screens of the app: one spacing, one corner, even tabs, and buttons without outlines.

    python3 layout.py         writes layout/examples.html
"""
from animals import ANIMALS, HERE, TEAMS
from icons import ICONS

MOON = "M62 6 C36 10 18 30 18 54 C18 78 38 96 62 96 C74 96 84 92 92 84 C64 86 44 70 44 46 C44 30 50 16 62 6 Z"


def drawing(path, size):
    return f'<svg viewBox="0 0 100 100" width="{size}" height="{size}"><path fill="currentColor" fill-rule="evenodd" d="{path}"/></svg>'


def tabs(names, chosen):
    items = "".join(f'<div class="tab {"on" if name == chosen else ""}"><div>{drawing(ICONS[name], 24)}<span>{word}</span></div></div>'
                    for name, word in names)
    return f'<div class="bar"><div class="tabs">{items}</div><div class="menu"><i></i><i></i><i></i></div></div>'


def strip(mark, time, note=""):
    return f'<div class="strip"><div class="grip"></div><div class="info">{mark}<b>{time}</b><span>{note}</span></div></div>'


def chip(animal, team, size=26, dark=False):
    light, night, ink = TEAMS[team]
    return f'<div class="chip" style="background:{night if dark else light};color:{"#A8A8A8" if dark else ink}">{drawing(ANIMALS[animal], size)}</div>'


PLAYER = (("hunt", "Jagen"), ("check", "Bekijk"))
MASTER = (("game", "Spel"), ("cards", "Kaarten"), ("teams", "Teams"), ("result", "Uitslag"), ("check", "Bekijk"))
SET = ("fox", "owl", "frog", "tiger", "bear", "wolf", "bee")

HUNT = f'''<div class="phone team">{tabs(PLAYER, "hunt")}<div class="page"><div class="middle">
<div class="number">3</div><div class="big">tokens bij mij</div><div class="hint">Houd een kaart tegen de telefoon</div></div>
<div class="button first">Lever in bij je leider</div><div class="button second">{drawing(MOON, 18)}Jaagstand</div></div>
{strip(chip("fox", 0), "42:00", "over")}</div>'''

GAME = f'''<div class="phone master dark">{tabs(MASTER[:3] + MASTER[4:], "game")}<div class="page"><div class="middle"><div class="card">
<div class="label">Nog te spelen</div><div class="clock">30:00</div><div class="track"><i style="width:50%"></i></div>
<div class="ends"><span>19:36</span><span>20:36</span></div>
<div class="label left">7 van 7 teams doen mee</div><div class="chips">{"".join(chip(a, i, 26, True) for i, a in enumerate(SET))}</div>
</div><div class="card row"><span>Gevonden voorwerpen</span><em>geen</em><b>›</b></div></div></div>
{strip('<div class="chip star">★</div>', "30:00", "over")}</div>'''


def rank(place, animal, team, name, score):
    light, _, ink = TEAMS[team]
    return (f'<div class="rank {"best" if place == 1 else ""}" style="background:{light};color:{ink}"><b class="place">{place}</b>'
            f'{drawing(ANIMALS[animal], 32 if place == 1 else 26)}<b>{name}</b><b class="score">{score}</b></div>')


RESULT = f'''<div class="phone master">{tabs(MASTER, "result")}<div class="page"><div class="middle"><div class="card">
<div class="note">Nog niet elk team heeft ingeleverd</div>
<div class="sides"><div><span>Gejaagd</span><b>15</b></div><div><span>Jagers</span><b>27</b></div></div>
<div class="label left">Beste gejaagde team</div>{rank(1, "tiger", 3, "Oranje – Tijger", 8)}{rank(2, "owl", 1, "Blauw – Uil", 7)}{rank(3, "wolf", 5, "Paars – Wolf", 0)}
<div class="label left">Beste jagers</div>{rank(1, "frog", 2, "Groen – Kikker", 14)}{rank(2, "fox", 0, "Rood – Vos", 13)}{rank(3, "bear", 4, "Geel – Beer", 0)}{rank(3, "bee", 6, "Roze – Bij", 0)}
</div></div></div>{strip('<div class="chip star">★</div>', "Afgelopen")}</div>'''

STYLE = '''@font-face{font-family:A;src:url(../../android/app/src/main/res/font/atkinson_next.ttf);font-weight:200 800}
*{box-sizing:border-box;margin:0;font-variant-numeric:tabular-nums}svg{display:block;flex:none}
body{font-family:A;background:#FFF;width:1240px;display:flex;gap:20px;color:#111}
.phone{width:400px;height:812px;display:flex;flex-direction:column;overflow:hidden;background:#E3E8EB;--bar:#E3E8EB;--quiet:#4A555B;--card:#FFF;--ink:#111;--line:#E3E8EB}
.dark{--bar:#0D0D0D;--quiet:#9A9A9A;--card:#1E1E1E;--ink:#C8C8C8;--line:#333;color:#C8C8C8;background:#0D0D0D}
.bar{display:flex;height:72px;background:var(--bar);padding:8px 0 0 8px;color:var(--quiet)}.tabs{display:flex;flex:1}
.tab{flex:1;max-width:108px;border-radius:16px 16px 0 0;padding:4px 4px 0}.tab div{display:flex;flex-direction:column;align-items:center;gap:3px;padding-top:5px;height:52px;font-size:13px}
.tab.on{font-weight:700}.menu{width:56px;display:flex;flex-direction:column;justify-content:center;align-items:center;gap:5px;color:var(--ink)}
.menu i{width:22px;height:3px;border-radius:2px;background:var(--ink)}
.team .page,.team .tab.on{background:#C62828;color:#FFF}
.master .page,.master .tab.on{background:repeating-linear-gradient(135deg,#C62828 0 18px,#FDD835 18px 36px)}
.dark.master .page,.dark.master .tab.on{background:repeating-linear-gradient(135deg,#4F0D0D 0 18px,#4D4300 18px 36px)}
.master .tab.on div{background:var(--card);color:var(--ink);border-radius:12px}
.page{flex:1;display:flex;flex-direction:column;gap:12px;padding:16px}.middle{flex:1;display:flex;flex-direction:column;justify-content:center;gap:12px}
.number{font-size:168px;font-weight:700;line-height:.95;text-align:center}.big{font-size:26px;font-weight:700;text-align:center}.hint{font-size:19px;text-align:center;margin-top:8px}
.button{height:60px;border-radius:16px;display:flex;align-items:center;justify-content:center;gap:9px;font-size:20px;font-weight:700}
.first{background:#FFF;color:#111}.second{background:#0000002E}
.strip{background:var(--bar);padding:7px 16px 12px;color:var(--ink)}.grip{width:36px;height:4px;border-radius:2px;background:var(--quiet);opacity:.5;margin:0 auto 7px}
.info{display:flex;align-items:center;gap:12px;font-size:22px}.info span{font-size:16px;color:var(--quiet);margin-left:-5px}
.chip{border-radius:10px;padding:5px 7px}.star{background:var(--card);font-size:20px;width:40px;text-align:center;line-height:26px}
.card{background:var(--card);color:var(--ink);border-radius:16px;padding:16px}.label{font-size:16px;color:var(--quiet);text-align:center}.left{text-align:left;margin:16px 0 8px}
.clock{font-size:84px;font-weight:700;line-height:1.1;text-align:center}.track{height:10px;border-radius:5px;background:var(--line);margin-top:10px}.track i{display:block;height:10px;border-radius:5px;background:var(--quiet)}
.ends{display:flex;justify-content:space-between;font-size:16px;margin-top:6px}.chips{display:flex;justify-content:space-between}
.row{display:flex;align-items:center;font-size:18px}.row em{margin-left:auto;font-style:normal;color:var(--quiet)}.row b{margin-left:10px;font-size:24px;line-height:20px}
.note{background:#FFE9C7;color:#5C2E00;border-radius:10px;font-size:16px;text-align:center;padding:8px}
.sides{display:flex;gap:8px;margin-top:10px}.sides div{flex:1;background:#EEF2F4;border-radius:12px;padding:8px 14px;display:flex;align-items:center;justify-content:space-between}.sides span{font-size:16px;color:var(--quiet)}.sides b{font-size:32px}
.rank{display:flex;align-items:center;gap:10px;height:42px;border-radius:12px;padding:0 14px;margin-top:6px;font-size:18px}.best{height:54px;font-size:22px}.score{margin-left:auto}.place{width:12px}'''

if __name__ == "__main__":
    out = HERE / "layout"
    out.mkdir(exist_ok=True)
    (out / "examples.html").write_text(f'<!DOCTYPE html><html lang="nl"><meta charset="utf-8"><title>Layout</title><style>{STYLE}</style>{HUNT}{GAME}{RESULT}</html>\n')
