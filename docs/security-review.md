# Security, privacy and concurrency review (#49)

Review record for Issue #49 (TMP-46; RC-01, RC-04, RC-05, RC-07, RC-15, RC-32; RISK-03).

- **Date:** 2026-12-10.
- **Base commit:** `f73fd32` (dev, including the #50/#51 tooling). Fixes and tests are on `feature/49-security-fixes`.
- **Method:** a static audit by the lead (2026-12-10 comments on #49), fixes and new tests by the implementer, then the full emulator suite and a repeated concurrency run.

## Scope and results

| Area | Result |
|---|---|
| Security Rules (every collection: series, seats, requests, consent, permissions, notifications, rosters, profiles, private details) | PASS. No client write path to any of them; institution accounts read nothing. Covered by the emulator allow/deny tests in `functions/test/rules/` (`no-client-writes`, `default-deny`, `rc01-matrix`, `private-details`, `profiles-read`, `institution-and-no-consent`). No Rules change in this review. |
| Callables (every callable, auth and ownership checks, `requireStudent`) | PASS. No L3 exposure found. |
| Concurrency (seat, request, roster, close paths) | PASS. Code serializes correctly; two race tests were missing and are added (finding 4). |
| Logs and notification text | PASS after finding 3. No addresses, emails or names in logs or notification text; uids now appear only in sign-up logs. |
| Export | PASS. Staff can only export; the export never contains a starting address. |
| Secrets and keys | PASS in the repo (nothing committed). Real Cloud Console key restrictions were not checked (see below). |

## Findings and dispositions

| # | Finding | Severity | Disposition |
|---|---|---|---|
| 1 | Route-preview cost abuse: any consented student can call `routePreview` repeatedly, each call making paid Routes calls. | Medium | Accepted risk (owner decision 2026-12-10: no per-student cap, it would need a contract #13 change). Covered by the $5 Maps budget alert (email only). Recorded under RISK-08 in [known-limitations.md](known-limitations.md). |
| 2 | Sign-up address squatting: with no email verification (POLICY §2) someone can register another student's CBU address, which then shows in the US-17 export. | Low | Accepted. Recorded by extending RISK-04 in [known-limitations.md](known-limitations.md). No code change. |
| 3 | uids in logs outside sign-up (ARCHITECTURE allows them only in sign-up logs). | Low | Fixed. `uid` removed from `postSeries.ts` (3 lines), `routePreview.ts` (4 lines; `weekdays` and `routesCalls` kept) and `sendRequest.ts` (2 lines). A grep of `functions/src` found no other uid, riderId or hostId in a log call outside `signUp.ts`. `seriesId` stays in logs (ARCHITECTURE restricts only uids). Tests assert no uid in each of these lines. |
| 4 | No test for an accept racing `cancelSeries`, or `sendRequest` racing a cancel. | Low | Fixed. `functions/test/functions/cancelSeries.race.test.ts`, 20 iterations each, both orderings observed (accept first 8 / cancel first 12; request first 13 / refused 7 in one run). No defect found. |

Also: ARCHITECTURE §9 had an empty table and now reads "None open."

## Concurrency N-run

10 runs of each file in one emulator session (Firestore and Auth emulators), `node --test --test-concurrency=1`. Each race case also repeats 20 iterations inside a run.

| Test file | Runs | Passes | Tests per run |
|---|---|---|---|
| `decideRequestDay.race.test.ts` | 10 | 10 | 7 |
| `exitSeat.race.test.ts` | 10 | 10 | 3 |
| `cancelSeries.race.test.ts` (new) | 10 | 10 | 2 |
| `postSeries.test.ts` (parallel cases) | 10 | 10 | 20 |
| `sendRequest.test.ts` (parallel cases) | 10 | 10 | 16 |
| `cancelSeries.test.ts` | 10 | 10 | 8 |
| `endSeries.test.ts` | 10 | 10 | 9 |
| `closeSeries.test.ts` | 10 | 10 | 7 |

N = 10. 80 of 80 runs passed, 0 failures. Full suite (`cd functions && npm test`) after the fixes: 717 tests, 717 pass, 0 fail.

## Not verified

- The real Google Cloud Console API key restrictions (API and Android app restrictions on the Places key; secret-only storage of the Routes key). Owner check.
- `npm run test:e2e`, which is blocked in the agent sandbox.
- Android tests were not run: no Android files changed.
