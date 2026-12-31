# NFC-scratchBook

This file holds ideas and suggestions for dealing with NFC








The key realization for your setup: **a cheap AliExpress tag can always be cloned, and nothing you store statically on it can prevent that cryptographically.** Those tags (almost certainly NTAG213/215/216) have a factory UID and plain memory — an attacker with another phone can read every page and write it to a "magic" tag. So you cannot make the *tag* unclonable. What you *can* do is make a **clone worthless**, and that's where you should put all your effort.

## The core trick: make a "life" a single-use token, not a copyable value

Don't let the tag *be* a life. Let the tag *carry a one-time claim ticket* that your app burns on redemption.

Each life-token is a signed blob:

```
token = Sign_serverkey( lifeID ‖ serial ‖ tagUID ‖ issuedAt )
```

- **`serial`** is a unique random nonce, one per life.
- Signed with a key baked into your app (sender and receiver are under your control, as you said — so the app holds the verify key, and only the issuer holds the sign key).

Redemption rule in the receiving app:

1. Verify the signature (rejects home-made / forged tokens).
2. Check `serial` against a **redeemed-set** the app keeps. If it's already there → **reject as a copy.**
3. Otherwise, accept the life and add `serial` to the redeemed-set forever.

A clone carries the *same serial*, so the second tap — whether it's the same tag re-tapped or a cloned tag — hits an already-burned serial and is refused. Copying gains nothing.

## Binding to the tag UID (a cheap extra barrier)

Include the tag's UID inside the signed blob and have the app check that the token's UID matches the physical tag it's reading. Now a player can't just copy the *data* onto a blank tag — the UID won't match, and they can't re-sign. This stops casual "read blob, paste onto new tag" cloning. It does **not** stop someone using a UID-changeable "magic" tag, but those are rarer and it raises the effort a lot — plenty for scouts.

## The one hard part: offline sync in the forest

The redeemed-set defends perfectly **within one app instance**. The gap is redeeming the same clone on *two different phones* that each haven't seen the serial. How much this matters depends on your game:

- **If each life has a designated receiver** (sender→receiver as you described earlier): put the receiver's ID in the signed blob. Only that phone will honor it, and it burns the serial on first use. Two-phone attack doesn't apply. This is the clean case and needs **no connectivity**.
- **If lives float freely** (anyone can redeem any life): you need the redeemed-set shared across phones. In a dark forest with poor signal, do **opportunistic sync** — phones gossip their redeemed-sets over Bluetooth/local Wi-Fi when near a base station or each other, and/or push to a server whenever a bar of signal appears. Between syncs, cap the damage with a **short validity window** (`issuedAt` + a few minutes) so a captured token can't be hoarded and replayed later.

## Extra cheap hardening

- **Time-box tokens.** A short expiry means a sniffed/cloned token is only useful for minutes, which for a live game is often enough on its own.
- **Rate-limit per player.** "Max N lives per 10 minutes" caps any farming even if a clone slips through.
- **Set the NTAG password (PWD/PACK) and lock config** to stop players casually rewriting your tags — but know the password crosses NFC in clear and can be sniffed, so treat it as a speed bump, not a wall.

## If you want real tag-level anti-clone

Upgrade the hardware to **NTAG424 DNA** instead of NTAG213/215. It does AES-based **SUN/SDM**: on every tap the tag increments an internal counter and computes a CMAC over UID+counter with a key that *never leaves the chip*. Your app verifies the CMAC and that the counter went up. A cloned tag can't produce a valid CMAC for the next counter value, so replay and cloning both fail — at the tag level, offline, no server needed. They're still cheap-ish (roughly €0.40–0.80 each vs. a few cents for NTAG215), and they're the standard chip for exactly this "prevent copying" problem. If the anti-cheat matters and the budget allows, this is the upgrade that removes the whole sync headache.

## My recommendation for a scout game

Stay with the cheap tags and do it in software: **signed single-use token + UID binding + per-receiver targeting + short expiry.** That gives you a design where cloning a tag is pointless, works fully offline, and costs nothing extra. Only reach for NTAG424 DNA if you find scouts are redeeming floating lives on multiple phones faster than your opportunistic sync can keep up.

One thing I can't tell yet: is a "life" handed from one specific scout to another, or picked up from tags scattered in the forest? That determines whether you need any sync at all — the per-receiver case is completely offline-safe. If you tell me which, I'll sketch the exact token layout and redemption flow.



You've spotted the real pivot: once redemption is single-use, cloning stops being a *scoring* exploit and becomes a *deception* tactic. Whether that's a bug or a feature is a design decision, and it hinges on one question:

**Does a hunter capturing a life need to actually deprive the scout of the genuine one?**

- If **no** — hunters just score points by grabbing tokens, and the flag is scored separately — then decoy flooding is harmless flavor. Scouts spending effort minting and handing out fakes is fine; let them.
- If **yes** — the whole tension of the hunt is that catching a scout costs them a real life — then decoy flooding breaks it, because a scout can "lose" fakes all day while the real life walks to the flag untouched. That's the case you're worried about, and it's a genuine hole.

Here are the levers that close it, cheapest first.

## Lever 1 — Make cloning self-sabotage (first-redemption-wins)

Right now the receiver burns a serial *locally*. Change the rule so **the first redemption of a serial anywhere burns it everywhere** — and both "delivered to flag" and "cashed in by a hunter" count as redemptions of the same serial.

Now flip the scout's incentive: if a scout clones life `S` into decoys and hands them to hunters, any hunter who cashes in a copy redeems `S` — and the genuine one is now **dead at the flag**. Cloning becomes the worst thing a scout can do. Rational scouts stop cloning; the strategy self-destructs.

The catch is it needs the "burned" fact to propagate — a shared ledger. In your dark forest that means **opportunistic gossip**: phones sync redeemed-sets over Bluetooth/local Wi-Fi when they pass a base or each other, plus a short token expiry so a captured copy can't be hoarded until after sync. If hunters cash in at a small number of fixed **base stations**, you only need those bases synced, which is very achievable — put the redemption authority there.

## Lever 2 — Make decoys impossible to mint (crypto tags)

If you don't want to depend on any sync, put the genuine life on an **NTAG424 DNA** tag instead of a cheap NTAG215. Every tap emits a fresh AES-CMAC over an internal counter, with a key that never leaves the chip. A hunter's app verifies it live; a cloned tag can only replay a stale proof and **fails verification**. The scout physically carries the one genuine tag — it can't be in two places, and copies are auto-rejected. Decoy flooding is simply off the table, fully offline. Cost is roughly €0.40–0.80 a tag versus a few cents, and it removes the entire sync headache. If breaking the decoy strategy matters, this is the clean buy.

## Lever 3 — Embrace decoys, but price them and add a hunter "cash-in"

If you actually *like* the misdirection (it's very on-theme for a night forest game), keep it but add friction:

- **Cap emission:** a phone can only hold/emit *N* tokens at once, so a decoy occupies a real slot — flooding has a cost.
- **Hunter cash-in step:** hunters don't score by tapping; they carry captured lives back to their base and cash them in. There, verification reveals fakes (rejected, time wasted) — but combined with Lever 1, cashing in a *real* one burns it for the flag. So handing hunters decoys wastes their time, but if a real one slips into the pile you've armed them to kill it. Now decoy warfare is a genuine two-edged gamble, not a free win.

## My recommendation

Decide the one question above first. If capturing must deprive the scout, I'd combine **Lever 1 + base-station cash-in**: cheap tags stay, redemption authority lives at a few synced bases, and cloning becomes self-sabotage. Reach for **Lever 2 (NTAG424 DNA)** only if you want the guarantee to hold with zero infrastructure in the field.

Which model is your hunt — do hunters need to take the *real* life off a scout, or are the hunt and the flag two separate scoring tracks? That answer tells me whether you need any of this or whether the decoy game is just free depth.