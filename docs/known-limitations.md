# Known limitations (MVP)

What the MVP knowingly does not do, and the risks it accepts. This list adds no product scope. Every entry quotes [SPEC.md §7.2](../SPEC.md#72-open-questions-assumptions--risks) (and [INTENT.md](../INTENT.md) where noted); if a quote and SPEC differ, SPEC wins. Written for the demo ([INTENT.md §3.6](../INTENT.md#36-phase-6--integrated-validation--mvp-hardening), "Known limitations"). The checklist of what was tested is in [acceptance-checklist.md](acceptance-checklist.md).

Agents must not build any of the deferred items below ([INTENT.md §1.3](../INTENT.md#13-planning-assumptions--scope-guardrails): "Agents must not build a no-class calendar, skippable dates or push notifications.").

## Deferred to after the MVP

### OQ-04 – Holidays and Breaks

> A series' date range will often include holidays and breaks when nobody commutes. In the MVP those dates still count as scheduled trips, and the export is labelled as scheduled trips (RISK-05). After the MVP, consider a university calendar of no-class days, or letting hosts skip dates.

What this means in the product: a trip on a holiday is exported like any other scheduled trip (RC-23, US-17). The export file says it lists "scheduled trips, not verified ones". Hosts cannot skip dates ([SPEC §2.3](../SPEC.md#23-out-of-scope--non-goals): "Editing a posted series, skipping individual dates, or excluding holidays within a series' date range.").

### OQ-05 – Notifications While Away

> In-app banners rely on Firestore listeners, and there are no push notifications. In the MVP, students who were away see the unread count when they return, and push notifications stay out of scope (Section 2.3). After the MVP, consider push notifications or email summaries.

What this means in the product: a student who is not in the app learns of an event only by the unread count on return (US-16). Nothing reaches the device while the app is closed ([SPEC §2.3](../SPEC.md#23-out-of-scope--non-goals): "Push notifications. Notifications are in-app only.").

## Accepted risks

SPEC lists RISK-01 to RISK-14. RISK-03 isn't listed here: it is mitigated by atomic transactions (RC-15), with race tests listed in the [checklist](acceptance-checklist.md). The others remain at least partly open in the MVP. "Accepted" is SPEC's own word where it uses it; where SPEC says "watch" or "monitor", the entry says so.

| Risk | SPEC wording | MVP position |
|---|---|---|
| **RISK-01** Driver verification and rider safety | "A CBU email shows someone belongs to the university, but not that they are a safe driver, own the vehicle, or are insured. The app must not imply that it verifies drivers." | Not mitigated beyond not claiming verification. External driver verification is a non-goal ([§2.3](../SPEC.md#23-out-of-scope--non-goals)). |
| **RISK-02** Mistakes in a series that can't be edited | "A series can run for a whole semester, so a mistake in a pickup spot, time or stop means cancelling it, which removes every rider. The review step reduces this, but it remains a usability risk to watch in testing." | Partly mitigated by the review step (RC-12). Editing a posted series is out of scope. |
| **RISK-04** Unverified email addresses | "Without email verification, someone could register with a CBU-style address they don't own. Their activity would then appear in the university export under that address. This is accepted for the MVP." | Accepted. Domain check only (RC-02). Includes address squatting: someone can register another student's CBU address, which then shows in the US-17 export email column (security review, #49, 2026-12-10: consequence of the no-verification decision in POLICY §2; no code change). Also see RISK-13. |
| **RISK-05** Scheduled trips aren't actual trips | "The export assumes every scheduled trip happened. Missed days, holidays (OQ-04) and informal changes between students will make the numbers higher than reality, so the university should treat them as estimates." | Accepted. The export is labelled as scheduled trips. |
| **RISK-06** Exposed pickup spots and stops | "Despite the advice to use public places, some hosts will enter a home address as a pickup spot, or a home or school as a stop, for example when dropping off a family member. Every student who searches can see these addresses." | Partly mitigated by the public-places note while entering addresses (US-03, RC-05). Not enforced. |
| **RISK-07** Too few matches | "ColPool serves one university, and a match needs a nearby pickup spot, the right weekdays and compatible times. Early on, many students may find no suitable series, which could stop the app from gaining users." | Not mitigated. Adoption risk. |
| **RISK-08** Mapping service costs and limits | "Google Maps Platform requires a billing account, and its free monthly allowance could be exceeded if usage grows, if autocomplete is called more often than planned, or if hosts go back and forth between editing and review many times, since each review recalculates routes. Usage should be monitored, and RC-28 followed." | Partly mitigated by RC-28 (calls only for autocomplete and route calculation at review). Monitoring and budget alerts are a person's job. Route-preview cost abuse (#49, owner decision 2026-12-10): any consented student can call `routePreview` repeatedly, and each call makes paid Routes calls. There is no per-student cap, because a persistent counter would need a change to contract #13. The only control is the $5 Maps budget alert (email only, no cutoff; owner decision 2026-12-09, #51); see [Firebase setup](setup/firebase.md). |
| **RISK-09** Estimated distances and times | "Miles and times assume the recommended route without live traffic, calculated at review and saved when the series is posted. Real trips will differ, which affects both the expected times riders see and the export's mileage." | Accepted. Live traffic and recalculation are non-goals ([§2.3](../SPEC.md#23-out-of-scope--non-goals)). |
| **RISK-10** Riders locked out of days | "Because of DD-13, a rider accepted only for Monday cannot ask to add Wednesday later, and a rider whose weekday was declined automatically cannot get back on when a seat opens. Riders in this position have to find another series. This is accepted for the MVP; revisit it if testing shows it frustrates riders." | Accepted (RC-16). |
| **RISK-11** Students under 18 | "ColPool does not require or verify age. Age is an optional profile field, and an entered age must be 18 or older (RC-30), but a student can leave it blank, so a student under 18 with a CBU email, such as a dual-enrollment student, could ride with or host adults they don't know. Almost all university students are 18 or older, so this is accepted as a risk for the MVP." | Accepted. |
| **RISK-12** No moderation or reporting | "Users write free text (names, about me, vehicle descriptions) and ride with people they don't know, but ColPool has no way to report or block a user and no content filter, and institution accounts cannot moderate. This is accepted for the MVP." | Accepted. |
| **RISK-13** Non-students with CBU emails | "Sign-up checks only the email domain, so CBU faculty and staff can also create student accounts and appear in the export as students. This is accepted for the MVP." | Accepted. |
| **RISK-14** Cash payments and insurance | "Hosts collect cash from riders, and a driver's personal car insurance may not cover rides they are paid for. ColPool shows no wording about payments or insurance beyond the note that drivers aren't verified. This is accepted for the MVP." | Accepted. In-app payments are a non-goal. |
