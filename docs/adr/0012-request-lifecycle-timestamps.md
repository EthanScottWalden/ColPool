# ADR 0012: Request lifecycle timestamps

- **Status:** Accepted for #26 (a contract Issue). Decisions 1 to 3 made by the owner 2026-11-29.
- **Issue:** #26 (TMP-31). Supports RC-16, RC-23, DD-14; consumed by #32-#39 (lifecycle functions) and #29 (TMP-41, trip counting).
- **Scope:** per-weekday request status and timestamps (`functions/src/shared/schema/request.ts`), series `cancelledAt` / `endedAt` (`series.ts`), the cancel and end semantics, the trip-counting inputs. No lifecycle code, no Rules change, no Android change. Rosters are #166 (ADR 0011) and are not touched here.

## Decisions (owner, 2026-11-29)
1. **Six explicit weekday statuses:** `pending`, `accepted`, `declined`, `withdrawn`, `left`, `removed`. `accepted` always means currently riding.
2. **Cancel and end leave accepted weekdays alone.** They stay `accepted`; the series' `cancelledAt` and `endDate` bound them. Pending weekdays become `declined`.
3. **The detailed decline reason is stored on the request** (`declineReason`: `host`, `full`, `conflict`, `series-cancelled`, `series-ended`), even though the host can read the request.

## Contract
Additive only: `status` and `createdAt` stay final (ADR 0010). Fields, transitions and the counting rule are in [data model](../data-model.md) §2.10 and §2.12. Code: `REQUEST_DAY_STATUSES`, `DECLINE_REASONS`, `RequestDayState`, `DAY_TRANSITIONS`, `canTransition`; `SeriesDoc.cancelledAt` / `endedAt`, both added to `SERIES_MUTABLE_FIELDS`. All timestamps are server timestamps. The requested time is `request.createdAt` (one call sends every weekday), so there is no per-day `requestedAt`.

## Security Rules
No change. `firestore.rules` checks only `riderId`, `hostId` and student status for `requests` (read only, no client write), and the series rule is read-only for students. New fields are covered by the existing rules. Confirmed against `firestore.rules` (requests block, `match /requests/{requestId}`).

## UI wording (POLICY §11)
Raw enum values are never shown. Hosts and riders see pending, accepted and declined, plus plain phrases for the others ("You left", "Removed by host", "Withdrawn"). The Android code passes unknown statuses through as raw text (`android/.../ui/hosting/HostRequestsModel.kt:54`), so the UI Issues (#43, #45) must map the new values. No Android change in #26.

## Rejected alternatives
- **Three statuses plus a cause** (pending, accepted, declined with a reason for left/removed/withdrawn): `accepted` would no longer mean "currently riding", and every reader would need the cause to know.
- **A per-weekday `series-cancelled` status:** a cancel would rewrite every accepted weekday and blur who ended a ride; the series' `cancelledAt` already bounds them.
- **Storing only `declinedBy`:** loses the automatic causes (full, conflict, series closed) the host and tests need.
