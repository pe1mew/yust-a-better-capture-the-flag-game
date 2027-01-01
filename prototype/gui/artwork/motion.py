"""Shows the movements and the countdown of GUI-DESIGN.md (G84 to G93), with the drawings, colours and texts of the app. Made to judge them
before they were built. The app draws them in Motion.java, and differs in details such as sizes and the exact moments.

    python3 motion.py         writes motion/examples.html; needs pycairo, like the other scripts here
"""
import base64
import json
import re
import xml.etree.ElementTree as Xml

from animals import ANIMALS, HERE, TEAMS
from icons import ICONS, MOON


def texts(folder):
    found = {}
    for item in Xml.parse(HERE.parent / f"android/app/src/main/res/{folder}/strings.xml").getroot().iter("string"):
        text = "".join(item.itertext()).replace("\\'", "'").replace('\\"', '"').replace("\\u2026", "…")
        found[item.get("name")] = re.sub(r"%(\d)\$[sd]", r"{\1}", text)
    return found


STYLE = '''@font-face{font-family:A;src:url(FONT);font-weight:200 800}
*{box-sizing:border-box;margin:0;font-variant-numeric:tabular-nums}svg{display:block;flex:none;overflow:visible}
body{font-family:A,system-ui,sans-serif;background:#F6F8F9;color:#111;padding:20px}
.controls{display:flex;flex-wrap:wrap;gap:8px;margin-bottom:20px}
.controls button{font:600 15px A,system-ui,sans-serif;padding:9px 15px;border:0;border-radius:12px;background:#DDE3E7;color:#111;cursor:pointer}
.controls button[aria-pressed=true]{background:#111;color:#FFF}
.all{display:flex;flex-wrap:wrap;gap:26px 22px}figure{width:272px}figcaption{font-size:14px;line-height:1.35;margin-top:9px;color:#37424A}
figcaption b{display:block;font-size:16px;color:#111}
.phone{width:400px;height:800px;zoom:.68;border-radius:26px;display:flex;flex-direction:column;overflow:hidden;position:relative;
 --bar:#CFD8DC;--ink:#111;--quiet:#455056;--edge:#FFF;--line:#DDE3E7;--card:#FFF;background:var(--bar);color:var(--ink)}
.dark .phone{--bar:#0C0C0C;--ink:#C8C8C8;--quiet:#9A9A9A;--edge:#9E9E9E;--line:#383838;--card:#1E1E1E}
.bar{display:flex;height:72px;padding:8px 0 0 6px;color:var(--quiet)}.tab{width:120px;border-radius:14px 14px 0 0;display:flex;flex-direction:column;align-items:center;gap:3px;padding-top:7px;font-size:14px}
.tab.on{background:var(--team);color:var(--on);font-weight:700}
.page{flex:1;position:relative;background:var(--team);color:var(--on);display:flex;flex-direction:column;gap:10px;padding:16px;text-align:center}
.middle{flex:1;display:flex;flex-direction:column;align-items:center;justify-content:center}
.number{font-size:150px;font-weight:700;line-height:1}.big{font-size:25px;font-weight:700}.hint{font-size:20px;margin-top:8px}
.clock{font-size:104px;font-weight:700;line-height:1.1}.track{width:300px;height:10px;border-radius:5px;background:var(--empty);margin-top:12px;overflow:hidden}
.track i{display:block;height:10px;border-radius:5px;background:currentColor}
.button{height:62px;border-radius:16px;display:flex;align-items:center;justify-content:center;gap:9px;font-size:20px;font-weight:700;background:var(--first);color:var(--firstInk)}
.button.second{background:#0000002E;color:var(--on)}
.strip{height:74px;padding:7px 18px;display:flex;flex-wrap:wrap;align-items:center;gap:0 14px;font-size:24px;font-weight:700}
.strip::before{content:"";width:48px;height:5px;border-radius:3px;background:var(--quiet);margin:0 calc(50% - 24px) 4px}
.chip{background:var(--team);color:var(--on);border-radius:10px;padding:3px 9px}
.msg{position:absolute;left:24px;right:24px;top:50%;transform:translateY(-50%);border:5px solid var(--edge);outline:2px solid #111;border-radius:17px;padding:22px;text-align:center;color:#FFF;display:flex;flex-direction:column;align-items:center}
.dark .msg{color:#C8C8C8}.msg.ok{background:#1B7837}.msg.bad{background:#B3261E}.dark .msg.ok{background:#12401F}.dark .msg.bad{background:#571310}
.msg b{font-size:18px}.msg strong{font-size:25px;line-height:1.25;margin-top:8px}.msg .track{margin-top:20px;width:100%;background:#FFFFFF40}
.code{position:absolute;inset:0;background:#111;display:flex;align-items:center;justify-content:center}.code div{background:#FFF;color:#111;padding:20px;border-radius:12px}
.stack{display:grid;place-items:center}.stack>*{grid-area:1/1}'''

SCRIPT = r'''
const state = {dark: false, lang: "nl", slow: 1, still: false};
const $ = (html) => { const t = document.createElement("template"); t.innerHTML = html.trim(); return t.content.firstChild; };
const part = (t, a, b) => Math.max(0, Math.min(1, (t - a) / (b - a)));
const out = x => 1 - Math.pow(1 - x, 3), pop = x => x <= 0 ? 0 : x >= 1 ? 1 : 1 + 2.2 * Math.pow(x - 1, 3) + 1.2 * Math.pow(x - 1, 2);
const text = (key, ...values) => values.reduce((s, v, i) => s.replace(`{${i + 1}}`, v).replace(`{${i + 2}}`, v), TEXTS[state.lang][key]);
const color = team => TEAMS[team][state.dark ? 1 : 0], ink = team => state.dark ? "#C8C8C8" : TEAMS[team][2];
const front = () => state.dark ? "#C8C8C8" : "#FFF";
const path = (d, size, fill = "currentColor") => `<svg viewBox="0 0 100 100" width="${size}" height="${size}"><path fill="${fill}" fill-rule="evenodd" d="${d}"/></svg>`;
const at = (d, x, y, size, fill) => `<path fill="${fill}" fill-rule="evenodd" d="${d}" transform="translate(${x - size / 2} ${y - size / 2}) scale(${size / 100})"/>`;

// The pieces: this phone (filled, with the team's animal), another phone (outline), a card, a token
const mine = (x, y, team, animal, line = front()) => `<rect x="${x - 19}" y="${y - 34}" width="38" height="68" rx="8" fill="${line}"/>${at(ANIMALS[animal], x, y, 26, color(team))}`;
const other = (x, y, show = 1, line = front()) => `<g opacity="${show}"><rect x="${x - 17}" y="${y - 32}" width="34" height="64" rx="7" fill="none" stroke="${line}" stroke-width="4"/><rect x="${x - 6}" y="${y + 22}" width="12" height="3" rx="1.5" fill="${line}"/></g>`;
const card = (x, y) => `<rect x="${x - 31}" y="${y - 21}" width="62" height="42" rx="7" fill="${front()}"/>`;
const token = (x, y, team, animal, size = 1) => `<g transform="translate(${x} ${y}) scale(${size})"><circle r="17" fill="${color(team)}" stroke="${front()}" stroke-width="3.5"/>${at(ANIMALS[animal], 0, 0, 20, ink(team))}</g>`;
const check = t => `<path d="M100 40 L114 54 L141 23" fill="none" stroke="${front()}" stroke-width="8" stroke-linecap="round" stroke-linejoin="round" transform="translate(120 38) scale(${pop(t)}) translate(-120 -38)"/>`;
const waves = (x, y, t, line = front()) => [0, 1, 2].map(i => {
    const on = Math.max(0, Math.sin(((t / 1.6 - i / 4) % 1) * 2 * Math.PI)), r = 32 + i * 15;
    return `<path d="M${x - r * .8} ${y - r * .6} A${r} ${r} 0 0 0 ${x - r * .8} ${y + r * .6}" fill="none" stroke="${line}" stroke-width="5" stroke-linecap="round" opacity="${.2 + .8 * on}"/>`; }).join("");
const between = (from, to, t) => [from + (to - from) * out(t), 38 - 24 * Math.sin(Math.PI * out(t))];

/** What just happened, in the place of the tick: 1 second, and then the tick of today (G86). */
function done(t, left, team, animal, tokens, toMe) {
    if (state.still) return check(1);
    const gone = part(t, .62, .76), from = toMe ? 48 : 192, to = toMe ? 192 : 48;
    const moving = tokens.map(([tokenTeam, tokenAnimal], i) => {
        const p = part(t, .1 + i * .07, .5 + i * .07), [x, y] = between(from, to, p);
        return p >= 1 ? "" : token(x, y, tokenTeam, tokenAnimal); }).join("");
    return `<g opacity="${1 - gone}">${left}${mine(192, 38, team, animal)}${moving}</g>${t > .7 ? check(part(t, .7, 1)) : ""}`;
}

const strip = (team, animal, time) => `<div class="strip"><span class="chip">${path(ANIMALS[animal], 30)}</span><span>${time}</span></div>`;
function frame(team, animal, tab, tabs, page, time, over = "") {
    const white = ink(team) !== "#000000";
    return `<div class="phone" style="--team:${color(team)};--on:${ink(team)};--empty:${white ? "#FFFFFF40" : "#00000030"};--first:${state.dark ? "#383838" : white ? "#FFF" : "#111"};--firstInk:${state.dark ? "#C8C8C8" : white ? "#111" : "#FFF"}">
      <div class="bar">${tabs.map(([icon, word]) => `<div class="tab ${icon === tab ? "on" : ""}">${path(ICONS[icon], 28)}${text(word)}</div>`).join("")}</div>
      <div class="page">${page}${over}</div>${strip(team, animal, time)}</div>`;
}
const middle = html => `<div class="middle">${html}</div>`;
const button = (word, second = "") => `<div class="button ${second}">${word}</div>`;
const quiet = () => button(path(MOON, 20) + text("hunting_mode"), "second");
const message = (kind, stage, word, words, left) => `<div class="msg ${kind}"><svg viewBox="0 0 240 76" width="240" height="76">${stage}</svg><b>${text(word)}</b><strong>${words}</strong>${left === null ? "" : `<div class="track"><i style="width:${left * 100}%"></i></div>`}</div>`;
const number = (n, word, hint, size = 1) => `<div class="number" style="transform:scale(${size})">${n}</div><div class="big">${text(word)}</div><div class="hint">${text(hint)}</div>`;
const bump = t => state.still ? 1 : 1 + .14 * Math.sin(Math.PI * part(t, 0, .3));
const team = number => text("team_" + number);

const HUNTER = [["hunt", "tab_hunt"], ["check", "tab_check"]], LEADER = [["hand_out", "tab_hand_out"], ["team", "tab_team"], ["check", "tab_check"]],
      RECEIVES = [["receive", "tab_receive"], ["team", "tab_team"], ["check", "tab_check"]];
const hunting = (n, over = "", size = 1) => frame(0, "fox", "hunt", HUNTER, middle(number(n, "tokens_held", "hold_card", size)) + (n ? button(text("hand_in_leader")) : "") + quiet(), "42:00", over);

/** The clock before the start, and the last 10 seconds (G91, G92). */
function before(seconds) {
    if (seconds > 10) {
        seconds = Math.ceil(seconds);
        const h = Math.floor(seconds / 3600), m = Math.floor(seconds / 60) % 60, s = Math.floor(seconds % 60), two = n => String(n).padStart(2, "0");
        return `<div class="big">${text("starts_at", "20:00")}</div><div class="clock">${h ? h + ":" + two(m) : m}:${two(s)}</div><div class="track" style="visibility:${seconds < 600 ? "visible" : "hidden"}"><i style="width:${seconds / 6}%"></i></div>`;
    }
    const n = Math.max(1, Math.ceil(seconds)), into = n - seconds, size = state.still ? 1 : 1 + .16 * (1 - out(part(into, 0, .3))), round = 2 * Math.PI * 132;
    return `<div class="big">${text("starts_at", "20:00")}</div><div class="stack" style="margin-top:22px"><svg viewBox="0 0 290 290" width="290" height="290"><circle cx="145" cy="145" r="132" fill="none" stroke="var(--empty)" stroke-width="14"/>
      <circle cx="145" cy="145" r="132" fill="none" stroke="currentColor" stroke-width="14" stroke-linecap="round" stroke-dasharray="${round * (state.still ? n : seconds) / 10} ${round}" transform="rotate(-90 145 145)"/></svg>
      <div class="number" style="font-size:170px;transform:scale(${size})">${n}</div></div>`;
}
function go(t, animal) {
    const p = state.still ? 1 : t, ring = part(p, 0, .5);
    return `<div class="stack"><svg viewBox="0 0 290 290" width="290" height="290"><circle cx="145" cy="145" r="${132 + 40 * out(ring)}" fill="none" stroke="currentColor" stroke-width="${14 * (1 - ring)}" opacity="${1 - ring}"/></svg>
      <div style="transform:scale(${pop(part(p, 0, .35))})">${path(ANIMALS[animal], 200)}</div></div><div class="clock" style="font-size:88px">${text("go")}</div>`;
}

const SCENES = [
    ["capture", 5, {nl: ["Token gevangen", "Het token springt van de kaart naar je telefoon, in de kleur van het andere team. Daarna het vinkje van nu."], en: ["Token captured", "The token jumps from the card to your phone, in the other team's colour. Then the tick as it is now."]},
        t => t < .6 ? hunting(3) : t < 4.6 ? hunting(4, message("ok", done(t - .6, card(48, 38), 0, "fox", [[1, "owl"]], true), "success", text("msg_captured", team(2)), 1 - (t - .6) / 4)) : hunting(4, "", bump(t - 4.6))],
    ["load", 5, {nl: ["Token geladen", "Andersom: van de telefoon naar de kaart."], en: ["Token loaded", "The other way round: from the phone to the card."]},
        t => { const n = t < .6 ? 12 : 11; return frame(1, "owl", "hand_out", LEADER, middle(number(n, "tokens_left", "hold_empty", t > 4.6 ? bump(t - 4.6) : 1)) + quiet(), "42:00",
            t >= .6 && t < 4.6 ? message("ok", done(t - .6, card(48, 38), 1, "owl", [[1, "owl"]], false), "success", text("msg_loaded"), 1 - (t - .6) / 4) : ""); }],
    ["handin", 9, {nl: ["Inleveren", "Zoeken: golven. Verbonden: de andere telefoon staat er, en puntjes lopen heen. Pas als het echt gelukt is, gaan de tokens over."], en: ["Handing in", "Searching: waves. Connected: the other phone is there, and dots run to it. The tokens only cross once it has really worked."]},
        t => { if (t < .5) return hunting(4);
            if (t < 4.6) { const on = state.still ? +(t > 2.3) : part(t, 2.3, 2.6), line = ink(0), dots = t < 2.6 || state.still ? "" : [0, 1, 2].map(i => { const p = (t / 1.2 + i / 3) % 1; return `<circle cx="${190 - 88 * p}" cy="45" r="6" fill="${line}" opacity="${Math.sin(Math.PI * p)}"/>`; }).join("");
                return frame(0, "fox", "hunt", HUNTER, middle(`<svg viewBox="0 0 290 90" width="348" height="108">${other(80, 45, on, line)}${mine(212, 45, 0, "fox", line)}${on < 1 && !state.still ? `<g opacity="${1 - on}">${waves(200, 45, t, line)}</g>` : ""}${dots}</svg><div class="big" style="margin-top:22px">${text("talking")}</div>`) + button(text("stop")), "42:00"); }
            return hunting(0, t < 8.6 ? message("ok", done(t - 4.6, other(48, 38), 0, "fox", [[1, "owl"], [1, "owl"], [4, "bear"], [6, "bee"]], false), "success", text("msg_handed_in", 4), 1 - (t - 4.6) / 4) : ""); }],
    ["receive", 5, {nl: ["Tokens ontvangen", "Bij de leider komen ze binnen. Hooguit vijf schijven, ook bij meer tokens; het aantal staat in de tekst."], en: ["Tokens received", "They come in at the leader. At most five discs, also for more tokens; the text has the number."]},
        t => frame(0, "fox", "receive", RECEIVES, middle(number(t < .6 ? 12 : 16, "tokens_received", "receiving_hint", t > 4.6 ? bump(t - 4.6) : 1)), "42:00",
            t >= .6 && t < 4.6 ? message("ok", done(t - .6, other(48, 38), 0, "fox", [[1, "owl"], [1, "owl"], [4, "bear"], [6, "bee"]], true), "success", text("msg_received", 4), 1 - (t - .6) / 4) : "")],
    ["join", 6, {nl: ["Meedoen", "De teamkleur vult het scherm vanuit de code. Zo ziet de leider het ook van een afstand."], en: ["Joining", "The team's colour fills the screen from the code. That way the leader sees it from a distance too."]},
        t => { const scan = `<div class="code"><div>${path(ICONS.join, 190)}</div></div>`;
            const p = state.still ? (t < 1 ? 0 : 1) : out(part(t, 1, 1.45));
            const page = middle(`<div style="transform:scale(${state.still ? 1 : pop(part(t, 1.15, 1.6))})">${path(ANIMALS.fox, 190)}</div>`);
            const full = t < 2 ? frame(0, "fox", "hunt", HUNTER, page, "42:00") : hunting(0, t < 5.6 ? message("ok", check(state.still ? 1 : part(t, 2, 2.3)), "success", text("msg_joined_hunter", team(1) + " – " + {nl: "Vos", en: "Fox"}[state.lang]), 1 - (t - 2) / 4) : "");
            return `<div class="stack"><div class="phone" style="background:#111">${t < 2 ? scan : ""}</div><div style="${p < 1 ? `clip-path:circle(${p * 75}% at 50% 50%)` : ""}">${full}</div></div>`; }],
    ["half", 4, {nl: ["Half gevangen", "De kaart komt steeds weer naar de telefoon, rustig, tot je tikt of de kaart terug is."], en: ["Half taken", "The card keeps coming back to the phone, calmly, until you tap or the card is back."]},
        t => { const p = state.still ? 1 : out(part(t % 2, .2, .9)) * (1 - part(t % 2, 1.6, 2)), x = 48 + 78 * p;
            return hunting(3, message("bad", card(x, 38) + token(x, 38, 1, "owl", .85) + mine(192, 38, 0, "fox"), "error", text("msg_half"), null)); }],
    ["wait", 7.5, {nl: ["Wachten op het begin", "De klok neemt de plaats in van de 0. In de laatste 10 minuten loopt een balk leeg."], en: ["Waiting for the start", "The clock takes the place of the 0. In the last 10 minutes a bar runs empty."]},
        t => { const s = [4320, 581, 42][Math.floor(t / 2.5)] - Math.floor(t % 2.5); return frame(2, "frog", "hunt", HUNTER, middle(before(s)), s > 3600 ? "1:11:" + String(Math.floor(s % 60)).padStart(2, "0") : Math.floor(s / 60) + ":" + String(Math.floor(s % 60)).padStart(2, "0")); }],
    ["countdown", 16.5, {nl: ["De laatste 10 seconden", "Een ring loopt leeg, elk cijfer zwelt even op. Trilling: kort bij 3, 2, 1 en lang bij Start!"], en: ["The last 10 seconds", "A ring runs empty, and each number swells for a moment. Vibration: short at 3, 2, 1 and long at Start!"]},
        t => { const s = 12.5 - t; return s > 0 ? frame(0, "fox", "hunt", HUNTER, middle(before(s)), "0:" + String(Math.ceil(s)).padStart(2, "0")) : s > -2 ? frame(0, "fox", "hunt", HUNTER, middle(go(-s, "fox")), "60:00") : hunting(0); }],
    ["leader", 11, {nl: ["Leider van een gejaagd team", "Die moet zelf op Start drukken. Daarom eindigt het aftellen bij de knop, niet bij Start!"], en: ["Leader of a hunted team", "They have to press Start themselves. So the countdown ends at the button, not at Start!"]},
        t => { const s = 6.5 - t; if (s > 0) return frame(1, "owl", "hand_out", LEADER, middle(before(s)) + button(text("start_now")), "0:0" + Math.ceil(s));
            const size = state.still ? 1 : 1 + .05 * Math.max(0, Math.sin(-s * 2 * Math.PI / 1.5)) * (-s < 3 ? 1 : 0);
            return frame(1, "owl", "hand_out", LEADER, middle(`<div class="big" style="font-size:38px">${text("its_time")}</div>`) + button(text("wait")) + `<div style="transform:scale(${size})">${button(text("start"))}</div>`, "60:00"); }]];

const all = document.querySelector(".all");
const views = SCENES.map(([name, length, caption, draw]) => {
    const figure = $(`<figure id="${name}"><div></div><figcaption></figcaption></figure>`);
    all.append(figure);
    return {screen: figure.firstChild, caption: figure.lastChild, words: caption, length, draw};
});
let time = 0, last = null, frozen = false;
function show() {
    document.body.classList.toggle("dark", state.dark);
    for (const view of views) view.screen.innerHTML = view.draw(time % view.length);
}
function captions() {
    document.documentElement.lang = state.lang;
    for (const view of views) view.caption.innerHTML = `<b>${view.words[state.lang][0]}</b>${view.words[state.lang][1]}`;
    const names = {nl: ["Donker", "English", "Langzaam", "Zonder beweging", "Opnieuw"], en: ["Dark", "Nederlands", "Slow", "Without movement", "Again"]}[state.lang];
    const pressed = [state.dark, null, state.slow < 1, state.still, null];
    document.querySelectorAll(".controls button").forEach((b, i) => { b.textContent = names[i]; if (pressed[i] !== null) b.setAttribute("aria-pressed", pressed[i]); });
}
const actions = [() => state.dark = !state.dark, () => state.lang = state.lang === "nl" ? "en" : "nl", () => state.slow = state.slow < 1 ? 1 : .25, () => state.still = !state.still, () => time = 0];
document.querySelectorAll(".controls button").forEach((b, i) => b.onclick = () => { actions[i](); captions(); show(); });
/** For judging one moment: freeze(seconds). */
window.freeze = t => { frozen = true; time = t; show(); };
function step(now) {
    if (!frozen) { time += last === null ? 0 : Math.min(.1, (now - last) / 1000) * state.slow; show(); }
    last = now;
    requestAnimationFrame(step);
}
captions(); show(); requestAnimationFrame(step);
'''

if __name__ == "__main__":
    out = HERE / "motion"
    out.mkdir(exist_ok=True)
    words = {"nl": texts("values-nl"), "en": texts("values")}
    data = {"TEXTS": words, "TEAMS": TEAMS, "ANIMALS": ANIMALS, "ICONS": ICONS}
    # Inside the page, so that it also works where it can't load other files
    font = "data:font/ttf;base64," + base64.b64encode((HERE.parent / "android/app/src/main/res/font/atkinson_next.ttf").read_bytes()).decode()
    style = STYLE.replace("FONT", font)
    script = "".join(f"const {name} = {json.dumps(value, ensure_ascii=False)};\n" for name, value in data.items())
    script += f"const MOON = {json.dumps(MOON)};\n{SCRIPT}"
    (out / "examples.html").write_text(
        '<!DOCTYPE html><html lang="nl"><meta charset="utf-8"><meta name="viewport" content="width=device-width">'
        f'<title>nfCTF: bewegingen en aftellen</title><style>{style}</style><div class="controls">{"<button></button>" * 5}</div>'
        f'<div class="all"></div><script>{script}</script></html>\n', encoding="utf-8")
