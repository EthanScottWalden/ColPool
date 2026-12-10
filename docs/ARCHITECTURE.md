# ColPool — Architecture

> **Status:** Draft v0.3 (2026-11-07). Derived from SDD v0.5 (`SPEC.md`) and the Implementation Plan (`INTENT.md`).
> **Authority:** `SPEC.md` wins on product behavior and rules; `INTENT.md` wins on sequencing and agent guardrails. This file summarizes the architecture those documents approve. If this file disagrees with them, they win and this file is fixed. If an issue seems to conflict with any of them, **stop and flag it** — don't pick an answer.
> **Scope:** Architecture only. Feature tasks live in GitHub Issues; domain policies live in `docs/POLICY.md`.

---

## 1. Purpose at a glance

ColPool is an **Android-only** app that lets commuting students at **one university (CBU)** set up recurring round-trip carpools ("ride series") between a pickup spot and campus, and lets university staff **export a CSV of scheduled trips**. (SDD §2.1, §2.2)

```
Android app (Kotlin) ──► Firebase Auth        sign in only
        │      ├────────► Cloud Firestore     read permitted data; write own profile; mark notifications read
        │      └────────► Cloud Functions     every trusted action (callable, with auth token)
        └──────────────► Google Places        address autocomplete (on device)

Cloud Functions ──► Firestore (admin) · Auth (admin) · Google Routes API (review only)
```

The authoritative diagram is **SDD Figure 1 (§5.2)**. The one-line model: **the client reads, the backend writes.** The app reads Firestore directly under Security Rules and writes only the student's own profile (and the read flag on their notifications). Everything else goes through a Cloud Function. (INTENT §1.1)

---

## 2. Approved technology (do not replace)

| Layer | Choice | Notes | Source |
|---|---|---|---|
| Client | Native **Kotlin Android** app | Only client, for students *and* staff. No web, iOS or desktop. | SDD §5.1, RC-25 |
| Identity | **Firebase Authentication**, email + password | Institution accounts carry a **custom claim** only developers set. | SDD §5.1 |
| Data | **Cloud Firestore** + **Security Rules** | Central store. Rules are the client-side access control. | SDD §5.1 |
| Backend | **Firebase Cloud Functions (Node.js, TypeScript)** | All trusted logic, the Routes key, the daily job. App→backend calls are **callable functions (`onCall`)**, including the export (CSV returned in the response). | SDD §5.1; owner decision 2026-11-07 |
| Region | **us-west2 (Los Angeles)** for Firestore and Functions | Closest to CBU. Firestore's location is permanent. | Owner decision 2026-11-07 |
| Real-time | **Firestore listeners** | In-app banners and live screens. **No push notifications** (FCM is out of scope). | SDD §5.1, §2.3, OQ-05 |
| Addresses | **Google Places SDK for Android** | Autocomplete on device; yields place ID + coordinates. | SDD §5.1, RC-13 |
| Routes | **Google Routes API (Compute Routes)** | Backend only, no live traffic. Not the legacy Directions API. | SDD §5.1, RC-14 |
| Billing | Firebase **pay-as-you-go** + Google Maps Platform billing, with budget alerts | Required before Phase 1 sign-up and autocomplete. One billing account; alerts at $10/mo (project) and $5/mo (Maps). Setup: [`docs/setup/firebase.md`](setup/firebase.md). | SDD §5.1, INTENT §1.3 |
| Environments | **One Firebase project**; **Emulator Suite** for local dev, tests and CI | No dev/staging/prod split for the MVP. | INTENT §1.3 |
| CI | **GitHub Actions** on PRs: Android build + Functions + Rules tests on the emulator | No deploys, no secrets in CI. | INTENT §5.1 (TMP-52, #54) |
| Deploys | Owner-run, `--project colpool` explicit, pinned firebase-tools, no alias, `.firebaserc` default stays `demo-colpool` | DEVELOPMENT.md §2 "Real-project deploy" | owner decision 2026-11-26 |

Not in the approved stack (don't add without a documented human decision): Cloud Storage, FCM, Firebase App Check (deferred past the MVP), any web hosting/portal, any other mapping/geo service, any third-party backend or database.

**Repository layout** (monorepo; owner decision 2026-11-07, revisit if it causes problems):

```
/
├─ android/               Kotlin app (module android/app; the Gradle root is the repo root: settings.gradle.kts, gradlew, gradle/)
├─ functions/             Cloud Functions (TypeScript); shared modules under src/shared/
├─ scripts/               reserved for developer scripts outside Functions; currently empty. The institution account (#15) and seed (#17) scripts live in functions/scripts/.
├─ firebase.json          emulator + deploy config
├─ firestore.rules
├─ firestore.indexes.json
└─ docs/
```

**Decided later, inside their first issue, then recorded here** (INTENT §6.2):

| Decision | Decided in | Value |
|---|---|---|
| Android UI toolkit, minimum Android version and app structure (pattern, modules) | #11 (TMP-02) | Jetpack Compose + Material 3, single Activity; minSdk 26 (compile 37, target 36); MVVM with one-way data flow, manual DI (`AppContainer`), single `:app` module packaged by feature. See [ADR 0001](adr/0001-android-setup.md). |
| Gradle root and emulator auto-start for debug builds | Developer tooling (#116, #117, #118), owner decision 2026-11-17 | Gradle root is the repo root, `:app` stays at `android/app`; Windows `assembleDebug`/`installDebug` start the seeded emulators in WSL (`npm run emulators:dev`). See [ADR 0001](adr/0001-android-setup.md). |
| Functions toolchain and emulator harness | #12 (TMP-03) | TypeScript on a Node 22 runtime (Node >=24.12 for dev and CI), `node:test`, emulator project `demo-colpool`, default-deny `firestore.rules`, project-local `.cache/`. See [ADR 0003](adr/0003-functions-emulator-setup.md). |
| Exact Firestore collection layout | #13 (TMP-04), #20 (TMP-14) | Core: `users`, `privateDetails`, `profiles`, `consents`, `profileAccess`, `schedules`, `campusPoints`, `options/profile`, one doc per student where per-student. See [data model](data-model.md) and [ADR 0002](adr/0002-firestore-layout.md). Series and drafts: `series/{seriesId}` (seats per weekday in `openSeats`, search fields `status` and `openWeekdays`) and `seriesDrafts/{draftId}` (reviewed input hash and routes); layout final (owner decision 2026-11-26), see [ADR 0006](adr/0006-series-draft-seat-layout.md) and [data model](data-model.md) §2.10-2.11. Requests: `requests/{seriesId}_{riderUid}`; [ADR 0010](adr/0010-requests.md), [data model](data-model.md) §2.12, layout final 2026-11-26 (per-weekday statuses, decline reasons and timestamps, and series `cancelledAt` / `endedAt`: six statuses, accepted stays accepted on cancel or end, owner decisions 2026-11-29, #26, [ADR 0012](adr/0012-request-lifecycle-timestamps.md), [data model](data-model.md) §2.12). Accept and decline: one `decideRequestDay` callable over the shared seat path; accept writes `co:` access, decline drops `req:` (owner decision 2026-11-29), [ADR 0013](adr/0013-accept-decline-seat-path.md) (#40). Remove, leave and withdraw: `removeRiderDay` (host) and `leaveRequest` (rider) on the same path, each writing its own `co:` and `req:` drops; "all", "all-accepted" and "all-pending" notify the host once per kind (owner decisions 2026-11-29, 2026-12-01), [ADR 0014](adr/0014-remove-leave-withdraw.md) (#41, #42). Weekday rosters: `series/{seriesId}/rosters/{weekday}` = `{hostId, riderIds}`, up to 6 riders, readable by the host or a listed rider while the series is active, backend-written through `functions/src/shared/roster/`; [ADR 0011](adr/0011-weekday-rosters.md), [data model](data-model.md) §2.10a (#166). |
| How rules recognize a consented student (custom claim vs reading the consent record) | #13 (TMP-04) | Rules read the record: `exists(consents/{uid})`; no consent claim. See [ADR 0002](adr/0002-firestore-layout.md) §1. |
| Institution custom claim key | #18 (TMP-13), #15 | `institution: true` (boolean). Rules treat any `institution` claim as institution; the script sets `true`. Rules check it alongside the consent record (`isInstitution()` in `firestore.rules`); #15's script sets it. Owner decision 2026-11-16. |
| Role routing signal, splash and Firestore cache | #19 (TMP-06) | Staff = `institution` token claim; students = server read of own `privateDetails` (denied = no consent, missing = Onboarding, address = Search; errors = retry, never a route). Android system splash (core-splashscreen). Firestore memory-only cache. Log out lives on the Profile screen (#27) and Onboarding. See [ADR 0004](adr/0004-sign-in-routing.md). |
| How profile permissions and weekday rosters are stored | #13 (TMP-04), #44 (TMP-37) | Permissions: one backend-only `profileAccess/{ownerId}` doc with reason sets (idempotent). See [ADR 0002](adr/0002-firestore-layout.md) §3, [data model](data-model.md) §2.5. Weekday rosters: `series/{seriesId}/rosters/{weekday}` = `{hostId, riderIds}` (owner decision 2026-11-26), contract #166, [ADR 0011](adr/0011-weekday-rosters.md). Who writes them (owner decision 2026-11-29): #40's seat path writes `co:` on accept and drops `req:` on decline and auto-decline; #41 and #42 write their own drops for remove, leave and withdraw ([ADR 0014](adr/0014-remove-leave-withdraw.md)); #44 keeps cancel, end and the Rules matrix ([ADR 0013](adr/0013-accept-decline-seat-path.md)). Daily end job (#47): scheduled `endSeries`, 12:05 AM Pacific, ends series whose end date is before today's Pacific date and re-calls `closeSeries` for series closed in the last 2 days to finish staged closes; active-then-filter, no new index ([ADR 0016](adr/0016-close-callers.md)). Close step (owner decision 2026-11-30): `closeSeries(db, seriesId, "cancel"\|"end", now)` in the seat path is the one entry point for #46 and #47; one transaction up to 500 writes, otherwise an atomic first transaction that ends all access and idempotent follow-up chunks ([ADR 0015](adr/0015-close-series.md)). |
| How the backend finds a student's accepted and hosted weekdays across series for RC-32 conflict checks (e.g. a per-student schedule record kept in the same transactions) | #13 (TMP-04), #20 (TMP-14) | One `schedules/{uid}` doc per student, kept in the same transactions as every lifecycle change; concurrent accepts serialize on it. See [ADR 0002](adr/0002-firestore-layout.md) §4. Edge semantics: [ADR 0007](adr/0007-shared-series-validation.md). |
| Route preview | #28 (TMP-16) | Callable `routePreview`, latLng waypoints, per-leg rounding; [ADR 0008](adr/0008-route-preview.md). |
| Post series | #30 (TMP-17) | `postSeries` callable, one transaction, idempotent on draft id; [ADR 0009](adr/0009-post-series.md). |
| Notification records and writer | #21 | `users/{uid}/notifications`, server-rendered text, deterministic ids, read-only flip; [ADR 0005](adr/0005-notifications.md). |
| Trip counting | #29 | pure `countSeriesTrips` in `functions/src/shared/trips/`; [ADR 0017](adr/0017-trip-counting.md). |
| Series dates | #194 | Saved `startDate`/`endDate` are the first and last riding days, snapped in `validateSeriesInput`; [ADR 0019](adr/0019-snapped-series-dates.md). |
| Export | #32 (TMP-42) | `exportTrips` callable returns `{csv, fileName, summary}`; one row per student, series and Monday-Sunday week; [ADR 0018](adr/0018-institution-export.md). |
| Export screen (Android) | #36 | Date range, summary card, share via `ACTION_SEND` `text/csv` through a FileProvider limited to `cacheDir/exports/`; the file is deleted before each export, on log out and at staff screen start; no preview table, no new dependency. |
| Performance dataset size | #50 | 1,000 students / 200 active series, emulator; [ADR 0020](adr/0020-performance-check.md) |

---

## 3. Components and responsibilities

### 3.1 Android app

- All screens in SDD Figure 2. Screen names in code and issues follow Figure 2.
- Role routing after sign-in: institution claim → Export Carpool Data only (no tabs); student without starting address → Onboarding; otherwise → Search. A student account without a consent record can't use the app. (US-01, US-02, RC-06)
- Reads Firestore directly; listens for notifications.
- **Ranks search results on device** by straight-line distance from the rider's stored starting coordinates. No Maps call. (RC-19)
- Computes the preference match percentage (formula in INTENT §6.3); it never changes result order. (RC-20, RC-21)
- Address entry via Places autocomplete; only a chosen suggestion is accepted. (RC-13)
- Shares the export CSV through Android's share menu, using a FileProvider limited to `cacheDir/exports/` (the file is deleted on the next export, on log out and at staff screen start). (US-17)
- **Never** computes or supplies distances, times, seats, request states or trip counts that the backend stores. UI checks mirror backend checks for UX only.

### 3.2 Cloud Functions (backend)

| Function / job | Responsibility | Source |
|---|---|---|
| Sign-up | Checks `@calbaptist.edu`, password, name lengths, consent; creates Auth account + user records + consent record (server timestamp) in one step; deletes the Auth account if a later step fails, and logs failures (uid and error code only). Errors carry `details.reason`, listed in `functions/src/shared/auth/reasons.ts` (`SIGN_UP_REASONS`). Every student-facing callable first runs the shared `requireStudent` check (`functions/src/shared/auth/requireStudent.ts`): signed in, no `institution` claim, consent record exists. | RC-06, INTENT §3.1 |
| Route preview | Runs shared validation; calls Routes once per weekday × direction (identical legs are sent once, [ADR 0008](adr/0008-route-preview.md)); computes expected times; stores result on a **server-side draft** with a "what was reviewed" marker; names the failing address. | RC-12, RC-14, RC-28 |
| Post series | Re-runs shared validation (start date, matching date, RC-31, no weekday the host rides in a conflicting series per RC-32); confirms draft unchanged since review; saves exactly the reviewed results; idempotent on duplicate tap; makes host profile visible. | RC-12, RC-31, RC-01 |
| Send request | One request per rider × series; checks open seat, trips left and schedule conflicts for each chosen weekday; grants host view of requester; notifies host. | RC-16, RC-01, RC-32, RC-33 |
| Accept / decline | One weekday at a time (the app's accept all / decline all, #201, makes one call per pending weekday; no new function); accept only with an open seat, trips left and no schedule conflict; atomic seat + request state + timestamp + search fields; auto-declines that weekday in other pending requests when full, **and** the rider's conflicting pending weekdays in other series, all in the same transaction; `decideRequestDay` (host only; a non-host or a missing request gets the same `not-found`, RC-01) writes `co:` on accept and drops `req:` on decline when no day is pending or accepted, and updates the roster ([ADR 0013](adr/0013-accept-decline-seat-path.md)); one notification per weekday decision. | RC-15, RC-32, RC-33, US-08, US-15 |
| Remove rider / leave / withdraw | `removeRiderDay` (host only; a non-host or missing request gets the same `not-found`) and `leaveRequest` (rider only; request id built from the caller's uid) reuse the shared seat path in one transaction: seat reopens, timestamp, roster, `co:`/`req:` drops, notification (rider told of a removal; host told once per kind on leave/withdraw). `leaveRequest` targets: one day, `all`, `all-accepted` (leave every accepted day), `all-pending` (withdraw every pending day; owner decision 2026-12-01, #45). No rejoining; no time cutoff ([ADR 0014](adr/0014-remove-leave-withdraw.md)). | RC-15, RC-16, US-08, US-12 |
| Cancel series | Status change (never delete); pending weekdays become declined (no per-weekday notifications); record cancel time; update permissions; notify every rider with a pending or accepted request (the host gets none). Shared close step: `closeSeries` ([ADR 0015](adr/0015-close-series.md)). Callable `cancelSeries`, host only, any time until the series ends ([ADR 0016](adr/0016-close-callers.md), #46). | US-06, RC-24 |
| Daily end-of-series job | Scheduled `endSeries`, 12:05 AM America/Los_Angeles ([ADR 0016](adr/0016-close-callers.md)); marks series ended when `endDate` is before today's Pacific date, by server clock; also finishes partial staged closes (last 2 days); pending weekdays become declined; notifies the host and every rider with a pending or accepted request (one notification each, via the same `closeSeries`, [ADR 0015](adr/0015-close-series.md)); updates search fields/permissions; **idempotent**. | RC-17, INTENT §6.1 |
| Export (`exportTrips`, [ADR 0018](adr/0018-institution-export.md)) | Institution claim only; rejects a range whose start is after its end or whose end is after today (Pacific); builds CSV from stored records via the trip-counting module; returns the file to the app. | US-17, RC-07, RC-23 |
| Institution account script | **Developer-run, outside the app** (`functions/scripts/create-institution-account.ts`, not in `src/`; usage in `DEVELOPMENT.md`). Creates the account and sets the claim. | RC-07, #15 |

### 3.3 Shared backend modules ("contracts")

Each exists **exactly once**. Changing one is its own reviewed contract-change issue, never part of a feature issue. (INTENT §4, §5)

| Module | Used by | Contract issue |
|---|---|---|
| Core schema + profile-permission model | everything | #13 (TMP-04) |
| Series / draft / seat data model (incl. copied search fields: open weekdays, pickup coordinates, status) | hosting, search, lifecycle | #20 (TMP-14) |
| Shared series validation and weekday-conflict test (`functions/src/shared/validation/`; [ADR 0007](adr/0007-shared-series-validation.md)) | route preview **and** post; conflict test also #35, #40 | #23 (TMP-15) |
| Notification writer | every function that notifies, daily job | #21 (TMP-28) |
| Per-weekday timestamp contract (accepted / left / removed / cancelled, server timestamps; [ADR 0012](adr/0012-request-lifecycle-timestamps.md)) | lifecycle functions, trip counting | #26 (TMP-31) |
| Seat-update path (Firestore transaction: `functions/src/shared/seats/`, [ADR 0013](adr/0013-accept-decline-seat-path.md)) | accept, decline, remove, leave, withdraw, cancel, end | inside #40 (TMP-32); extended for #41, #42 (owner decision 2026-11-29, [ADR 0014](adr/0014-remove-leave-withdraw.md)) and for the close step of cancel and end (owner decision 2026-11-30, #44, [ADR 0015](adr/0015-close-series.md)) |
| Trip-counting module (`functions/src/shared/trips/`, pure `countSeriesTrips`; [ADR 0017](adr/0017-trip-counting.md)) | export, Phase 6 checks | #29 (TMP-41) |
| Consent gate (rejects student accounts without a consent record) | every student-facing function | inside #14 (TMP-05) |

### 3.4 Firestore (logical entities)

Core, series and draft collection names are decided ([data model](data-model.md)); the request name is decided (#35, ADR 0010); the roster name is decided (`rosters` subcollection, #166). Logical entities and who may touch them:

| Entity | Client read | Client write |
|---|---|---|
| Public profile (`profiles`) | owner; permitted viewers (RC-01) | **owner only**, within RC-30 limits and predefined values |
| Private details (`privateDetails`: starting address + coords + place ID) | **owner only** | owner (via profile edit) |
| Account record (`users`: email) | **owner only** | **never** |
| Consent record (`consents`) | — | **never** |
| Profile permissions (`profileAccess`) | as needed by rules | **never** |
| Student schedule (`schedules`, RC-32 lookup) | owner | **never** |
| Campus points (`campusPoints`), option lists (`options/profile`) (seeded) | students | **never** |
| Series draft (`seriesDrafts`) | its host (get only) | **never** |
| Series (`series`: stored routes, per-weekday `openSeats`, status) | students | **never** |
| Request (one per rider × series) | its rider and the series host | **never** |
| Weekday roster | host; riders accepted on that weekday | **never** |
| Notification | its recipient | read flag only |

Institution accounts read nothing in the app; they only call the export function. An account with neither a consent record nor the institution claim can read and write nothing. (INTENT §3.1)

---

## 4. Key flows

1. **Sign-up:** app → sign-up function → Auth account + records + consent in one step → app signs in. Plain Auth sign-ups outside the app are possible, so rules and functions treat consent-less student accounts as unusable. (§5.2 ¶1)
2. **Address entry:** app ↔ Places (session tokens) → place ID + coordinates stored with the address. (RC-13, INTENT §6.1)
3. **Host a series:** Create Series → route-preview function (validation → Routes API × weekday × direction → draft) → Review screen reads the draft → post function (revalidate, check draft unchanged, save exactly what was reviewed). Never recalculated after posting. (RC-12, RC-14)
4. **Search:** app queries active series with an open seat on a chosen weekday (copied open-weekday field + status filter + index) → excludes own and already-requested → drops weekdays with no trips left, worked out from the schedule and end date (RC-33; the request and accept functions enforce it on the server clock) → sorts on device by straight-line distance. No Maps call. (RC-19, RC-26)
5. **Request lifecycle:** every state change is a function call running a Firestore transaction that updates seats, request state, timestamps, search fields, permissions/rosters **together**, then writes notifications via the writer. (RC-15, INTENT §6.1)
6. **Notifications:** functions write notification docs → app listener shows a banner for a few seconds, and history with unread badge. Target: 95% within 10 s with the app open. (RC-27)
7. **Export:** staff picks a date range ending no later than today → export function checks claim and range → trip-counting module → CSV (UTF-8 with BOM, quoted fields) → app → Android share sheet. No Maps call. (US-17, INTENT §3.5)

---

## 5. Boundaries and allowed dependencies

**Allowed:**
- App → Auth (sign-in/sign-out only; never account creation for students).
- App → Firestore (reads under rules; own profile writes; notification read flag).
- App → Cloud Functions (callable functions, carrying the user's auth token).
- App → Places.
- Functions → Firestore, Auth (admin), Routes API.
- Function handlers → shared backend modules → Firestore. Shared modules don't depend on handlers.

**Forbidden:**
- App → Routes API, or any Maps call outside address entry.
- Functions → Routes from anywhere but route preview. Search, viewing a series and export **never** call a Maps service. (RC-28)
- App writes to series, drafts, seats, requests, rosters, consent, permissions, or notifications (other than the read flag) — **not even temporarily as scaffolding**. (INTENT §4)
- A second copy of validation, seat updates or trip counting. (INTENT §4)
- Any path that lets one university's data reach another's (relevant only if multi-university is ever added; RC-02).

---

## 6. Trust, security and privacy boundaries

| Boundary | Rule | Source |
|---|---|---|
| Device ↔ Firestore | Security Rules are the access control. **UI hiding is not access control.** Every rule is tested in the emulator before the feature merges. | INTENT §1.3, §4 |
| Device ↔ Functions | Functions trust only the auth token and server state. Re-check every rule the UI checks. | RC-12, RC-15 |
| Consent | No student account exists without a consent record; consent-less accounts can't use the app. Consent can't be withdrawn. | RC-06, RC-24 |
| Institution role | Custom claim, set only by the developer script. Export only — no profiles, series or writes. | RC-07 |
| Private data | Starting address and email live apart from the public profile, in separate owner-only records (`privateDetails`, `users`). Never in another user's view, notification text, function logs, or the export (except the email column US-17 requires). Starting address is used **only** for ranking. | RC-01, RC-05, INTENT §6.3 |
| Profile visibility | Only the four RC-01 cases; access ends immediately when no case holds. Permissions are maintained by functions **in the same transaction** as the change that causes them. | RC-01, INTENT §6.1 |
| Secrets | Nothing in the repo. Routes key only in the backend's secret storage. No secrets in CI. | RC-04 |
| Places key | Ships in the app, so it is **public by design**. Protected by restricting it to the Places API only, the Android app restriction (package name + signing-cert fingerprint), quotas and budget alerts — not by secrecy. Injected at build time with the **Secrets Gradle plugin**: real key in uncommitted `local.properties`, committed placeholder so CI builds without it. | RC-04, RC-28, RISK-08; owner decision 2026-11-07 |
| Data minimization | No collection, field or service exists for sensitive categories, media or messaging, so none of them can be stored (hence no Cloud Storage). | RC-03, RC-08, RC-09 |

Product privacy and safety rules (who sees what, test data, verification wording) are in `docs/POLICY.md` §3 and §12.

---

## 7. Invariants (must / never)

**Time**
- **Server clock decides** ended series, trip counting and export. Never the device clock. (RC-17)
- All times are **America/Los_Angeles** with DST. Departure times are stored as **local clock times**; conversion to instants happens in the backend and is tested with a DST week. Display is 12-hour. (RC-18, INTENT §6.1)
- A trip counts by its **scheduled departure from the pickup spot**, not its calendar date. (DD-14, RC-23)

**Data**
- **Nothing is deleted.** Cancel and end change status; series, requests, consent and notifications are kept. (RC-24)
- A posted series is **immutable**. Stored routes are **never recalculated**. (RC-12, DD-06)
- Exactly **one request per rider × series**, ever; no rejoining a weekday. Enforced by record structure, not just a check. (RC-16)
- A student is never accepted on two conflicting weekdays (same weekday, a shared ride date today or later), whether as rider or host; conflict checks run in the backend on request, accept, review and post. (RC-32)
- A weekday with no trips left can't be requested or accepted, decided by the server clock. (RC-33)
- Seats are per weekday; the backend is the single source of truth; changes are **atomic** — two riders can never take the last seat. (RC-15)
- Every address has coordinates from Places. (RC-13)
- Campus points and profile option lists are seeded by developer scripts and never written by the client. (RC-11, RC-22)

**Process**
- Rules come with features; contracts change only through their own issue. (INTENT §4)
- Scheduled jobs and post are **idempotent**.

**Scope:** product non-goals are listed in `docs/POLICY.md` §13 (from SDD §2.3). Technology not in the approved stack is listed in §2.

---

## 8. Runtime and deployment

- **One Firebase project** hosts Auth, Firestore, Functions and the scheduled job; the Maps billing account and keys sit alongside it. (INTENT §1.3)
  - Project ID `colpool`. Console: https://console.firebase.google.com/project/colpool/ (needs owner sign-in).
  - Billing, budgets, Maps APIs, keys and the `ROUTES_API_KEY` secret: [`docs/setup/firebase.md`](setup/firebase.md) (#10).
- **Firebase Emulator Suite** runs locally and in CI; all rules and function tests run against it. CI never deploys.
- Scale target: one university, MVP load. Search (95% < 3 s) relies on query-then-rank-on-device; beyond MVP scale it would need geographic filtering, which is out of scope. (RC-26, INTENT §6.1)
- Maps usage must stay within free allowances: restricted keys, budget alerts, Places session tokens, routes only at review. (RC-28, RISK-08)

---

## 9. Open items — do not guess

| Item | Status | Owner / where |
|---|---|---|

**Accepted architectural risks** (don't "fix" by adding scope): stale permissions if a function fails mid-update (mitigated by same-transaction updates); late series ending of up to a day; a series with more than about 480 distinct requesters cannot be closed, because the atomic first transaction of a staged close would exceed 500 writes; it fails safely with a logged error, and nothing caps pending requests per series ([ADR 0015](adr/0015-close-series.md), #44 review); partial sign-up leaving a consent-less Auth account (unusable by RC-06, logged); search won't scale past MVP without geo-filtering; unverified emails (RISK-04); estimated, not live, route times (RISK-09); sign-up account enumeration (below); the address sheet not opening on one Medium Phone API 36 emulator ([ADR 0001](adr/0001-android-setup.md#places-autocomplete-16), owner decision 2026-11-19). See SDD §7.2 and INTENT §6.1.

**Staged close window** (owner decision 2026-11-30, #44): a series that needs more than 500 writes to close (about 93 pending riders next to 42 accepted ones) closes in stages. Access, status and seats end in the first, atomic transaction; the pending-to-declined patches, schedule cleanup and notifications follow in chunks over a few seconds. During that window a request can still look pending although the series is closed, and a rider can briefly lack the notice. A retry of `closeSeries` finishes the chunks ([ADR 0015](adr/0015-close-series.md)).

**Sign-up account enumeration** (owner decision 2026-11-16, #14): the sign-up `email-in-use` error reveals whether a CBU email already has an account. Accepted for the MVP. App Check is deferred past the MVP and there is no rate limit. Related case: if a function crash leaves an Auth user with no docs (an orphan Auth account), that email keeps returning `email-in-use` until a developer deletes the Auth user.

---

## 10. Where to look

| Need | Go to |
|---|---|
| Product rules (RC-##), user stories | `SPEC.md` §3–§4 |
| Architecture diagram and narrative | `SPEC.md` §5 (Figure 1) |
| Screen flow | `SPEC.md` §6.1 (Figure 2) |
| Design decisions, risks | `SPEC.md` §7 |
| Enduring product and domain rules, non-goals | `docs/POLICY.md` |
| Phase direction (one page) | `docs/ROADMAP.md` |
| Detailed tasks, status, sequencing | [GitHub Project](https://github.com/users/EthanScottWalden/projects/1) and Issues (authoritative) |
| Phase order, critical path, sequencing rules | `INTENT.md` §2, §4, §4.1 |
| Match formula, agent guardrails | `INTENT.md` §6.3 |
| Issue ↔ TMP mapping | `INTENT.md` §5.2 |
| Notification wording (reference) | `docs/backlog-proposal.md` Appendix B |
| Visual reference (not authoritative) | Prototype: https://claude.ai/artifact/BfQnzLbSXie9qTrGaGk7wP, `docs/issue-assets/prototype/` |
