# ADR 0015: Closing a series (cancel and end)

Status: accepted (owner decisions 2026-11-30, Issue #44). Extends [ADR 0013](0013-accept-decline-seat-path.md); timestamps from [ADR 0012](0012-request-lifecycle-timestamps.md).

## Context
Cancel (#46, host action) and end (#47, daily job) do the same thing to a series. #44 provides the shared part so both call one function, and the RC-01 Rules matrix proves that every lifecycle change removes access when its case stops holding.

## Decisions
**Allowed under ADR 0013 (owner, 2026-11-30).** The close step is a use the ADR already names. It adds to `shared/seats/` (`loadClose`, `loadCloseChunk`, `planCloseSeries`, `planCloseAtomic`, `planCloseChunk`, `closeSeries`, `SeatPlan.series.close`, `SeatPlan.hostedDrops`) and to `shared/access/` (`HostedDrop`, an optional argument to `applyAccessDeltas` and `countAccessWrites`). The Issue's Security Rules need no change. This was the last planned user; later changes need a contract Issue.

**Entry point.** `closeSeries(db, seriesId, kind, now, opts?)` in `functions/src/shared/seats/close.ts`. #46 and #47 call it and add their own authorization, idempotency tests and logging.

**What a close plans (`planCloseSeries`).** For an `active` series; any other status gives an empty plan, so closing twice is a no-op.
- Series: `status` `cancelled` or `ended`, `cancelledAt` or `endedAt` (server time), `openWeekdays: []`. `openSeats` is left as it was.
- Requests: each pending weekday becomes `declined` with `declineReason` `series-cancelled` or `series-ended` and `declinedAt`. Accepted weekdays stay accepted (ADR 0012).
- Access: `req:<S>` is dropped both ways for every request of the series, unconditionally (`dropReqIfDone` would keep access because accepted days stay accepted). `co:<S>:<wd>` is dropped for every pair on every roster. The host's `activeHostedSeries[S]` is dropped (the host's other active series keep RC-01 case 1). No other reason is touched.
- Rosters are untouched: the Rules deny reads once the series is not active (#166).
- Schedules: the host's hosting entries and every pending or accepted rider's entries for S are deleted.
- Notifications use the #21 types and ids, so that contract is unchanged. Cancel: one `series_cancelled` to each rider with a pending or accepted day; the host gets none. End: one `series_ended` to each such rider and one to the host. Pending-only riders are told too. A host whose two series end the same day gets one per series. Ids are deterministic (`series_cancelled_<S>`, `series_ended_<S>`, one per recipient).

**Reads (`loadClose`, in the transaction).** The series; then in parallel `requests.where("seriesId","==",S)` (no new index), the roster of each series weekday and the host's profile. Rider profiles are not read: no close text names a rider.

**Staged fallback (owner, 2026-11-30).** A close that would write more than 500 documents:
1. Transaction 1 (atomic): series patch, every `req:` and `co:` drop, the host's `activeHostedSeries` drop. RC-01 access ends at once. It needs one write per person plus one, so it stays under the limit for roughly 480 requests.
2. Chunks of at most about 400 writes (a rider costs at most 3: request, schedule, notification; the host's schedule and end notice ride in the first chunk), each its own transaction. A chunk re-reads its requests, schedules and notification docs and plans only what is missing: pending days still pending, entries still present, notifications not yet created. Every notification insert is guarded by that read, so an id that already exists is skipped, never created twice.
3. Retry: transaction 1 flips `status`, so a rerun sees a closed series. `closeSeries` does not stop there: a closed series goes straight to the chunk phase, using the kind its status shows. A crash between chunks is finished by calling `closeSeries` again; a finished close, or one done in a single transaction, writes nothing. Concurrent calls are safe because each chunk is a transaction over the docs it writes.

Measured thresholds (planner tests, 42 accepted riders on seven weekdays plus single-request pending riders): up to 92 pending riders fits one transaction for both kinds (cancel 497 writes, end 498); 93 or more stages (501 and 502).

**Logs.** Only the series id, the kind, the stage, and counts. Never a uid, name, address or email.

## Consequences
For a few seconds on a very large series, requests can still show `pending` after the series is closed (ARCHITECTURE §9). Access never lags. #46 and #47 own the end-to-end "exactly one notification each" tests for their callers.
