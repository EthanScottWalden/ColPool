# ADR 0017: Trip counting

- **Status:** Accepted for #29 (a contract Issue).
- **Issue:** #29 (TMP-41). Supports RC-23, RC-18, DD-14, US-17; consumed by the export (#32) and the Phase 6 checks.
- **Scope:** one pure module, `functions/src/shared/trips/` (`count.ts`, `index.ts`). No Firestore, no Rules, no Android change, no change to `SeriesDoc`, `RequestDoc` or the time helpers.

## Rule
Settled in [data model](../data-model.md) §2.12 ("Counting a trip") and [ADR 0012](0012-request-lifecycle-timestamps.md). For each candidate date, D is the Pacific `toCampus` departure instant of that weekday. A rider's weekday counts when `acceptedAt < D` and neither `leftAt` nor `removedAt` is before D, and `series.cancelledAt` is not before D. A host trip exists on a date only when at least one rider counts.

## API
```ts
countSeriesTrips({ seriesId, series, requests, range: { from, to } }): SeriesTrips
// SeriesTrips = { seriesId, hostId, trips: CountedTrip[] }   ascending by date
// CountedTrip = { date, weekday, weekStart, departureAt, riderIds, roundTripMeters }
```
`range` is inclusive Pacific dates and is intersected with `[startDate, endDate]`. It throws on `from > to`, an invalid date, a request whose `seriesId` differs, a repeated `riderId`, or a selected weekday with no `days[w]` when that weekday has a date in range. `riderIds` is sorted and never empty.

## Decisions
- **Timestamps decide, status is ignored.** A weekday with no `acceptedAt` never counts, so pending, declined and withdrawn never count. A `left` weekday still counts the trips before `leftAt`.
- **Boundaries.** At D exactly: acceptance does not count that trip; leave, remove and cancel still count it (RC-23 says "before that departure").
- **`endedAt` is ignored.** `endDate` is the cutoff (ADR 0012 decision 2); accepted weekdays stay `accepted` after the end.
- **`fromCampus` never affects counting.** Only its route meters are added to `roundTripMeters`.
- **DST.** D comes from `pacificInstant`, so a gap time resolves forward and a repeated time resolves to the earlier instant. Tests cover 2026-03-08 and 2026-11-01.
- **The `candidateDates` seam.** All date enumeration goes through one private function. A future no-class-days filter would go there. It is not built and has no unused parameters.
- **No `now`.** The module never reads a clock. The export (#32) enforces "to is not after today" (RC-07, US-17) before calling.
- **`weekStart` and `roundTripMeters` are in the contract** so #32 does no date arithmetic and does not read routes. `weekStart` is the Monday of the Monday-to-Sunday week, so a range that starts mid-week still reports the full week's Monday.

## Rejected alternatives
- Counting by `status`: `accepted` means currently riding, so it cannot say what was true at an earlier D.
- Returning rider-level rows only: the export would repeat the host-trip grouping and date math.
- Loading records inside the module: breaks purity and the fixed-data tests.

## Contract status
Contract of #29. It changes only through a contract-change Issue.
