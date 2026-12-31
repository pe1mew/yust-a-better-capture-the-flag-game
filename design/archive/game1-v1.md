# Game 1 — Functional Foundation

Functional description of the game flow, followed by a logic analysis (issues) and suggested
solutions. The token security model this builds on lives in
[`life-token-design.md`](life-token-design.md); earlier reasoning on cloning and decoys is in
[`scratchBook_NFC.md`](scratchBook_NFC.md).

---

## 1. Functional description (as proposed)

### Phase 1 — Game start (the Master)

- The game is started by an **initiator**. The initiator becomes the **Game Master**.
- The Master runs on either:
  - a **PC/tablet with an ACR1252U** reader and the game software, or
  - an **Android phone** with the app.
- The Master exposes an **NFC interface** that others tap to interact.

### Phase 2 — Team creation (Team A and Team B)

- A **team leader signs up** with the Game Master by tapping their smartphone (running the app)
  on the Master's NFC.
- Two teams are created: **A** and **B**.

### Phase 3 — Team forming and roles

- Each team leader then **forms their team**.
- A team's **role is set by the first device offered** to the leader after they are assigned the
  team-leader role:
  - first device is an **NFC card** → the team is **Hunted**.
  - first device is a **smartphone** → the team is **Hunters**.
- **Hunted** team:
  - A member receives a **token on their NFC card** by tapping the team leader.
  - A card may hold **one token at a time** (if a token is already on the card, no new one is issued).
- **Hunters** team:
  - A hunter **takes the token off a card** when catching a Hunted member.
  - When a hunter reaches **their own team leader**, tapping (smartphone-to-smartphone) **hands in the
    captured tokens** — possibly wirelessly over **BLE**.

### Phase 4 — End of game

- The **Hunters' team leader returns the captured tokens to the Master**.
- **Bypass:** a hunter may also return tokens **directly to the Master**.

### Cross-cutting

- **Phases 1 and 2 may be done with QR codes** instead of NFC taps.

---

## 2. Logic analysis — issues

Grouped by theme. Severity: 🔴 breaks the game / exploitable · 🟠 ambiguous, needs a decision ·
🟢 minor / polish.

### A. Roles

- **🔴 A1 — Roles are set independently per team, so complementarity isn't guaranteed.** If each team's
  role comes only from "what device the leader taps first," both teams could end up Hunted (two cards)
  or both Hunters (two phones). Nothing forces exactly one Hunted + one Hunters.
- **🟠 A2 — "First device tapped" is an implicit, irreversible selector.** An accidental tap locks the
  team into a role with no stated confirmation or re-assignment path.

### B. Objective / win condition

- **🔴 B1 — The win condition is undefined.** The plan describes *capturing* tokens but never states
  what Hunted members *do* with tokens, nor how a winner is decided. There is no flag / drop-off /
  objective for the Hunted here (unlike the flag variant in `life-token-design.md`). Without a goal,
  the Hunted team has no productive action beyond "don't get caught."
- **🟠 B2 — End-state accounting is unspecified.** Presumably: captured tokens = Hunter score,
  uncaptured tokens = Hunted score. This needs to be stated, and it needs a single authority
  (the Master) to tally uniquely at the end.

### C. Token economy / supply

- **🔴 C1 — Token supply is unbounded.** A leader issues a new token to any member with an empty card,
  with no stated budget. If supply is infinite, Hunters can never "win by depletion," and the game
  reduces to raw throughput. There is no finite resource for Hunters to grind down.
- **🟠 C2 — Respawn loop undefined.** After a token is taken, the member presumably returns to the
  leader for a new one. That respawn cost (the walk back) is the Hunters' real lever (see
  `life-token-design.md` §1), but it isn't stated here.

### D. Anti-cheat (cloning / decoy / forgery / double-hand-in)

- **🔴 D1 — Cheap cards are clonable → decoy strategy.** A Hunted member can copy a valid token to a
  second card, surrender a clone when caught, and keep the original. This is exactly the decoy problem
  analysed in `life-token-design.md`.
- **🔴 D2 — Token forgery.** If tokens aren't cryptographically signed, a Hunter (or anyone) could
  fabricate "captured" tokens to inflate their hand-in count.
- **🔴 D3 — Double hand-in.** A Hunter can hand in to their leader over BLE *and* use the bypass to
  hand the **same** token to the Master → counted twice, unless serials are deduped against a shared
  ledger.
- **🟠 D4 — Self-reissue.** If a member's own device could write a valid token, members could refill
  without visiting the leader. (Mitigated only if the signing key lives with the leader/Master, not
  the member.)

### E. Identity / authorization

- **🟠 E1 — Leader sign-up isn't authenticated.** Anyone tapping the Master could claim a leader role.
  Nothing states the Master approves/creates the leader.
- **🟠 E2 — QR path is weaker.** A QR for Phase 1/2 can be screenshotted and shared → impersonation /
  joining the wrong team. Needs one-time / signed QR.
- **🟠 E3 — Team affiliation on tokens.** Can a Hunter capture *any* card, including (if both teams had
  cards) their own team's? Tokens need a team tag so only enemy tokens count, and the A/B ↔
  Hunted/Hunters mapping must be unambiguous (the text mixes "Team B hunter" with role-by-device).

### F. Communication

- **🔴 F1 — Phone-to-phone NFC "tap to hand in" is not available off-the-shelf.** Android Beam
  (NFC P2P / SNEP) was deprecated in Android 10 and removed; two ordinary phones **cannot** exchange
  data by tapping over NFC anymore. The hand-in must use **BLE** (as the plan already suggests),
  **Wi-Fi Direct**, **QR**, or **HCE** (one phone emulates a card, the other reads it).
- **🟠 F2 — Offline dedup authority.** BLE hand-in to the leader + bypass hand-in to the Master means
  the same serial can arrive by two routes. A shared, order-independent dedup (first-consume-wins /
  union of captured serials) is required — see `life-token-design.md` §4.

### G. Device inventory / mechanics

- **🟠 G1 — Hunted members' device set is unclear.** Members carry **cards**, but do they also run the
  app (for identity/sign-up)? The card is passive; it can't authenticate who is holding it.
- **🟢 G2 — Card write capability.** The Hunted leader writes tokens to member cards over NFC (phone →
  NTAG write) — fine. The Hunter reads/wipes a card over NFC — fine. Worth stating explicitly.
- **🟢 G3 — "One token per card" is only enforceable if the card can't be cloned** or the token is
  single-consume (ties back to D1).

---

## 3. Suggested solutions

Mapped to the issues above.

### Roles (A)

- **A1 — Assign complementary roles at the Master.** When the two leaders sign up in Phase 2, the
  Master assigns **first team = Hunted, second = Hunters** (or the Master operator picks). Keep the
  "first device" idea only as a *confirmation* gesture, not the source of truth.
- **A2 — Add a confirm + reset step.** Show the chosen role on the leader's app and require an explicit
  "Confirm role" before the team is locked; allow the Master to reset a mis-set role before play starts.

### Objective / win condition (B)

- **B1 — State the goal.** Two clean options:
  1. **Survival scoring (self-contained):** Hunted score = number of tokens **still uncaptured** at
     end; Hunters score = tokens **captured**. Simple, needs no flags.
  2. **Flag variant (richer):** reintroduce flags from `life-token-design.md` — Hunted must *deliver*
     tokens to flags; Hunters deny. Pick one and commit; the rest of the design follows.
- **B2 — Master is the sole final tally.** At Phase 4 all tokens funnel to the Master, which dedups by
  **unique serial** and computes the score. This single authority also closes D3.

### Token economy (C)

- **C1 — Give each Hunted team a finite token budget**, issued by the Master to the leader at start
  (e.g. N signed tokens). The leader distributes from that pool; Hunters win by capturing enough of it.
  If you want endless play instead, make the **respawn walk** the cost (C2) and score on a timer.
- **C2 — Make the respawn loop explicit:** taken token ⇒ member must return to leader for a new one.
  That travel time is the Hunters' reward for a catch.

### Anti-cheat (D) — reuse the token model from `life-token-design.md`

- **D1 + D2 — Signed, serialized, single-consume tokens.**
  `token = Sign_key(serial, teamID, issuedAt, expiresAt, cardUID)`.
  - Signed by the **Master** (or a Master-delegated **leader key**) so members/Hunters can't forge.
  - `serial` is unique; "capture" = record that serial as consumed.
  - `cardUID` binds the token to the card (raises the bar on copy-paste cloning).
- **D1 (strong) — Decoy defeated by unique-serial accounting.** Because the Master tallies by serial at
  the end, a cloned token **cannot count twice**: if a Hunter captures serial `S`, `S` is marked
  captured, and the member's retained copy of `S` can no longer count as "survived." Handing over a
  clone is self-defeating. For a **fully offline** guarantee instead, use **NTAG424 DNA** cards so a
  working clone can't exist at all (`life-token-design.md` Path B).
- **D3 — Dedup both hand-in routes** at the Master by serial (first-consume-wins). The bypass becomes
  harmless.
- **D4 — Keep the signing key off member devices.** Only the leader/Master can mint a valid token, so a
  member must visit the leader to refill.

### Identity / authorization (E)

- **E1 — Master explicitly creates leaders.** The Master operator approves each leader at sign-up and
  issues them a signed **leader credential** (and, for Hunted, their token budget).
- **E2 — One-time / signed QR.** If using QR for Phase 1/2, make each QR a **single-use, signed
  join-code** bound to a team slot, expiring quickly, so a shared screenshot can't be reused.
- **E3 — Tag tokens with team + role.** Put `teamID`/role in the signed token and in the leader
  credential; a Hunter's app only counts **enemy** tokens. Fix the A/B ↔ Hunted/Hunters mapping to a
  single source (the Master's assignment, per A1).

### Communication (F)

- **F1 — Use BLE for phone-to-phone hand-in** (as proposed). Do **not** rely on NFC P2P between phones
  (Android Beam is gone). NFC is used only **phone ↔ card** (leader→member issue, Hunter→card capture).
  If a *tap* feel is wanted between phones, implement **HCE** (hunter phone = reader, leader phone =
  emulated card) — but BLE is simpler and more robust in the field.
- **F2 — Shared captured-serial ledger** across leaders and Master, merged by **union** (CRDT-style,
  *not* a blockchain). Store-and-forward: Hunters → leader (BLE) → Master (end/when in range). A short
  token **TTL** bounds any partition window.

### Device inventory (G)

- **G1 — State who carries what.** Suggested: every participant runs the app for identity; **Hunted
  members additionally carry one NFC card** (the token bearer); **Hunters carry only the phone**. The
  card bears the token; the phone bears the identity.
- **G2/G3 — Document the NFC operations** (leader writes NTAG, Hunter reads+wipes NTAG) and rely on the
  single-consume rule for the "one token per card" guarantee.

---

## 4. Open questions to resolve

- [ ] **Objective:** survival scoring (B1-1) or flag delivery (B1-2)?
- [ ] **Token supply:** finite budget per Hunted team (C1) or timer-based endless respawn (C2)?
- [ ] **Role source of truth:** Master assignment (recommended) vs. first-device gesture.
- [ ] **Card type:** cheap NTAG215 + serial ledger (needs some sync) vs. NTAG424 DNA (offline-proof).
- [ ] **Hand-in transport:** BLE only, or BLE + HCE tap for UX.
- [ ] **QR usage:** keep for Phase 1/2, as single-use signed codes?

---

## 5. Relationship to the other design notes

- **Token format, single-consume, TTL, Paths A/B:** `life-token-design.md`.
- **Cloning / decoy reasoning:** `scratchBook_NFC.md`.
- **Not yet written up:** reader choice (ACR122U vs ACR1252U vs RC522/PN532), provisioning tools, and
  Android `IsoDep` / NTAG424 support were discussed but not documented yet — candidate for a
  Hardware section.

This document defines the **game flow and rules**; `life-token-design.md` defines the **security**
that makes the flow cheat-resistant.
