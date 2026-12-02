# ADR 0014: Remove, leave and withdraw

- **Status:** Accepted for #41 and #42 (one PR). Decisions 1 to 3 made by the owner 2026-11-29. Error reasons are PROVISIONAL (nothing stored), as in [ADR 0010](0010-requests.md).
- **Issues:** #41 (TMP-33, remove rider), #42 (TMP-34, leave and withdraw). Supports US-08, US-12, US-15, RC-15, RC-16, DD-13, DD-14.
- **Scope:** the `removeRiderDay` and `leaveRequest` callables and the exit part of `functions/src/shared/seats/` ([ADR 0013](0013-accept-decline-seat-path.md)). No Rules, index or data-model change. #44 keeps cancel, end and the Rules matrix.

## Decisions (owner, 2026-11-29)
1. The seat path may be extended for remove, leave and withdraw (recorded in ADR 0013). Later changes need a contract Issue.
2. Each move writes its own permission drops in the same transaction. Remove and leave drop `co:<seriesId>:<weekday>` both ways between the exiting rider and every other rider on that weekday's roster (read in the transaction), then `req:` is dropped once no day is pending or accepted. Withdraw does the `req:` drop only. Other reasons stay, so RC-01's "unless another case still applies" holds without extra code.
3. "All" sends the host one notification per kind, listing the days: one `rider_left` and one `request_withdrawn`. A single-day action sends one.

## Callables (region `us-west2`)
- **`removeRiderDay`** `{requestId, weekday}` -> `{status: "removed"}`. Host only: the caller is checked against `series.hostId` from the transaction's read. A missing request and a non-host caller both get `not-found` with the same message and no reason. The rider gets `rider_removed` ("Removed from [Day]"); the host gets nothing.
- **`leaveRequest`** `{seriesId, target: {weekday, action: "leave" | "withdraw"} | "all"}` -> `{days: {<weekday>: "left" | "withdrawn"}}`. Rider only: the server builds `requestId(seriesId, callerUid)`, so a caller can't touch or probe another rider's request. "All" leaves accepted days and withdraws pending days. The host gets `rider_left` and/or `request_withdrawn`.
- Errors (PROVISIONAL): `invalid-argument` (`request-id-invalid`, `series-id-invalid`, `weekday-invalid`, `action-invalid`); `failed-precondition` (`series-not-active`, `day-not-requested`, `day-not-accepted`, `day-not-pending`, `nothing-to-end`); `not-found`; `internal` (missing profile, write guard).
- No time cutoff for leave or remove (US-08, DD-14). A cancelled or ended series refuses both (`series-not-active`).
- Rejoining is impossible: `left`, `removed` and `withdrawn` are terminal in `canTransition`, so accept, leave and remove all refuse such a day.

## Seat path changes
- `SeatKind` gains `exit` (and loses `release`). `loadSeatContext` for `exit` takes `weekdays: Weekday[] | "all"`, resolved after the request read, and loads the host profile, the rider profile (the host's text needs the rider's name) and one roster per accepted exit weekday, in parallel. No schedule read: exit only deletes entries.
- `exitDay` (internal) is behind `planRemove` and `planLeave`. A removed or left weekday writes: `openSeats[wd] + 1` and a recomputed `openWeekdays` (a full weekday reopens); the status with `removedAt` or `leftAt`; the schedule entry deleted; the roster entry removed; the `co:` drops. A withdrawn weekday writes the status with `withdrawnAt` and deletes the schedule entry. `dropReqIfDone` runs once after all days.
- `SeatPlan.series` is `{seriesId, openSeats: {<weekday>: n}, openWeekdays}`.
- `applySeatPlan` writes request days with dotted field paths and one explicit timestamp per status, so `acceptedAt` survives a later leave or removal. The old code gave every status other than accepted or declined `leftAt`.
- The write guard stays at 500. The worst case, "all" on seven accepted weekdays with five other riders on each, is 48 writes (measured in `test/shared/seats.test.ts`).

## Notification contract (additive)
`rider_left` and `request_withdrawn` accept `weekdays` (two or more) instead of `weekday`, for "all". Text lists the days ("on Monday and Tuesday. Seats opened up."); the id is `<type>_<seriesId>_<riderUid>_<mon-tue>`; the stored `weekdays` holds the list. Single-day events are unchanged. Series are named by pickup spot and host name; no email or address appears.

**Owner decision 2026-11-29 (L3, contract):** the owner approved this additive change to the #21 notification contract as recorded here, without a separate contract Issue. ADR 0005 and data-model §2.9 point here. Any further change to the notification contract needs a contract Issue.

## Serialization
The request, the series and each affected roster are read in the transaction, so remove vs leave on one day, withdraw vs accept, and leave vs another rider's accept all serialize. Race tests (20 runs each) check one winner, one seat reopened, and no stale `co:` access.

## Amendment 2026-12-01: bulk targets (#45)
**Owner decision 2026-12-01 (L3, contract):** the owner approved two additive `leaveRequest` targets for #45's owner-decided "Leave all days" and "Withdraw all requests" buttons, which "all" can't serve when both kinds are live. `"all-accepted"` leaves every accepted day; `"all-pending"` withdraws every pending day. Each runs in one transaction through the same exit path (the days are resolved from the request read in that transaction and passed as an explicit list), returns `{days}` for the days it ended, and sends the host one notification of its kind listing the days. A target with no live day of its kind fails with `failed-precondition` `nothing-to-end` (PROVISIONAL); a cancelled or ended series still gives `series-not-active` first. `"all"` and the single-day targets are unchanged. No change to the seat path, `closeSeries` or the notification contract.
