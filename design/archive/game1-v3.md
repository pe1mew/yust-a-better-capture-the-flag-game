# Game 1 — Functional Foundation

Functional description of the game flow (v3), the decisions taken so far, and the remaining open
issues with suggested solutions. The token security model this builds on is in
[`life-token-design.md`](life-token-design.md); earlier reasoning on cloning and decoys is in
[`scratchBook_NFC.md`](scratchBook_NFC.md).

**Design principle:** the app enforces **token integrity**: tokens can't be forged, copied to count
twice, or handed in twice. **Play rules** (which role each team takes, the play area, where the
issuer and collectors stand) are an **oral agreement** between the teams.

---

## 1. Functional description (v3)

### Roles and devices

| Role | Team | Device | Does |
|---|---|---|---|
| Game Master | — | PC/tablet + ACR1252U + game software, or Android phone + app | Prepares the cards, starts the game, signs up team leaders, makes the final tally |
| Team leader | Both | Phone + app | Forms the team. In the hunted team the leader is also the **issuer**: writes tokens onto carriers' cards |
| **Collector** | Both | Phone + app | Hunted: collects the tokens carriers deliver. Hunters: collects the tokens hunters capture |
| **Carrier** | Hunted | NTAG424 DNA card | Carries one token at a time from the issuer to the hunted collector |
| **Hunter** | Hunters | Phone + app | Takes tokens off carriers' cards; hands them in to the hunters' collector |

### Before the game — card preparation

- The cards are **NTAG424 DNA**, so they can't be copied. They are prepared once and reused across
  games (see N10): the Master (ACR1252U) or a phone with the app replaces the factory keys and
  protects the token storage on each card.

### Phase 1 — Game start

- The **initiator** starts the game and becomes the **Game Master**.
- The Master runs on a PC/tablet with an ACR1252U and the game software, or on an Android phone with
  the app.
- The Master sets the **game configuration** (see below): game type, end time and, depending on the
  type, the token budget and the optional distance checks.

### Phase 2 — Team creation (QR)

- Each **team leader signs up** by scanning a **sign-up QR code** shown by the Master. The QR carries
  the game configuration, so the leader's phone knows the rules and which further sign-ups it may
  offer (see Sign-up chain).
- Two teams are created: **A** and **B**.

### Phase 3 — Team forming and roles

- Which role each team plays is an **oral agreement** between the teams. Both teams may take the
  same role, for example two hunted teams racing each other.
- Every team leader enrolls **one collector**. The collector doesn't affect the team's role.
- The team's role is set by the **first card or hunter** enrolled:
  - an **NFC card** → the team is **Hunted**;
  - a **hunter's phone** → the team is **Hunters**.
- Phones join a team by scanning a **QR code** shown on the leader's phone (phone-to-phone NFC is
  not available on Android). Cards are enrolled by tapping them on the leader's phone.

**Hunted team**

- A carrier with an **empty** card taps it on the issuer's phone and receives **one token**. A card
  holds at most one token.
- The carrier transports the token to the team's collector. The collector takes the token off the
  card and counts it as **delivered**.
- The carrier, now with an empty card, returns to the issuer for a new token.

**Hunters team**

- A hunter who **catches** a carrier takes the token off the carrier's card with their phone.
- Hunters hand in captured tokens to their team's collector over **BLE**.

### Phase 4 — End and scoring

- The game ends at the **end time** from the sign-up QR. In the limited type the teams may stop
  earlier, by agreement, once all tokens are used up; no phone can see that on its own.
- Both collectors hand in their tokens to the Master over **BLE**. **Bypass:** a hunter may hand in
  directly to the Master.
- The Master counts every token **once**. Each team scores the tokens its collector collected:
  - Hunted team: tokens **delivered**: transported to its collector without being captured.
  - Hunters team: tokens **captured** before they reached the hunted collector.
- **The team with the most collected tokens wins.**

### Game configuration (in every sign-up QR)

| Setting | Value |
|---|---|
| Game type | Unlimited tokens + time limit, or limited tokens |
| End time | Always set |
| Token budget *N* | Limited type only |
| Minimum travel time *T_min* | Optional (N3) |
| Minimum distance *D_min* | Optional, uses GPS (N3) |
| Master's clock | Reference time, so offline phones agree on the end |
| Team public keys | To verify any token offline (§4) |

### Sign-up chain

Each sign-up passes the game configuration on, plus a **grant** that says what the new phone is.

| Who signs up | How | Receives | May enroll next |
|---|---|---|---|
| Team leader | Scans the Master's QR | Configuration + team signing key | One collector, plus cards (→ Hunted) **or** hunters (→ Hunters) |
| Collector | Scans the leader's QR | Configuration + collector grant | Nobody |
| Hunter | Scans the leader's QR | Configuration + hunter grant | Nobody |
| Carrier card | Tapped on the leader's phone | Registered to the team | — |

Each phone takes its behaviour from the configuration and its grant, and refuses anything the game
type doesn't allow.

### Communication

| Link | Transport |
|---|---|
| Sign-up: Master → leader; leader → collector, hunters | QR code |
| Enroll, issue, collect, capture: phone ↔ card | NFC |
| Hand-in: hunter → hunters' collector; collectors → Master; bypass hunter → Master | BLE |

### Future

- **Electronic flags** as an optional game mode (flag model in `life-token-design.md`).

---

## 2. Decisions

### Round 1

| # | Issue | Decision |
|---|---|---|
| 1 | No win condition; end-of-game accounting unspecified | A collector per hunted team; carriers transport tokens from the issuer (team leader) to the collector. Winner: the team with the most collected tokens. *(Extended in round 2: both teams get a collector.)* |
| 2 | Both teams can end up with the same role | Allowed. Roles are an oral agreement between the teams. Electronic flags will be added later as an option. |
| 3 | Token supply unbounded | Game options: unlimited tokens with a time limit, or a limited number of tokens. |
| 4 | Cloning/decoy, forgery, double hand-in | Signed tokens with a unique serial; the Master counts each serial once. |
| 5 | Phone-to-phone NFC not available | QR codes for sign-up; BLE for token exchange between hunter and Master/team leader. |

### Round 2

| # | Issue | Decision |
|---|---|---|
| Scoring | Do the hunters' captured tokens count as their "collected tokens"? | **Yes.** |
| N1 | Enrolling the collector could turn a hunted team into hunters | **Both teams get a collector.** The hunted collector collects delivered tokens; the hunters' collector collects captured tokens. The collector doesn't set the role. |
| N2 | A serial could be both collected and captured | Cards are **NTAG424 DNA**, so they can't be copied. **Capture beats collect** stays as the rule. |
| N3 | Issuer–collector distance not enforced | **As proposed:** fixed spots by oral agreement; optional minimum travel time and/or GPS distance. |
| N4 | Game end needs a shared clock and an end condition | **End time and game type go in the sign-up QR.** Phones in the chain know how to behave and which further sign-ups are allowed. |
| N5 | Enforcing a token budget offline | **As proposed:** serial = (team, counter); the Master rejects counters above *N*. |
| N6 | Hunters camping at the issuer or collector | **Intended** part of the game; no safe zones. |

---

## 3. Open issues

🔴 breaks the game / exploitable · 🟠 needs a decision · 🟢 minor

### N10 🟠 — NTAG424 cards must be prepared before first use

NTAG424 DNA cards ship with **all-zero factory keys**. Left like that, anyone with an NFC phone can
authenticate, rewrite a used token back onto its card, or change the card's settings.

**Solution:** a one-time preparation step, on the Master's ACR1252U or a phone with the app:

- Replace the factory keys with **card-specific keys**, derived from a card master key and the
  card's UID.
- Set the token storage so **writing requires a key**.

This is what the ACR1252U at the Master is for, now that sign-up uses QR codes.

### N11 🟢 — Offline card checks need a key inside the apps

NTAG424 uses AES, a symmetric cipher: to authenticate a card, the issuer, collector and hunter apps
need the card master key, and that same key can rewrite cards. A player who extracts it from the app
could put a used token back onto its card.

**Why it's acceptable:** restoring a token never gains anything, because of the Master's rules:

- Captured, then restored and delivered → capture beats collect, so it still counts for the hunters.
- Delivered, then restored and delivered again → the collector rejects a serial it has already
  collected, and the Master counts each serial once.
- Forging a *new* token needs the team signing key, which only the issuer holds (unless its QR is
  photographed, see N12).

Keep the app private (not on a public store), and re-prepare the cards with a new key if it leaks.

### N12 🟠 — Grants in the sign-up chain must be checkable

A phone's role comes from a QR code. Without checks, anyone could make a QR that turns their phone
into a collector, for example a second hunted collector right next to the issuer. A photographed QR
gives a second phone the same role.

**Solution:** the leader's credential is the team signing key it receives from the Master's QR. The
leader signs its collector's and hunters' grants with that key. Every hand-in carries the grant, and
the Master counts only hand-ins whose grant verifies against the team keys it created. A photographed
QR still works on a second phone, but the damage is bounded by the token budget (N5), the fixed spots
(N3), and the Master counting each serial once.

### N13 🟢 — An accidental first enrollment locks the wrong role

The first card or hunter enrolled sets the team's role, so one wrong tap decides it.

**Solution:** show the role and ask for a confirmation before it locks; let the Master reset a team's
role before play starts.

### Still open from round 2

- **N7 🟠 — Scores live on a few phones until the end.** Collected and captured tokens sit on
  collectors' and hunters' phones until hand-in; a dead battery (cold night) or a crashed app loses
  points. **Solution:** write every event to storage immediately, carry power banks, and optionally
  mirror a collector's list to the Master over BLE when in range.
- **N8 🟢 — Taking a token must be atomic (card tearing).** A card pulled away halfway through being
  emptied can keep its token after it was already counted. **Solution:** empty the card → read it
  back to confirm it's empty → only then record the token. Same order for collectors and hunters.
- **N9 🟢 — BLE practicalities.** The device handing in (hunter, collector) advertises and the
  receiver (collector, Master) connects; that also suits a PC Master, which handles the connecting
  side much more easily. Check that your phones support BLE peripheral mode; a PC Master needs a
  Bluetooth LE adapter; use (multi-part) QR codes as a fallback.

---

## 4. Token format for Game 1 (NTAG424 DNA)

### Keys

| Key | Lifetime | Where it lives | Used for |
|---|---|---|---|
| Card keys | Long-lived; cards are reused | On each card, derived from the card master key + UID | Authenticating a card; write access to its token |
| Card master key | Long-lived | In the app | Deriving card keys (N11) |
| Team signing key, one per team | One game | Private: that team's leader, from the Master's QR. Public: in every sign-up QR | The issuer signs tokens; the leader signs its collector's and hunters' grants |

The Master creates both teams' signing keys at game start, before it knows which team will be
hunted, and puts **both public keys in every sign-up QR**. Every phone can then verify any token
offline, including the other team's.

### Token

```
token  = Sign_teamKey( v, teamID, counter, issuedAt, cardUID, [gpsPos] )
serial = (teamID, counter)
```

- About **90 bytes** with a 64-byte signature (Ed25519 or ECDSA P-256). The NTAG424's memory is fixed
  files of 32, 256 and 128 bytes; the token fits the 128-byte file. Because the team public keys
  travel in the sign-up QR, the card doesn't need to carry an issuer credential (that would take about
  200 bytes, which would still fit the 256-byte file).
- **`counter`** makes the serial unique and enforces the budget in the limited type (N5). The issuer
  stores it persistently, so an app restart never reissues a serial.
- **`cardUID`** binds the token to its card: written onto any other card, it fails the check.
- **`gpsPos`** only when the minimum-distance check is on (N3).

### Card operations

- **Issue (issuer):** authenticate with the card → check it's enrolled in the team and empty → write
  the token.
- **Collect / capture (collector / hunter):** authenticate with the card, which proves it's a genuine
  card → read the token → check the signature, that `cardUID` matches, and the team rule → empty the
  card → read it back to confirm (N8) → record the token.
- **Team rule:** the hunted collector accepts only its own team's tokens; a hunter accepts only the
  other team's tokens.

### Master final tally

1. Verify each hand-in's grant (N12) and each token's signature.
2. Drop events after the end time and, in the limited type, counters above *N*.
3. Any serial handed in by a hunter or the hunters' collector → **captured**, for the hunters' team
   (capture beats collect).
4. Remaining serials from the hunted collector → **delivered**, for the hunted team.
5. Each serial counts once. The team with the most wins.

---

## 5. Open questions

- [ ] **Hand-in point:** hunters hand in to their collector (or, as the bypass, to the Master), and no
      longer to their team leader. Confirm?
- [ ] **Parameters:** game duration, token budget *N*, and whether to switch on *T_min* / *D_min*.
- [ ] **Card preparation:** on the Master's ACR1252U, or in the phone app?
- [ ] **Card master key:** accept that it lives in the app (N11), with the app kept private?
- [ ] **N7–N9, N13:** adopt the recommendations?

---

## 6. Relationship to the other design notes

- **Token model, single use, paths A/B:** `life-token-design.md`. Game 1 uses Path B's NTAG424 cards
  (no network needed during play) and settles everything in the Master's final tally.
- **Cloning / decoy reasoning:** `scratchBook_NFC.md`.
- **Not yet written up:** reader choice (ACR122U vs ACR1252U vs RC522/PN532), provisioning tools,
  and Android `IsoDep` / NTAG424 support were discussed but not documented yet. Candidate for a
  Hardware section.

This document defines the **game flow and rules**; `life-token-design.md` defines the **security**
that makes the flow cheat-resistant.
