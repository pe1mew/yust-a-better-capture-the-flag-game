# Gotcha Log

<!-- Structured problem/solution journal. Append-only.
     Capture → Surface → Promote → Retire.

     - Log a problem when it is found, not at the end of the session.
     - At the end of a session, review for patterns. When an entry recurs 2-3 times, promote it as "if X, then Y",
       worded without the first instance's domain. Put the count in the heading: [x3].
     - When the root cause is fixed, put [RESOLVED] in the HEADING; curation reads headings, not bodies. Don't delete.
     - When most of the log is resolved, move resolved entries from before this month to gotcha-log-archive.md in an
       archive/ folder beside this file. Never move [OPEN] or [PARKED] entries. The tables below stay here.
     - Findings about the cards themselves belong in prototype/README.md or prototype/demo/README.md, not here. -->

<!-- Template for new entries:

### [Short description] (YYYY-MM-DD)
**Problem**: What went wrong or was confusing.
**Root cause**: Why it happened.
**Fix**: What solved it.

     The lesson and the action, not the story of the session. Above ~3,000 characters it belongs in a topic file. -->

### [RESOLVED] Restoring a half onboarded card kept its public file changed (2026-12-31)
**Problem**: After onboarding an NTAG424 broke off early, the demo Master's restore said "already has its factory keys", left the link and
settings on the card, and deleted its backup.
**Root cause**: It judged by the key versions alone. The public file changes before the first key does.
**Fix**: What is in the key file decides: a known card is always restored in full. Test an action that follows a *different* broken-off one,
and not only its own repetition.

### Android's screen to choose a Bluetooth device stays away (2026-12-31)
**Problem**: On Android 10, `CompanionDeviceManager.associate` with a `ScanFilter` on our service never shows its screen and gives no error,
while the phone's log shows that it receives the leader.
**Root cause**: Probably Android compares the service with those it knows from the device itself, not with the announcement. Not read in its
source; the same request with raw bytes works at once.
**Fix**: `setRawDataFilter` with exactly 62 bytes, one filter for each place where the ID can stand, and an own time limit of 21 s. See
`Chooser.java` in the trial app.

### [OPEN] A leader's phone can't announce itself, so hunters never find it (2026-12-31)
**Problem**: A Huawei SNE-LX1 (Android 10) leads a team, but `onAdvertisingSetStarted` gives status 2, every time on 31 December. Hunters get "not found".
**Root cause**: This phone has one place to announce from, and it was taken: its log says "no free advertiser instance". The log points to Google Play
services, which Quick Share is part of: after Bluetooth went off and on, it asked for the place within 2 s, before the app could. Not proven.
**Fix**: None that is proven. On 1 January 2027 the app could announce itself whenever we looked ("announcing" in the log), also with a new
version and in a new game, and a hunter handed in 2 tokens to it. That was with Quick Share hidden ("device is visible
to HIDDEN") and no Bluetooth off and on since the evening before. Against Quick Share as the whole cause: in Zangbundel, on the same type of phone on
4 December 2026, the place stayed taken with Quick Share off, also after Bluetooth off and on. Google Play services also restarted here at 00:30 on
1 January, which may have freed the place as well. So don't count on this phone as leader: open **CTF leader** before
the game, and let another phone lead if it says that hunters can't hand in. Try next: Quick Share visible again, and see if it fails.

## Promoted

<!-- Lessons moved up to a topic file, the memory index or CLAUDE.md. Keep counting after promotion: a recurrence means
     that the promotion did not take. -->

| Date | Gotcha | Occurrences | Promoted to |
|------|--------|-------------|-------------|

## Mechanized

<!-- Review findings turned into a check that runs. Status: proposed | live (a seeded failure has made it go red) |
     rejected | retired. Occurrences counts only sightings after the row went live. -->

| Date | Finding shape | Check | Status | Occurrences |
|------|---------------|-------|--------|-------------|
| 2026-12-31 | Restoring after a broken-off onboarding is incomplete | `prototype/demo/tests/test_demo.py`, `test_restore_unfinished` | live | 0 |
