# ADR 0011: Weekday rosters

- **Status:** Accepted for #166 (contract). Layout and rules are owner decisions 2026-11-26.
- **Issue:** #166 (split out of #44). Consumers: #40, #41, #42 (write it), #44 (permissions, Rules matrix), #43 (Android host read), #45 (Android rider read).
- **Choice of record:** a new ADR, because ADR 0006 (series layout) and ADR 0010 (requests) are final and this adds a subcollection with its own Rules.

## Layout
`series/{seriesId}/rosters/{weekday}` = `{hostId, riderIds: string[]}`. User ids only; at most 6 riders (`SERIES_LIMITS.ridersMax`). Created lazily by a merge write on the first accept of that weekday. Never deleted. Details: [data model](../data-model.md) §2.10a. Types and names: `ROSTERS_SUBCOLLECTION`, `ROSTER_FIELDS`, `RosterDoc` in `functions/src/shared/schema/`.

## Rules
`get` only when the caller is a consented non-institution student, is the roster's `hostId` or is in `riderIds`, and the parent series has `status == "active"`. No `list`; no client writes. Because the series status is part of the rule, cancel and end never touch rosters.

## Writer
`functions/src/shared/roster/` is the only code that writes rosters. It takes the transaction and never reads by itself: Firestore requires reads before writes, so the seat path calls `readRoster` among its other reads, then passes the result to `addRosterRider` or `removeRosterRider`. Adding is idempotent (already listed: no write) and throws `RosterFullError` before writing when 6 riders are listed. Removing a missing rider or roster writes nothing.

## Not decided here
- The `co:<seriesId>:<weekday>` profile-access reasons ([ADR 0002](0002-firestore-layout.md) §3) must change in the same transaction as the roster. The writer does not touch `profileAccess`. #40 writes `co:` on accept in the seat path ([ADR 0013](0013-accept-decline-seat-path.md), owner decision 2026-11-29); #41 and #42 write their own drops for remove, leave and withdraw ([ADR 0014](0014-remove-leave-withdraw.md)); #44 keeps cancel, end and the Rules matrix.
- #40 calls the writer (accept); #41 and #42 call it for remove and leave (done, [ADR 0014](0014-remove-leave-withdraw.md)).
- Request statuses and `series.cancelledAt` / `endedAt` are #26 ([ADR 0012](0012-request-lifecycle-timestamps.md)).
