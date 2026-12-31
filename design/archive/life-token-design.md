# Life-Token Design — Anti-Copy / Anti-Reuse

Design for how a "life" is carried, delivered, and denied in the CTF-in-the-forest game.
Two implementation paths are described: **Path A (with communication)** and **Path B (without
communication)**. Both share the same game model and security goal; they differ only in how the
"a token was consumed" fact is enforced.

> Companion notes / reasoning live in [`scratchBook_NFC.md`](scratchBook_NFC.md).

---

## 1. Game model (agreed)

- **Roles:** *scouts* carry lives to flags; *hunters* intercept lives to deny delivery.
- **Flag:** a fixed station. It counts lives delivered per team. The team holding the most
  delivered lives "colors" the flag; the team that keeps a flag colored the **longest total time**
  wins that flag.
- **Life = a token (data), not the tag.** The NFC tag is a **reusable envelope**. The token is the
  one-shot bearer credential written onto it.
- **Token lifecycle:** minted at a trusted **base** → carried by a scout → **consumed exactly once**,
  either by a **flag** (counts for the team) or by a **hunter** (denied). After consumption the scout
  walks back to base, loads a **fresh** token, and tries again.
- **Hunter's real purpose:** lives respawn at base, so hunters do not destroy a finite pool — they
  **impose the walk-back-to-base cost**. Catching a scout is valuable because it forces a slow reload trip.

### Hardware assumption

- Cheap NTAG213/215/216 tags (AliExpress). Factory UID, plain rewritable memory, **no usable crypto**.
  These can always be cloned; the design never relies on the tag being unclonable.
- Path B additionally offers an **NTAG424 DNA** variant where the tag *does* have real crypto.

---

## 2. The security goal (one sentence)

**Getting a token taken must burn the genuine token**, so a scout cannot "fake being caught" — i.e.
hand a hunter a worthless copy while the real token still reaches the flag.

Three concrete exploits must all be closed:

| Exploit | What the scout does | Must result in |
|---|---|---|
| **Double-delivery** | Deliver a token, reload a backup copy, deliver again | Second delivery **rejected** |
| **Decoy / fake-capture** | Let a hunter take a copy, deliver the real one | Handing over a copy **burns the real one** |
| **Forgery** | Mint a life without visiting base | **Rejected** (bad signature / bad crypto) |

Forgery is closed the same way in both paths: **only the base holds the minting key**, and flags/hunters
only ever *verify*. The difference between the paths is how double-delivery and decoy are closed.

---

## 3. Token format (shared by both paths)

A token is a compact, signed record written into the tag's NDEF area:

```
token = {
  v         : format version
  serial    : 16 random bytes         # unique per mint — the identity of THIS life
  teamID    : which team it scores for
  issuedAt  : mint timestamp (base clock)
  expiresAt : issuedAt + TTL           # short validity window (see §6)
  tagUID    : UID of the tag it was written to   # UID binding
  sig       : Sign_baseKey( all fields above )
}
```

- `serial` is the anti-reuse handle. "Consuming" a life means marking **its serial** consumed.
- `sig` is an Ed25519 (or ECDSA-P256) signature. The **private key lives only at base**; flags and
  hunters carry the **public key** to verify. No field device can mint a life.
- `tagUID` binds the token to the physical tag it was issued on (cheap defense against copy-paste
  onto a blank tag; see §5).

Verification any consumer runs **before** honoring a token:

1. `sig` valid under the base public key.
2. `now <= expiresAt` (not stale).
3. `tagUID` in the token == UID actually read from the tag in hand.
4. Path-specific freshness / consumption check (§4).

---

## 4. The two paths

### Path A — WITH communication (cheap tags + shared ledger)

**Principle: first-consume-wins on a shared ledger.** The first consumer of a `serial` — flag *or*
hunter — burns it; every later presentation of that `serial` is rejected everywhere.

Why this closes the exploits:

- **Double-delivery:** flag records `serial` on first delivery; the reloaded backup hits an
  already-consumed serial → rejected.
- **Decoy:** scout hands a hunter a copy of `S`; the hunter consumes `S` → `S` is now burned →
  the scout's "real" copy is rejected at the flag. **Faking a capture burns your own life.**

**Who is authoritative:** the **base + flags are fixed stations** — connect them into one ledger
(local Wi-Fi / small hub / LoRa). That covers minting and delivery. The open problem is the
**mobile hunters**; two ways to fold them in, cheapest first:

- **A1 — Hunter cash-in points (recommended).** Hunters do *not* burn a token in the field. They
  carry taken tokens back to a **hunter base** and register them there. Combined with a **short TTL**
  (§6), a scout cannot stash a backup and outrun the sync — the backup expires before it becomes
  useful. Minimal infrastructure: only fixed stations are networked.
- **A2 — Hunter relay.** Give hunters a device that reports captures over cellular/LoRa when it can.
  Latency of seconds-to-a-minute is fine, because the scout still has to physically walk to a flag.

**Ledger data:** a set of consumed `serial`s plus, for delivered ones, `{serial, teamID, flagID,
timestamp}` so flags can compute "most lives" and "longest colored." Stations reconcile by union of
their consumed-sets (a serial consumed anywhere is consumed everywhere) — order-independent and
merge-safe.

**Failure behavior:** if a station is briefly offline, it keeps accepting tokens locally and
reconciles on reconnect. During a partition there is a small window where a copy could be honored in
two places; the short TTL bounds it, and on merge the duplicate is detectable (same serial, two
consumers → flag it, keep the earliest). Keep the TTL shorter than your worst-case sync gap.

**Tag hardware:** cheapest NTAG215 is fine — it only carries signed data.

---

### Path B — WITHOUT communication (crypto tags, fully offline)

No ledger, no field network. The token is bound to a **clone-proof chip identity**, so a scout
**cannot make a working backup at all** — copies simply fail verification. Because copies can't
exist, first-consume-wins isn't needed: exclusive possession of the one genuine chip *is* the scarcity.

**Hardware:** **NTAG424 DNA** (AES-128, SUN/SDM). On every tap the chip increments an internal
counter and computes a **CMAC over UID+counter with a key that never leaves the chip**. It also
supports authenticated file access (a "consume" state that only a key-holder can write).

**Token binding:** at base, the token authorizes *this specific chip* for one life this round:

```
token = Sign_baseKey( serial, teamID, issuedAt, expiresAt, chipID )   # chipID = NTAG424 identity
```

**Consumer check (flag or hunter), fully offline:**

1. Verify `sig` and `expiresAt` as in §3.
2. **Challenge the chip:** read its live SUN/CMAC. Valid + counter advanced ⇒ this is the genuine
   physical chip, not a copy. A cloned tag can only replay a stale CMAC ⇒ **fails**.
3. **Consume on the chip:** perform an authenticated write that marks the life spent (advance a
   "spent" file / state via the consume key). The genuine scout truly loses the life; there is no
   backup to fall back on because backups never authenticated in the first place.

**Reload:** scout returns to base; base re-authorizes the same physical tag for a new round (new
`serial`, fresh state).

**Keys on field devices:**
- Flags/hunters need the **base public key** (verify) — public, safe to distribute.
- To *consume* on the chip they need the **consume key**. Exposure risk is low: with it a scout could
  at most spend their own tag (pointless) — it does **not** let anyone mint a life (that still needs
  the base private key). Store it in the app with normal obfuscation; rotate per game if paranoid.

**Cost:** ~€0.40–0.80 per NTAG424 DNA tag vs. a few cents for NTAG215. That buys the offline guarantee.

---

## 5. UID / chip binding (defense in depth)

- **Path A:** include `tagUID` in the signed token and check it against the tag in hand. Stops the
  casual "read blob → paste onto a blank tag" clone. It does **not** stop a UID-changeable "magic"
  tag, but those are rarer and it raises attacker effort a lot — sufficient for scouts. The ledger
  (§4) is the real guarantee; UID binding just removes the lazy attack.
- **Path B:** binding is to the **NTAG424 chipID + live CMAC**, which a magic tag cannot forge. This
  is a real cryptographic bind, not a speed bump.

---

## 6. Shared hardening (both paths)

- **Short token TTL (`expiresAt`).** The single most important knob in Path A: it bounds how long a
  copy can survive before sync catches it. Set TTL **shorter than your worst-case sync gap** — a few
  minutes is typical for a live game and still lets a scout make a delivery run.
- **Rate-limit reloads at base.** "Max N lives per scout per X minutes" caps farming even if a copy
  slips through, and tunes game pace.
- **Lock the tag where possible.** On NTAG21x set the PWD/PACK and lock config pages so players can't
  casually rewrite tags. Note the password crosses NFC in clear and is sniffable — treat it as a speed
  bump, not a wall. On NTAG424 use proper key-protected files.
- **Clock discipline.** TTL and "longest colored" both depend on time. Sync station clocks (Path A: at
  reconnect; Path B: at base before each round). A drifting flag clock corrupts the win calculation.

---

## 7. What actually needs the most engineering care

Not the tag crypto — the **flag stations as tally/clock keepers**:

- They own "most lives delivered" (per team, per flag) and "longest colored" (time integral of who
  led). This needs a consistent, tamper-resistant record and roughly synced clocks.
- A flag phone that dies or desyncs mid-game corrupts the result more surely than any cloned tag.
- Budget reliability effort here: persistent local storage, station-to-station reconciliation
  (Path A), and a clear rule for computing "longest colored" from delivery/consume events.

---

## 8. Recommendation

- **Default: Path A (A1 — cash-in points).** Keeps the cheap AliExpress tags, makes the decoy strategy
  self-sabotage, and only requires the **fixed** stations to be networked — not the whole forest.
- **Upgrade: Path B (NTAG424 DNA).** Choose it if field networking in the dark is a dealbreaker and you
  want the guarantee with **zero infrastructure**, accepting the higher per-tag cost.

Both paths share §3 (token format), §5 (binding), §6 (hardening), and §7 (flag-station reliability),
so you can prototype on Path A and switch to Path B by swapping tags + the freshness check without
redesigning the game.

---

## 9. Open items to decide

- [ ] TTL value (drives Path A's safety margin).
- [ ] Reload rate-limit (drives game pace).
- [ ] Path A: hunter cash-in (A1) vs. relay (A2) — infrastructure vs. field-connectivity trade.
- [ ] Exact "longest colored" formula (continuous time integral vs. sampled snapshots).
- [ ] Key management: base private key custody; Path B consume-key rotation per game.
