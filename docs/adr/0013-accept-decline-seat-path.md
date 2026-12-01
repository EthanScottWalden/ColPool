# ADR 0013: Accept, decline and the shared seat path

- **Status:** Accepted for #40 (TMP-32). The permission rule is the owner decision of 2026-11-29. Error reasons are PROVISIONAL (nothing stored), as in [ADR 0010](0010-requests.md).
- **Issue:** #40. Reused by #41, #42, and the cancel and end Issues.
- **Scope:** the `decideRequestDay` callable (`functions/src/decideRequestDay.ts`) and the seat-update path `functions/src/shared/seats/`, plus the profile-access helper `functions/src/shared/access/`. Builds on [ADR 0010](0010-requests.md), [ADR 0011](0011-weekday-rosters.md), [ADR 0012](0012-request-lifecycle-timestamps.md) and [ADR 0007](0007-shared-series-validation.md) (the conflict test, unchanged).

## Module API (`shared/seats/`)
One path for every seat change: **read, plan, apply**.
- `loadSeatContext(tx, db, {kind, requestId, weekday, now, guard?, afterReads?})` does every read. Nothing writes before it returns.
- Pure planners return a `SeatPlan`: `planAccept(ctx, now)`, `planDecline(ctx)`, and, since #41 and #42, `planRemove(ctx)` and `planLeave(ctx)` (leave and withdraw; see [ADR 0014](0014-remove-leave-withdraw.md)). The test-only `planRelease` is gone.
- A `SeatPlan` holds: the series patch (`openSeats` for each weekday that changed and the recomputed `openWeekdays`), request-day patches, schedule patches, roster ops, access deltas and notification events.
- `applySeatPlan(tx, db, plan)` is the only code that writes. It throws `SeatWriteLimitError` before writing when the plan needs more than 500 writes.
- `scheduleConflicts` / `pendingConflictEntries` hold the RC-32 loop that `sendRequest` used to inline (same behavior). The date rule stays in `shared/validation/conflicts.ts` (ADR 0007).
- `shared/access/` turns `AccessDelta`s into one merge write per owner. Reasons stay sets (ADR 0002 §3); the keys are `req:<seriesId>` and `co:<seriesId>:<weekday>`.

After #40, `shared/seats/` changes only through a contract Issue.

## Owner decision 2026-11-29 (extending the path for #41 and #42)
Extending `shared/seats/` for remove, leave and withdraw is allowed under this ADR, because it names #41 and #42 as the path's intended users. That covers replacing `planRelease`, the `exit` load kind, `SeatPlan.series` as a map of weekday to seats, and explicit timestamp branches in `applySeatPlan` (withdrawn, left, removed; the old code gave every other status `leftAt`). Details: [ADR 0014](0014-remove-leave-withdraw.md). Any later change to the path still needs a contract Issue.

## Owner decision 2026-11-30 (the close step for #44, #46 and #47)
The ruling covers the close step too, because this ADR names "the cancel and end Issues" as users of the path: `loadClose` and `planCloseSeries(ctx, "cancel"|"end")` in `shared/seats/`, the `close` field of `SeatPlan.series` and `SeatPlan.hostedDrops`, and the drop of `activeHostedSeries` in `shared/access/`. Details: [ADR 0015](0015-close-series.md). This is the last planned user of the path; any later change to `shared/seats/` or `shared/access/` needs a contract Issue.

## Reads (in this order)
1. The request. 2. The series. 3. In parallel: the rider's `schedules/{riderId}`, the host's profile (for notification text) and, for accept, the weekday roster (`readRoster`, same transaction, #166 note). 4. On an accept that takes the last seat: `requests.where("seriesId","==",S)`, filtered in memory for `days[wd].status == "pending"` (no new index). 5. On accept: for each pending schedule entry of the rider on the same weekday in another series whose dates share a ride date, that request, that series and that host's profile. A request whose weekday is not really pending is skipped (the schedule is a lookup copy).

The host is authorized from `series.hostId` of the transaction's own read, never from the input or from the request's `hostId` copy.

## Writes
**Accept:** series `openSeats[wd] - 1` and `openWeekdays` (the weekday leaves it at 0); the day becomes `accepted` with `acceptedAt`; the rider's schedule entry becomes `accepted`; `addRosterRider` with the series' `hostId`; `co:` access both ways between the rider and every rider already on that weekday; notification `day_accepted`. If the weekday fills, every other pending request on it gets `declined` / `full` and `declinedAt`, its schedule entry deleted, its `req:` access dropped when it has no pending or accepted day left, and `day_auto_declined_full`. The rider's pending weekdays in other series that conflict get `declined` / `conflict`, the same schedule and `req:` handling against that series' host, and `day_auto_declined_conflict` (text names that series' host and pickup spot).
**Decline:** `declined` / `host`, schedule entry deleted, `req:` dropped when no day is pending or accepted, `day_declined`.
Accept and decline notifications go to the rider, never to the host (US-15); only a rider's own leave or withdraw tells the host (ADR 0014). A request with no pending day leaves the host's list; this is derived, no field.

## Owner decision 2026-11-29 (permissions)
The seat path writes the permission changes of its own moves, in the same transaction: accept adds `co:` reasons both ways with the weekday's current riders; decline (manual or automatic) drops the host/rider `req:` access once nothing is pending or accepted. #41 and #42 write their own drops for remove, leave and withdraw ([ADR 0014](0014-remove-leave-withdraw.md)); #44 keeps cancel, end (the close step, below) and the full RC-01 Rules matrix. Android roster reads are not #44: #43 reads rosters for the host, #45 for the rider. The reason semantics in ADR 0002 §3 are unchanged, so the data model needs no edit.

## Serialization points
Seats, roster, request, the rider's schedule and the other rider's request docs are all read in the transaction, so Firestore retries any transaction that races on them. Tests: two accepts for the last seat, the roster cap, accept vs remove or leave, and two hosts accepting one rider on conflicting weekdays each end with exactly one success and consistent seats, roster and schedule. A write to another rider's schedule is a blind merge (no read), which is safe because only deletes of that request's own entry are made.

## `decideRequestDay` errors (PROVISIONAL)
Input `{requestId, weekday, decision: "accept"|"decline"}`, output `{status: "accepted"|"declined"}`. `invalid-argument`: `request-id-invalid`, `weekday-invalid`, `decision-invalid`. `not-found`, with the same code and message and no reason, both for a missing request and for a caller who isn't the series host, so a student can't probe `{seriesId}_{riderUid}` to learn whether a rider requested a series (RC-01; verifier finding on PR #177). `failed-precondition`: `series-not-active`, `day-not-requested`, `day-not-pending` (checked with `canTransition`), and on accept `full`, `no-trips-left`, `conflict`. `internal`: missing profile, `RosterFullError`, the write guard.
