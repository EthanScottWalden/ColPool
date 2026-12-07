# ADR 0019: Snapped series dates

- **Status:** Accepted for #194 (owner decision 2026-12-07, Option A).
- **Issue:** #194 (contract change to #20 and #23). Rules: US-03, US-04, RC-12, RC-17, RC-32; ADR 0006, ADR 0007.
- **Scope:** values only. No change to the shape of any stored document (`series`, `seriesDrafts`, the ScheduleEntry in #13), Security Rules or indexes.

## Decision
- `validateSeriesInput` overwrites `startDate` and `endDate` in its normalized output with the earliest and latest dates in the entered range that fall on any chosen weekday (new pure `firstDateOnWeekday` beside `lastDateOnWeekday` in `shared/time/pacific.ts`). Example: Tue/Thu entered as Mon Nov 30 to Fri Jan 29 is stored and shown as Tue Dec 1 to Thu Jan 28.
- The host's raw entered dates are not kept; no new fields.
- Snapping runs after every check passes, so errors still point at what the host typed.
- It is idempotent: the snapped range snaps to itself. So `routePreview` stores the snapped input and its hash, and `postSeries`, which validates the draft's input again, gets the same input and hash (RC-12). Review shows the draft's dates, so the host sees the snapped dates before posting.
- A chosen weekday with no date in range stays allowed (ADR 0006 point 3). A range with no riding day is still rejected (`noDateOnWeekdays`).
- Existing posted series are not backfilled (none have riders in production).

## Effects
- **`startInPast` at post** checks the snapped start, which is the same as or later than the entered start. At review the entered start is checked, as before.
- **RC-32** already compares actual ride dates (`shared/validation/conflicts.ts`), so no conflict result changes; the existing back-to-back and overlap tests are regression checks.
- **Trip counting** (RC-23, ADR 0017) is unchanged: trips only happen on riding days.
- **End job (#47)** closes a series at 12:05 AM Pacific the day after `endDate`, now the day after the last riding day.
- `lastDepartureAt` and the schedule entries use the snapped dates; their values for the last riding day are the same as before.

## Not in scope
Ending a series at its final pickup: riders would lose co-rider access mid-trip.
