# ADR 0018: Institution export

- **Status:** Accepted for #32 (owner approved 2026-12-02).
- **Issue:** #32 (TMP-42). Rules: US-17, RC-05, RC-07, RC-18, RC-23, RC-24, RC-28, DD-08, DD-14; POLICY §7.2 (miles), §11 (terms). The Android export screen (#36, merged) builds on the interface below.
- **Scope:** callable `exportTrips` (`functions/src/exportTrips.ts`), region `us-west2`. No change to the trip-counting module ([ADR 0017](0017-trip-counting.md)), the Firestore layout, Security Rules or any contract. No Maps call, no new dependency (the CSV is hand-written).

## Interface (the contract #36 builds on)
```ts
exportTrips({ from: "YYYY-MM-DD", to: "YYYY-MM-DD" })   // Pacific dates, inclusive
  -> { csv: string, fileName: string, summary: { rows, students, riderTrips, passengerMiles, vehicleMiles } }
```
- `csv`: UTF-8 text that starts with a BOM (U+FEFF); lines end with CRLF (including the last).
- `fileName`: `colpool_export_<from>_<to>.csv`.
- `summary` matches the CSV: `rows` = data rows (no notice or header), `students` = distinct people with a row (hosts included), `riderTrips` = sum of Round trips on Rider rows, `passengerMiles` / `vehicleMiles` = sums of the already-rounded Estimated miles on Rider / Host rows (so they always equal what the file shows).

Errors (`HttpsError`; `details.reason` strings are PROVISIONAL, as in ADR 0010):

| Case | Code | `details.reason` |
|---|---|---|
| No sign-in | `unauthenticated` | none |
| No institution claim (students) | `permission-denied` | `institution-only` |
| Missing, malformed or impossible date | `invalid-argument` | `date-invalid` |
| `from` after `to` | `invalid-argument` | `range-start-after-end` |
| `to` after today (server clock, America/Los_Angeles) | `invalid-argument` | `range-end-after-today` |

The claim is checked directly (present with any value, as in `requireStudent`); `requireStudent` is not used because it refuses institution accounts. There is no cap on range length. An empty result is not an error: the notice line and the header only.

## CSV layout
- Row 1, one quoted field: `ColPool export: scheduled trips, not verified trips. MM/DD/YYYY to MM/DD/YYYY (Pacific)`.
- Row 2, headers: Student name, Email, Role, Host name, Pickup spot, Trip dates, Round trips, Estimated miles, Mile type.
- Role is `Host` or `Rider`; Mile type is `Passenger miles` (Rider rows) or `Vehicle miles` (Host rows). Host name repeats on host rows. Names are the current profile first and last name; email comes from `users` (the one place the export shows an email, US-17). The starting address is never read.
- Trip dates look like `Mon 11/3; Wed 11/5` (Pacific). Estimated miles: stored round-trip meters / 1609.344, summed per row, rounded to one decimal per row.
- One row per student × series × Monday-Sunday (Pacific) week with at least one counted trip, from `countSeriesTrips` intersected with the range. A host trip counts only when at least one rider trip counts (the module guarantees it). A range that starts mid-week reports only the trips inside the range.
- Sort: week start, student last name, first name, series id, role (Host before Rider). Names compare with `Intl.Collator("en-US")`; the user id breaks ties.

## Injection hardening
Every field is quoted and `"` doubled. Control characters (including CR and LF) inside a value become a space. A text cell, email included, that starts with `=`, `+`, `-`, `@`, tab or CR gets a leading `'`. So does a value whose first visible character, after control characters become spaces and leading spaces are skipped, is one of those (for example a line break then `=1+1`), so a hidden trigger cannot reach the cell (verifier note, #32). Logs carry counts only (series, rows, students), never names or emails.

## Reads
Series with `startDate <= to` (one inequality, so no composite index), then `endDate >= from` in memory; requests with `seriesId ==` per series; profiles and users with `getAll` in batches of 300. Series of any status are read, since a cancelled series still has counted trips.

## Notes
- Trips today that have not yet departed count as scheduled (the module has no clock), so exporting the same range twice on the same day can differ.
- The open contract Issue #194 (date snapping) needs no change to the trip-counting module for this export.
- Accepted limit: very large ranges are built in memory in one call; no paging.
- Client (#36, no change to this contract): the app shows the summary, then shares the returned CSV as `text/csv` through a FileProvider limited to `cacheDir/exports/`. The file is deleted before each new export, on log out and when the staff screen starts. An empty range can still be exported and shared.
