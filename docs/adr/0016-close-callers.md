# ADR 0016: Callers of the close step (daily end job and cancel)

Status: accepted (lead plan for #47, 2026-12-01; #46 built and merged in PR #196, #47 in PR #195). Builds on [ADR 0015](0015-close-series.md); the close step itself is unchanged. #46 (cancel callable) has its own section below.

## Daily end job (#47)
`endSeries` in `functions/src/endSeries.ts` is a scheduled function (`onSchedule`, not a callable): `5 0 * * *`, time zone `America/Los_Angeles`, region `us-west2`, 540 s timeout, 3 retries. It is not probed by the post-deploy check.

**Run time: 12:05 AM Pacific.** Shortly after midnight so the new Pacific date has begun on both daylight-saving nights; the scheduler's time zone handles the 23- and 25-hour days. The job never uses a fixed UTC offset.

**What counts as ended.** `series.endDate < pacificDateOf(now)`, a calendar-date comparison in America/Los_Angeles (SPEC: "end date has passed"). Not `lastDepartureAt`. A series ending today stays active until 12:05 AM tomorrow, and at 11:59 PM Pacific on the end date it is not closed even though the UTC date has rolled over.

**Query: active, then filter in memory, so no composite index.** `series.where("status", "==", "active")` uses the automatic single-field index; `endDate` is compared in code. The recovery queries are two single-field range queries (`cancelledAt >= now - 2 days`, `endedAt >= now - 2 days`), also automatic. `firestore.indexes.json` is unchanged.

**Each selected series** goes through `closeSeries(db, id, "end", now)` one at a time, each in its own try/catch. If any failed, the job throws after the others finish, so the scheduler retries; a retry sees only what is still open.

**Recovery pass.** A staged close (ADR 0015) flips `status` in its first transaction and finishes in chunks. A crash between chunks would leave pending days pending, and a job selecting only `active` never sees the series again. So after the main pass the job re-calls `closeSeries` (with the kind taken from which timestamp matched) for every series with `cancelledAt` or `endedAt` in the last 2 days. A finished close is only read. This also covers cancels from #46, where the host can no longer retry. `closeSeries` decides the kind from the stored status, so an "end" call on a cancelled series continues as a cancel.

**Idempotency.** `closeSeries` writes nothing for a closed series and notification ids are deterministic, so a second run sends no duplicate `series_ended` to the host or any rider (pending-only riders included).

**Logs.** Only `seriesId`, `kind`, `stage` and counts, plus one summary line per run (`closed`; `recovered` = series re-checked by the recovery pass, most of them reads only; `failed`). Never a uid, name, address or email.

## Cancel callable (#46)
`cancelSeries` in `functions/src/cancelSeries.ts`: `onCall`, region `us-west2`, `requireStudent`. Input `{seriesId}` (same 20-character pattern as `leaveRequest`); output `{}`. Owner decision 2026-12-01 (L2, no contract change): a host may cancel at any time until the series ends, including after its last trip has departed; departed trips still count (RC-23).

**Authorization and the existence oracle.** The series is read first. A missing series and a caller who is not `series.hostId` get the identical answer: `not-found`, "Series not found.", no `details` (RC-01). The host comes from the stored series, never the input.

**By status.**
- `active`: `closeSeries(db, seriesId, "cancel", now)`; pending days become declined, one `series_cancelled` goes to every rider with a pending or accepted day (pending-only riders included), none to the host.
- `cancelled`: `closeSeries` is called again and the call succeeds; a repeat finishes any chunks a crash left, or only reads.
- `ended`: `failed-precondition`, reason `series-not-active` (PROVISIONAL, as in ADR 0010).
- **Race with the nightly job.** `closeSeries` takes the kind from the stored status of a closed series. If it reports kind `end` (the job ended the series between the read and the close), that is also `series-not-active`, not success.

**Failure.** If `closeSeries` throws (a chunk crashed), the callable returns `internal`, "Couldn't do that. Try again." The status was already flipped, so the host no longer sees the series; #47's recovery pass finishes the close within the 2-day window. A host retry also works while the callable can still read the series.

**Logs.** `seriesId`, `kind`, `stage`, counts, plus `closeSeries` own lines. Never a uid.

**Android.** "Cancel this series" button at the bottom of Hosted Series Details, a confirmation sheet (prototype screen 15 text), progress and a blocked double tap while the call runs. On success the host goes back to Hosting and the live listener drops the series; no extra message. `series-not-active` reads "This series is no longer active."; any other error "Couldn't do that. Try again."
