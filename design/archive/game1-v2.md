# Game 1 — Functional Foundation

Functional description of the game flow (v2), the decisions from the first analysis round, and a
second analysis of open and new issues with suggested solutions. The token security model this
builds on is in [`life-token-design.md`](life-token-design.md); earlier reasoning on cloning and
decoys is in [`scratchBook_NFC.md`](scratchBook_NFC.md).

**Design principle:** the app enforces **token integrity**: tokens can't be forged, copied to count
twice, or handed in twice. **Play rules** (which role each team takes, the play area, where the
issuer and collector stand, safe zones) are an **oral agreement** between the teams.

---

## 1. Functional description (v2)

### Roles and devices

| Role | Team | Device | Does |
|---|---|---|---|
| Game Master | — | PC/tablet + ACR1252U + game software, or Android phone + app | Starts the game, signs up team leaders, makes the final tally |
| Team leader = **Issuer** | Hunted | Phone + app | Forms the team, writes tokens onto carriers' cards |
| **Collector** | Hunted | Phone + app | Takes delivered tokens off carriers' cards and counts them |
| **Carrier** | Hunted | NFC card | Carries one token at a time from issuer to collector |
| Team leader | Hunters | Phone + app | Forms the team, receives captured tokens from hunters |
| **Hunter** | Hunters | Phone + app | Takes tokens off carriers' cards; hands them in |

### Phase 1 — Game start

- The **initiator** starts the game and becomes the **Game Master**.
- The Master runs on a PC/tablet with an ACR1252U and the game software, or on an Android phone with
  the app.
- The Master selects the **game option** and its parameters (see Game options).

### Phase 2 — Team creation (QR)

- Each **team leader signs up** by scanning a **sign-up QR code** shown by the Master.
- Two teams are created: **A** and **B**.

### Phase 3 — Team forming and roles

- Which role each team plays is an **oral agreement** between the teams. Both teams may take the
  same role, for example two hunted teams racing each other.
- The team's role is set by the **first device enrolled** after the leader signs up:
  - an **NFC card** → the team is **Hunted**;
  - a **smartphone** → the team is **Hunters**.
- Phones join a team by scanning a **QR code** shown on the leader's phone (phone-to-phone NFC is
  not available on Android). Cards are enrolled by tapping them on the leader's phone.

**Hunted team**

- The team leader is the **issuer**. A carrier with an **empty** card taps it on the issuer's phone
  and receives **one token**. A card holds at most one token.
- The team has one **collector**. A carrier taps their card on the collector's phone; the collector
  takes the token off the card and counts it.
- The carrier, now with an empty card, returns to the issuer for a new token.

**Hunters team**

- A hunter who **catches** a carrier takes the token off the carrier's card with their phone.
- Hunters hand in captured tokens to their team leader over **BLE**.

### Phase 4 — End and scoring

- The game ends according to the game option (time limit, or tokens used up).
- The hunters' team leader hands in the captured tokens to the Master over **BLE**. **Bypass:** a
  hunter may hand in directly to the Master.
- The collector hands in its collected tokens to the Master the same way (BLE).
- The Master counts every token **once** and declares the winner: **the team with the most
  collected tokens.**
  - Hunted team: tokens delivered to its collector.
  - Hunters team: tokens captured *(working assumption, to confirm)*.

### Game options

- **Unlimited tokens + time limit:** the issuer issues as many tokens as needed; the game ends at a
  fixed time.
- **Limited tokens:** each hunted team gets a fixed number of tokens; the game ends when all are
  used up (collected or captured).

### Communication

| Link | Transport |
|---|---|
| Sign-up: leader ↔ Master, member phone ↔ leader | QR code |
| Issue / collect / capture: phone ↔ card | NFC |
| Hand-in: hunter → leader; hunter, leader or collector → Master | BLE |

### Future

- **Electronic flags** as an optional game mode (flag model in `life-token-design.md`).

---

## 2. Decisions — analysis round 1

| # | Issue (round 1) | Decision |
|---|---|---|
| 1 | No win condition; end-of-game accounting unspecified | Each hunted team has a **collector**; carriers transport tokens from the **issuer** (team leader) to the collector. Winner: the team with the **most collected tokens**. |
| 2 | Both teams can end up with the same role | **Allowed.** Roles are an oral agreement between the teams. Electronic flags will be added later as an option. |
| 3 | Token supply unbounded | **Game options:** unlimited tokens with a time limit, or a limited number of tokens. |
| 4 | Cloning/decoy, forgery, double hand-in | **Use the fix:** signed tokens with a unique serial; the Master counts each serial once. |
| 5 | Phone-to-phone NFC not available | **QR codes** for sign-up; **BLE** for token exchange between hunter and Master/team leader. |

Resolved as a consequence: leader approval (the Master approves a leader by showing the sign-up QR),
double hand-in across two routes (the Master dedups), the device inventory (table in §1), and
self-reissue (only the issuer's phone can create tokens; carriers hold only cards).

---

## 3. Analysis round 2 — open and new issues

🔴 breaks the game / exploitable · 🟠 needs a decision · 🟢 minor

### N1 🔴 — Enrolling the collector can turn a hunted team into hunters

The first device sets the role, and a phone means Hunters. The collector is a phone: if the leader
enrolls the collector before any card, the team becomes Hunters.

**Solution:** role-typed QR codes. The leader's app shows either a **hunter QR** or a **collector
QR**. The first enrollment sets the role: a card **or a collector** → Hunted; a hunter → Hunters.
After that the app only offers enrollments that fit the role (hunted: cards + one collector;
hunters: hunter phones). Show the role and ask for a confirmation before it locks, so an accidental
first enrollment can be undone (the accidental-role-lock issue from round 1).

### N2 🔴 — The same serial can be both collected and captured

There are now two kinds of consumer. A cloned token can be delivered to the collector while its copy
is surrendered to a hunter; the Master then sees the serial twice.

**Solution: capture beats collect.** A serial that appears in any hunter's hand-in counts as
captured, never as collected.

- Cloning is always self-defeating, in any order: a copy surrendered even *after* delivery cancels
  the delivery.
- No clocks are needed to settle the conflict (unlike "earliest wins").
- Honest play is unaffected: the collector empties the card, so an honest carrier never holds that
  serial again.

### N3 🔴 — The issuer–collector distance isn't enforced

Nothing stops a hunted team from standing the issuer next to the collector, or running a second
issuer phone from a photographed sign-up QR. The transport leg, and with it the hunt, disappears:
unlimited points in the time-limit option, all tokens delivered at once in the limited option.

**Solution:** by default, **oral agreement**: the issuer (start) and the collector stand at agreed
fixed spots, far apart. Optional electronic checks, chosen per game:

- **Minimum travel time:** the collector rejects a token delivered sooner than *T_min* after
  `issuedAt`. Caps the delivery rate.
- **Minimum distance:** the issuer stamps its GPS position into the token; the collector rejects
  tokens issued closer than *D_min*. Forces real transport. GPS under trees is roughly 5–20 m
  accurate, so pick *D_min* generously.

Electronic flags (future) solve this structurally with fixed stations.

### N4 🟠 — The end of the game needs a shared clock and a clear end condition

- **Time limit:** devices are offline but must agree on the end time; tokens collected or captured
  after the end must not count.
- **Limited tokens:** "the game ends when all tokens are used up" never triggers if a carrier drops
  out still holding a token.

**Solution:** the sign-up QR carries the Master's current time and the end time, and the leader's
enrollment QR passes both on to the team's phones. Every collect and capture is timestamped; the
Master ignores events after the end. The limited option also gets a safety time limit. Tokens still
on cards at the end count for nobody.

### N5 🟠 — Enforcing a token budget offline

In the limited option the issuer works offline. How do you guarantee no more than *N* tokens, even
if the issuer's credential is copied to a second phone?

**Solution:** the sign-up QR gives the issuer a Master-signed credential with its team ID and quota
*N*. Each token's serial is `(issuerID, counter)` with counter 1…*N*. The Master counts each serial
once and rejects counters above *N*, so a copied credential can never push the total above *N*. The
issuer must store its counter persistently, so an app restart never reissues a serial.

### N6 🟠 — Hunters can camp at the issuer or the collector

Every carrier must pass both spots, so hunters waiting there catch everyone.

**Solution:** oral agreement: a **safe zone** around the issuer and the collector (for example
10–20 m) where catching isn't allowed. Optionally, a collector that may move.

### N7 🟠 — Scores live on a few phones until the end

Collected tokens stay on the collector's phone, and captured ones on hunters' and the leader's
phones, until hand-in. A dead battery (cold night) or a crashed app loses points.

**Solution:** write every event to storage immediately, so it survives an app crash or restart;
carry power banks; optionally mirror the collector's list to the issuer or Master over BLE when in
range.

### N8 🟢 — Taking a token must be atomic (card tearing)

A card pulled away halfway through being emptied can keep its token after the token was already
counted.

**Solution:** empty the card → read it back to confirm it's empty → only then record the token. A
failed attempt records nothing, and the carrier taps again. Same order for the collector and hunters.

### N9 🟢 — BLE practicalities

- One side advertises (peripheral), the other connects (central). Let the device handing in (hunter,
  collector) advertise and the receiver (leader, Master) connect. That also suits a PC Master, where
  acting as a BLE central is much easier than acting as a peripheral.
- Most Android phones support BLE peripheral mode, but not all; check the phones you'll use.
- A PC Master needs a Bluetooth LE adapter.
- Fallback: hand in through (multi-part) QR codes if BLE fails.

### Still open from round 1

- 🟠 **A sign-up QR can be photographed and reused.** Show QR codes only on demand and let them expire
  quickly. The damage is bounded anyway, by N3 (distance) and N5 (budget).
- 🟠 **Tokens must carry their team.** The collector accepts only its own team's tokens, and the issuer
  writes only to its own team's enrolled cards. Covered by `teamID` in the issuer credential (§4).

---

## 4. Token format for Game 1 (applying decision 4)

In `life-token-design.md` the base signs every token. In Game 1 the **issuer** (team leader) creates
tokens in the field, so the Master **delegates** signing to it with a credential:

```
issuerCredential = Sign_masterKey( issuerID, issuerPubKey, teamID, quota, endTime )
token            = Sign_issuerKey( v, issuerID, counter, issuedAt, cardUID, [gpsPos] )
card contents    = issuerCredential + token
```

- **Anyone holding the Master public key** (from the sign-up QR) can verify a card offline: check the
  credential with the Master key, then the token with the issuer key inside the credential. Hunters
  can verify the other team's tokens too.
- **Serial** = `(issuerID, counter)`: unique, and bounded by `quota` in the limited option (N5).
- **`cardUID`** binds the token to its card: copying it to another card fails unless the attacker uses
  a UID-changeable "magic" card. The Master's serial count (N2) covers that case.
- **Size:** with Ed25519 or ECDSA P-256 (64-byte signatures) the card contents come to about 200 bytes
  plus NDEF overhead. That fits an **NTAG215 (504 bytes)** or NTAG216, **not an NTAG213 (144 bytes)**.
- **No mid-game sync, no token expiry.** Game 1 scores only at the end, when the Master has every
  hand-in in view, so conflicts are settled there (N2). The collector only has to reject a serial it
  has already collected itself. Cheap NTAG215 cards are enough; NTAG424 DNA isn't needed for Game 1.

**Master final tally:**

1. Verify every handed-in token (credential + signature).
2. Drop events after the end time (N4) and counters above the quota (N5).
3. Any serial a hunter handed in → captured, for the hunters' team (N2).
4. Remaining serials from a collector → collected, for that hunted team.
5. Each serial counts once. The team with the most wins.

---

## 5. Open questions

- [ ] **Scoring:** do the hunters' captured tokens count as their "collected tokens" in the comparison?
- [ ] **N1:** role-typed QR codes, where enrolling a collector also sets Hunted?
- [ ] **N2:** capture beats collect?
- [ ] **N3:** distance rule: oral only, or also a minimum travel time and/or GPS distance?
- [ ] **Parameters:** time limit, token budget *N*, *T_min*, *D_min*, safe-zone radius.
- [ ] **Master hardware:** with QR sign-up, is the ACR1252U still needed at the Master? (Possible
      uses: preparing and locking cards, future electronic flags.)
- [ ] **Cards:** NTAG215 (or 216)? NTAG213 is too small for the token.

---

## 6. Relationship to the other design notes

- **Token model, single use, TTL, paths A/B:** `life-token-design.md`. Game 1 adds delegated signing
  by the issuer (§4).
- **Cloning / decoy reasoning:** `scratchBook_NFC.md`.
- **Not yet written up:** reader choice (ACR122U vs ACR1252U vs RC522/PN532), provisioning tools,
  and Android `IsoDep` / NTAG424 support were discussed but not documented yet. Candidate for a
  Hardware section.

This document defines the **game flow and rules**; `life-token-design.md` defines the **security**
that makes the flow cheat-resistant.
