# ADR 0020: Performance check (search, notifications) and Maps usage check

- **Status:** Tooling accepted for #50 and #51 (lead plan 2026-12-10, owner decision 2026-12-09 on budget alerts). **Results: recorded from the owner's run of 2026-12-11.** Search failed first, was fixed in #265 and passed the re-run; notifications passed. Checks the owner didn't report are marked as such.
- **Issues:** #50 (TMP-48, RC-26, RC-27), #51 (TMP-49, RC-28, RISK-08). Checklist rows 09.7 and 15.2 ([acceptance-checklist.md](../acceptance-checklist.md)).
- **Scope:** debug-only timing hooks, three developer scripts, two static boundary tests, docs. No change to a contract, Security Rules, a data shape or a function's result. No new dependency.

## 1. Dataset size and "normal MVP load" (#50)

SPEC gives no number. Decision:

| Item | Size |
|---|---|
| Students | 1,000 (`perf.NNNN@calbaptist.edu`, fake, same demo password as the dev accounts) |
| Active series | 200, from 200 different hosts (the worst case for the per-host profile reads Search makes), 3 to 5 weekdays each (Monday to Friday) |
| Ended or cancelled series | 100 (half each), from 100 other hosts |
| Requests | about 600 pending, one weekday each, from 600 other students; plus 100 more asking for the series `dev.student` hosts |
| `dev.student` | hosts one weekend series (so 201 active series exist, one of them theirs); 100 `request_new` notifications from the requests above plus 3 accepted-day notifications; 20 requested series, 3 accepted (different weekdays) |
| Spare riders | the last 100 students (`perf.0900` to `perf.0999`), untouched, used by `perf-notify.ts` |

**Normal MVP load** is read as: one active app user (`dev.student`) against that dataset, with no other writer running during the timed part. Reasons: the MVP is one campus pilot, and "search won't scale past MVP without geo-filtering" is already an accepted risk (ARCHITECTURE §9). Concurrent-user load is not tested.

Where: the Firebase emulators only, at no cost. Seeding the real project would leave fake students in the real export (RC-24) and is not planned.

## 2. Method

**Seeding.** `functions/scripts/seed-perf.ts` (run by `npm run emulators:perf`, which is `emulators:dev` with this seed in place of the activity seed). Same guard as `seed-dev-*.ts`: the three emulator hosts must be on this machine and the project must be a `demo-` project. Students are created through the real `signUp` callable; series, requests, cancels, the end job and accepts run the real handlers in-process with the fake straight-line route (no Maps call), like `seed-dev-activity.ts`. Re-running skips what exists. `--scale 0.05` builds a small copy (a unit test uses 0.03).

**Search timing (RC-26, under 3 s).** `PerfTrace` (below) logs `search first-frame run=<n> ms=<t> results=<k> days=<d>`. The clock starts in `SearchViewModel.toggle` (the weekday-chip tap) and stops at the first frame drawn after that run's `Loaded` state (`LaunchedEffect` plus `withFrameNanos`). `refresh()` (tab shown again) and `retry()` are not timed. Unpicking every day isn't a search. 60 runs, in 3 blocks of 20, with the app restarted between blocks.

Each timed run also logs one `search phases run=<n> readsMs=<t> rankMs=<t> hostsMs=<t> hosts=<k>` line (#265): the parallel reads, the ranking, the host-profile reads made before the list shows, and how many hosts that was. Only the first screen's hosts (8 results) are read before `Loaded`; the rest are read after it, and `refresh()` and `retry()` log no phases line.

**Notification timing (RC-27, under 10 s).** `perf-notify.ts` signs in a spare rider with the client Firebase SDK and calls `sendRequest` on the Functions emulator, so `dev.student` gets a `request_new` notification (id `request_new_<series>_<rider uid>`). It writes `id,t0_ms`, where t0 is taken just before the call (host clock, epoch ms). The app logs `notification banner-shown id=<id> shownAtMs=<device ms> createdAtMs=<server ms>` the first time that notification's banner shows. `perf-report.ts` joins the two files by id and subtracts the clock skew (device minus host). 60 events, 12 s apart. The banner shows for 5 s, so banners never queue behind each other. `dev.student` must stay on a tab other than Notifications (a visible tab marks arrivals read without a banner).

**Pass.** At least 57 of 60 searches under 3 s and at least 57 of 60 notifications under 10 s (95%). An event with no banner line counts as over the limit.

**What `PerfTrace` may log.** Fixed event names, whole numbers (milliseconds, counts) and a notification document id. No address, email, name, uid-as-name, query text or place id (POLICY, INTENT §6.3). The notification id embeds ids, never names. `src/debug` has the Logcat version (tag `ColPoolPerf`); `src/release` has a no-op. A source-set split rather than a `BuildConfig.DEBUG` check, because minify is off and a flag check would stay in the release code.

**Index check, static.** The emulator does not enforce composite indexes, so the check is by reading. The Search tab runs `series` where `status == active` and `openWeekdays array-contains-any` (index 1 of `firestore.indexes.json`), `series` where `hostId ==` and `status ==` (index 2), `requests` where `riderId ==` (single-field, automatic), and document gets for profiles, `privateDetails` and `options`. Every composite query has its entry. Real-project latency and index build time are not covered.

## 3. Limitations

- **No real network delay.** The emulator and the Android emulator talk over the host's loopback bridge (10.0.2.2). Real phones on LTE or campus Wi-Fi add round trips. Search makes one series query, two request reads, and one profile read per host shown (up to 200 hosts at the worst case), so it is the more sensitive of the two. Treat a pass as "no client-side or Rules-side cost problem", not as a field guarantee.
- **LTE profile (optional).** The Android emulator can shape its network (AVD Extended controls, Cellular, Network type LTE, or the `-netspeed lte -netdelay lte` flags). Whether that shapes traffic to the host bridge is not established here; if the owner uses it, record the setting and say so in the results.
- **Emulator speed.** The Firestore emulator is not Firestore, and the Android emulator on a host CPU is not a phone. The host machine and AVD are recorded with the results.
- **Clock skew.** Notification times need the device and host clocks to agree; the report takes a measured skew.
- **One user, no concurrent writers** (section 1). No physical device is available.
- **Index build time and real Firestore latency** are not measured (static check only).

## 4. Results (owner's run, #50)

Owner run of 2026-12-11, following [DEVELOPMENT.md](../../DEVELOPMENT.md) §2 "Performance check".

| Field | Value |
|---|---|
| Date and branch / commit | 2026-12-11. First search run and notifications: `dev` before #265. Search re-run: `dev` after #265 merged (9343a07) |
| Host machine (CPU, RAM, OS) | Intel Core i3-1215U (6 cores, 8 threads), 32 GB DDR4 (about 24 GB in use during the run), Windows with WSL2 |
| Android emulator (AVD name, API level, RAM, network profile) | `XL_Pixel_9_Pro_XL_API_36`, API 36, `sdk_gphone64_x86_64`, about 15.5 GB, default network |
| Dataset (output of `seed-perf.ts`) | Perf seed (scale 1): 1000 students (1000 created), 200 active series, 50 cancelled and 50 ended this run, 720 requests sent this run, dev.student has 103 notifications. Spare riders for perf-notify: perf.0900 to perf.0999. |
| Clock skew used (device minus host, ms) | −970 (three readings: −971, −968, −968; includes `adb` return time, so it can only overstate notification latency) |

| Measure | n | p50 | p95 | max | Share under limit | Verdict |
|---|---|---|---|---|---|---|
| Search, chip tap to first frame (limit 3 s), first run | 60 | 3.41 s | 5.42 s | 7.41 s | 31.7% (19 of 60) | **Fails**; defect #265 |
| Search, re-run after #265 | 60 | 1.10 s | 1.42 s | 2.22 s | 100% (60 of 60) | Pass |
| Notification, event to banner (limit 10 s) | 60 | 1.70 s | 2.19 s | 3.29 s | 100% (60 of 60) | Pass |
| of which createdAt to banner | 60 | 0.17 s | 0.27 s | 1.79 s | 100% | n/a |
| of which event to createdAt | 60 | 1.50 s | 1.73 s | 2.08 s | 100% | n/a |

**First search run: what the raw lines show.** Searches whose results were all hidden by `dev.student`'s accepted days (Mon to Wed picks, 0 results) took 0.6–1.1 s. Searches with 143–167 results took 2.8–4.4 s warm and 5.4–7.4 s for the first search after each restart. The time grew with the number of results: Search read one host profile per result (the SDK serializes these) and composed every card before the first frame. Fix: #265, with lazy cards and the first screen's hosts read first (owner decision 2026-12-11).

## 5. Maps usage and budget alerts (#51)

**Boundary, enforced in CI (RC-28).** `functions/test/functions/mapsBoundary.test.ts`: only `src/routePreview.ts` and `src/routePreview/` reference the Routes client or `googleapis.com`; no other function imports from `routePreview` except `postSeries` and `sendRequest`, which take only the `DRAFT_ID_PATTERN` regex (the test pins both the files and the imported name, so a new caller fails); `package.json` has no Maps client library. `MapsBoundaryTest` (Android JVM): the Places SDK appears only under `data/places/` and in `di/AppContainer.kt`; no map-display or location import or permission; the only Maps artifact in `gradle/libs.versions.toml` is `places`.

**Counters, for the scripted session.** Debug Logcat events `maps places.autocomplete n=<count>` and `maps places.fetchPlace n=<count>` (in `PlacesSdkAutocomplete`, one per SDK call, no query or place id). The `route-preview complete` log line gains `routesCalls`, the number of calls that reached the Routes client after de-duplication (metadata only; no address). The `routePreview` result is unchanged.

**Owner decision 2026-12-09: budget alerts only.** No per-day quota caps on Places or Routes. Recorded in [setup/firebase.md](../setup/firebase.md).

**Scripted session** (emulators with the real Places key in `local.properties`, debug build; steps in DEVELOPMENT.md §2 "Performance check", part 2). Expected counts:

| Step | Places autocomplete | Places fetchPlace | Routes calls |
|---|---|---|---|
| Sign in, Search (pick days, open a series, close), Notifications, Profile view | 0 | 0 | 0 |
| Create Series: type in the pickup address sheet, choose one suggestion | at least 1 (one per search request the sheet makes) | 1 | 0 |
| Same for each stop added | at least 1 | 1 per stop | 0 |
| Review (once), Monday to Friday with identical times and stops | 0 | 0 | 2 (the `route-preview complete` line shows `routesCalls=2`) |
| Review again after a change | 0 | 0 | one more `route-preview complete` line, one per Review |
| Post the series | 0 | 0 | 0 (no new line) |
| Staff export (dev.staff) | 0 | 0 | 0 |

Observed (owner fills in):

| Step | Autocomplete | fetchPlace | Routes calls | Notes |
|---|---|---|---|---|
| Sign in and browse | 0 in the search runs | 0 in the search runs | not reported | The first 60-tap search log has no `maps` lines. Opening a series, Notifications and Profile were not reported separately; `MapsBoundaryTest` covers them |
| Pickup address | 1 (n=3) | 1 (n=1) | 0 | The counter runs per app process; the log was cleared after n=2 |
| Stop address | 1 (n=4) | 1 (n=2) | 0 | One stop |
| Review | 0 | 0 | 3 | Not the 2 expected above: the stop was added after the days were copied, so one day had a different route to campus |
| Review again | 0 | 0 | 3 | One more `route-preview complete` line. The terminal also showed an earlier `routePreview` run with no `complete` line; its cause wasn't established |
| Post | 0 | 0 | 0 | No new `route-preview` line |
| Export | not reported | not reported | not reported | Covered by `mapsBoundary.test.ts` and `MapsBoundaryTest` |

**Owner console checklist** (Google Cloud console, project `colpool`; every item is read-only, change nothing):

| Check | Where | Expect | Result |
|---|---|---|---|
| Maps usage by API method | *Google Maps Platform* → *Metrics*, last 30 days, group by API method | Only Places API (New) autocomplete and place details, and Routes `computeRoutes`; no Directions, Geocoding, Maps SDK or Distance Matrix | Places API (New) 148 requests and Routes API 10 requests in 30 days; no other Maps API had traffic (per API, not per method) |
| Enabled APIs | *APIs & Services* → *Enabled APIs* | Places API (New) and Routes API as the only Maps Platform APIs | As expected: Places API (New) and Routes API are the only Maps Platform APIs in the list |
| Budgets | *Billing* → *Budgets & alerts* | $10 project and $5 Maps (Places API (New) and Google Maps Platform - Routes) budgets, thresholds 50%, 90%, 100%, email to billing admins | Owner confirms the budgets are there |
| Cost by SKU | *Billing* → *Reports*, group by SKU, project `colpool` | Only Places autocomplete and details and Routes SKUs, inside the free allowances | Not reported |
| Quota caps | *APIs & Services* → *Quotas* | None set by us (owner decision 2026-12-09) | Not reported |

**Address search outage during the run.** Address search failed on one Windows account's emulator while it worked on another account, and worked again after a cold boot. That points to that emulator's network, though the exact error was never captured (the app shows no detail). The Maps Platform console also shows a billing-account warning. Places answered normally while the warning was showing, and its cause is still unknown.
