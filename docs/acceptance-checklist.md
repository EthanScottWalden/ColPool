# SDD acceptance checklist (US-01 to US-17)

Maps every pass/fail sentence in [SPEC.md §3](../SPEC.md#3-user-stories--acceptance-criteria) to the evidence that covers it and the result. Limits the MVP accepts are in [known-limitations.md](known-limitations.md).

## Summary

**Totals (100 rows: 97 SPEC pass/fail sentences across US-01 to US-17, plus 3 added performance and Routes checks, 04.3, 09.7 and 15.2):** 91 Pass (automated), 2 Pass (owner measured), 7 Needs device check, 0 Gap, 0 failing tests.

**Run:** 2026-12-08 on branch `feature/48-acceptance-checklist`, base commit `3afa045` (docs-only changes on top), WSL2 sandbox.

| Suite | Command | Result |
|---|---|---|
| Functions and Security Rules (emulator) | `cd functions && npm test` | 686 tests, 686 pass, 0 fail, 0 cancelled (about 10.7 minutes; the race tests take about 60 s each in the sandbox) |
| Android unit and screen tests | `android/scripts/sandbox-gradlew.sh testDebugUnitTest verifyRoborazziDebug` | BUILD SUCCESSFUL: 649 tests in 78 classes, 0 failures, 0 errors, 0 skipped |
| Roborazzi screenshot check | same command, `verifyRoborazziDebug` | Passed against the 94 golden images in `android/app/src/test/screenshots/` |

Not run here: `npm run test:e2e` (blocked in the agent sandbox), device checks, and anything that calls real Google services.

**Needs device check (owner):** 01.3 real sign-in against Auth; 02.2 and 03.2 real Places autocomplete; 03.6 the public-places note text (screenshots only, no text assertion); 04.3 real Routes results; 17.3 CSV opens in Excel; 17.9 Android share sheet.

**Gaps (proposed defect Issues, linked to #53):**

- **G1 (row 01.4), closed by #231:** "Add a test that sign-up never sets the institution claim" (no assertion in `signUp.test.ts`; the claim is only set by the developer script, which is tested).
- **G2 (rows 05.2, 06.2, 09.5), closed by #232:** "Add tests that the Hosting and Search queries leave out cancelled series and series past their end date" (the `status == active` queries in `FirebaseSearchBackend` have no test; the stored state they rely on is tested in `closeSeries`, `cancelSeries` and `endSeries`, and a cancelled series has no open weekday, so Search already leaves it out indirectly. Low impact).

Known-limitations list: [known-limitations.md](known-limitations.md).

## How to read this

Result values:

- **Pass (automated)**: an automated test or screenshot test covers the sentence, and it passed in the run above.
- **Pass (owner measured)**: the owner measured it on the emulators and it met the target; the numbers are in the linked ADR.
- **Needs device check**: only a manual check on a device or the emulators can show it (real Google services, Android share sheet, Excel, timing on a phone). The owner does these during the staging review.
- **Gap**: no test covers the sentence, or it can't be checked as written. Each gap is listed in the summary with a proposed defect title.

Evidence path prefixes:

- `F:` = `functions/test/`. Test names are the `it(...)` titles.
- `A:` = `android/app/src/test/java/io/github/ethanscottwalden/colpool/ui/`. Test names are the Kotlin function names.
- `S:` = `android/app/src/test/screenshots/` (Roborazzi golden images, checked by `verifyRoborazziDebug`; they prove the screen still looks as recorded, not that the recording is right).

Seat, request and time rules are tested on the Firestore emulator with a fixed clock, including the daylight-saving weeks of 2026-03-08 and 2026-11-01 (America/Los_Angeles).

## US-01 – University Login

| # | Pass/fail sentence | Evidence | Result |
|---|---|---|---|
| 01.1 | Sign-up succeeds only with an `@calbaptist.edu` email, a password, first and last name and agreement to the consent statement (RC-02, RC-06, RC-30) | F:functions/signUp.test.ts (email, password, names, consent blocks; "success: Auth user and three docs..."); A:auth/SignUpFormTest emailMustBeCbuDomain, passwordNeedsEightCharactersAndIsNotTrimmed, namesUpTo30CharactersAfterTrim; A:auth/AuthViewModelTest signUpNormalizesThenSignsIn; S:auth_sign_up_errors | Pass (automated) |
| 01.2 | Sign-up cannot be completed without agreeing (RC-06) | F:functions/signUp.test.ts "consent" block, "induced failure ... no docs remain"; F:rules/institution-and-no-consent.test.ts "account with neither consent record nor claim"; A:auth/AuthViewModelTest signUpWithoutConsentIsBlockedAndShowsError, signInThenNoConsentClearsPasswordKeepsEmail; A:session/SessionViewModelTest noConsentSignsOutWithNotice; S:auth_no_consent | Pass (automated) |
| 01.3 | Sign-in succeeds only with a registered email and its matching password | A:auth/AuthViewModelTest signInCallsBackendThenRoutes, signInFailureShowsErrorAndDoesNotRoute, blankSignInDoesNotCallBackend; A:auth/BackendMappingTest signInErrorsMapToWrongEmailOrPassword. The credential check itself is Firebase Auth; the app tests use a fake backend. | Needs device check |
| 01.4 | Institution accounts cannot be created through sign-up (RC-07) | F:scripts/create-institution-account.test.ts (the only path that sets the claim); F:functions/signUp.test.ts "success: the new account has no institution claim and no other custom claims (RC-07)" | Pass (automated) |
| 01.5 | A staff member signed in with an institution account sees only the data export (RC-07) | A:session/SessionViewModelTest staffClaimGoesToStaffWithoutReadingPrivateDetails; A:export/ExportScreenTest formShowsEmailDatesAndNothingElse; F:rules/institution-and-no-consent.test.ts (denied everything); S:staff_export | Pass (automated) |

## US-02 – Profile and Onboarding

| # | Pass/fail sentence | Evidence | Result |
|---|---|---|---|
| 02.1 | After sign-up, onboarding asks for a starting address and offers the optional fields: age, gender, interests, major, current year, traits, about me | A:onboarding/OnboardingViewModelTest savesIdsNotLabelsInListOrder; A:onboarding/OptionsParsingTest; A:profile/SeededOptionsTest; S:onboarding_empty, onboarding_filled | Pass (automated) |
| 02.2 | The starting address is entered with address autocomplete (RC-13) | A:address/AddressSearchViewModelTest; A:onboarding/OnboardingAddressWiringTest; S:address_search_suggestions. Real Places suggestions need the real key. | Needs device check |
| 02.3 | The starting address is required; the other onboarding fields can be skipped (RC-30) | A:onboarding/OnboardingViewModelTest cannotFinishWithoutAddress, addressAloneIsEnoughAndOptionalFieldsAreOmitted, ageRules; F:rules/onboarding-batch.test.ts "allows address only", "denies an address without coordinates" | Pass (automated) |
| 02.4 | A student who signs in before entering a starting address is taken back to onboarding | A:session/SessionViewModelTest missingDocGoesToOnboarding, startingAddressGoesToSearch | Pass (automated) |
| 02.5 | Name and starting address can be edited but not removed; optional fields can be added, edited or removed at any time | A:profile/EditProfileViewModelTest blankNamesCannotBeSaved, removedOptionalFieldsBecomeClearsNeverEmptyValues, addingAndChangingOptionalFields, addressChangeWritesPrivateDetailsOnly; F:rules/profile-edit-batch.test.ts "denies removing firstName or lastName", "denies deleting the starting address", "allows removing every optional field..."; S:edit_profile_filled, edit_profile_validation_errors | Pass (automated) |
| 02.6 | The starting address never appears to any other user (RC-05) | F:rules/private-details.test.ts (owner only); F:rules/profiles-read.test.ts; F:functions/exportTrips.test.ts "never contains a starting address"; F:functions/decideRequestDay.test.ts "no address or email reaches a notification or a log"; F:functions/notifications.test.ts "never leaks private sentinels"; A:profile/ProfileViewModelTest stateNeverPrintsAddressOrEmail | Pass (automated) |
| 02.7 | Users can always view their own profile (RC-01) | F:rules/profiles-read.test.ts "the owner can read their own profile"; F:rules/rc01-matrix.test.ts "every row: ... a user always reads their own profile"; A:profile/ProfileViewModelTest loadsOwnProfileAndOptions; S:profile_all_fields, profile_minimal | Pass (automated) |

## US-03 – Host a Ride Series

| # | Pass/fail sentence | Evidence | Result |
|---|---|---|---|
| 03.1 | A series can be posted only with a pickup spot, start and end date, a flat cash price per round trip, a vehicle description, max riders, at least one weekday, and per weekday a departure time, campus drop-off point, campus pickup point and return departure time | F:validation/series.test.ts "required: non-object, missing fields", "weekdays: duplicates, invalid ids..."; F:functions/postSeries.test.ts "saves exactly the reviewed draft..."; A:series/SeriesFormTest emptyFormListsEveryRequiredField, completeFormPassesChecks, legsNeedATimeAndACampusPoint; S:create_series_errors | Pass (automated) |
| 03.2 | The pickup spot and stop addresses are chosen from address autocomplete (RC-13) | F:validation/series.test.ts "invalidAddress: pickup spot and stop shapes" (a free-text address without a place ID and coordinates is rejected); A:address/AddressSearchViewModelTest. Real Places suggestions need the real key. | Needs device check |
| 03.3 | Start and end date are saved as the first and last riding days in that range (ADR 0019) | F:validation/series.test.ts "validateSeriesInput: snapped dates (ADR 0019)" (incl. DST weeks); F:functions/postSeries.test.ts "saves the snapped dates the review stored..." | Pass (automated) |
| 03.4 | Campus drop-off and pickup points come from the university list and can differ by weekday and direction (RC-11) | F:validation/series.test.ts "unknownCampusPoint"; F:functions/routePreview.test.ts "orders waypoints per direction..."; F:rules/no-client-writes.test.ts "consented students cannot write campusPoints"; A:series/CreateSeriesViewModelTest unknownCampusPointIsRefused, campusPointsLoadAndFailureCanRetry | Pass (automated) |
| 03.5 | Each weekday and direction can have its own ordered stops, each with an address and minutes spent (0 to 120) | F:validation/series.test.ts "notInteger and outOfRange for ... stop minutes"; A:series/SeriesFormTest stopMinutesRangeAndStopCap; A:series/CreateSeriesViewModelTest stopCapIsTenPerDirectionAndIndependent; S:create_series_add_stop_sheet, review_one_stop | Pass (automated) |
| 03.6 | While entering the pickup spot and stops, the host sees a note recommending public places (RC-05) | S:create_series_empty (pickup note), S:create_series_add_stop_sheet (stop note). No assertion on the text itself. | Needs device check |
| 03.7 | Cannot post if a required field is missing or outside its allowed range (RC-30) | F:validation/series.test.ts "notInteger and outOfRange...", "tooLong: vehicle..."; A:series/SeriesFormTest priceRange, datesAndWeekdayRange, vehicleLimit; A:series/CreateSeriesViewModelTest limitsAreEnforcedWhileTyping, clientChecksBlockTheCall | Pass (automated) |
| 03.8 | Cannot post if the start date is in the past | F:validation/series.test.ts "startInPast and endBeforeStart", DST "today is 2026-03-08...", "uses Pacific, not UTC, for today"; F:functions/postSeries.test.ts "fails when the start date has passed since review" | Pass (automated) |
| 03.9 | Cannot post if the end date is before the start date | F:validation/series.test.ts "startInPast and endBeforeStart" | Pass (automated) |
| 03.10 | Cannot post if no date in the range falls on one of its weekdays | F:validation/series.test.ts "noDateOnWeekdays only when none of the chosen weekdays has a date"; F:functions/postSeries.test.ts "fails when no matching date is left" | Pass (automated) |
| 03.11 | Cannot post if on any weekday the departure from campus is earlier than the expected arrival at campus | F:validation/series.test.ts "validateCampusTimes" (3 tests); F:functions/routePreview.test.ts "a campus departure one minute early is a series-invalid error and writes no draft", "a campus departure equal to the arrival passes" | Pass (automated) |
| 03.12 | Cannot post if it would break the hosting limits (RC-31) | F:validation/series.test.ts "RC-31 hosting limits"; F:functions/postSeries.test.ts "rejects a 6th active series...", "two different drafts posted in parallel with 4 active: exactly one succeeds (RC-31)", "...shared ride date posted in parallel: exactly one succeeds (RC-32)" | Pass (automated) |
| 03.13 | Cannot post if it runs on a weekday the host is accepted on as a rider during overlapping dates (RC-32) | F:validation/series.test.ts "RC-32 at posting"; F:validation/conflicts.test.ts; F:functions/postSeries.test.ts "RC-32: an accepted rider entry seeded after review fails the post" | Pass (automated) |
| 03.14 | A posted series cannot be edited (RC-12) | F:rules/series.test.ts "series client writes are denied, host included" (6 tests); F:rules/no-client-writes.test.ts | Pass (automated) |
| 03.15 | Open seats are tracked separately for each weekday (RC-15) | F:functions/postSeries.test.ts "saves exactly the reviewed draft, with seats, search fields, schedule..."; F:shared/seats.test.ts | Pass (automated) |

## US-04 – Calculated Route and Times

| # | Pass/fail sentence | Evidence | Result |
|---|---|---|---|
| 04.1 | For each weekday and direction the series shows total miles, driving minutes and the expected time at each stop, the campus drop-off point and the pickup spot (RC-14, RC-18) | F:functions/routePreview.test.ts "orders waypoints per direction...", "computes expected times per hop with .5 rounding up and stop minutes"; A:series/ReviewFormatTest (all 8); A:series/ReviewViewModelTest loadsTheStoredDraftAndCampusNamesAndSelectsTheFirstDay; S:review_one_stop, review_no_stops | Pass (automated) |
| 04.2 | Each expected time equals the departure time plus the driving time of every earlier leg plus the minutes at every earlier stop, along the recommended route without live traffic | F:functions/routePreview.test.ts "computes expected times per hop...", "gives the same wall-clock times in the week the clocks go back (2026-11-01)", "buildRouteResult keeps values past midnight"; F:functions/routesClient.test.ts; A:series/ReviewFormatTest oneStopAddsItsMinutesAndLeaveTime, twoStopsKeepOrderAndTotals, milesTotalsEqualTheSumOfDisplayedHopMiles. The tests use a fake Routes client. | Pass (automated) |
| 04.3 | Distances and times from the real mapping service are plausible for real addresses (RC-14) | Tests never call Google. Needs the real Routes key (a person's step). | Needs device check |
| 04.4 | Distances and times are calculated when the host continues to review, before posting | F:functions/routePreview.test.ts "creates a draft, then an overwrite keeps createdAt and the same id"; A:series/CreateSeriesViewModelTest successSendsThePayloadOnceAndNavigatesWithTheDraftId, nextContinueOverwritesTheSameDraft | Pass (automated) |
| 04.5 | Posting saves exactly what was reviewed, including the snapped dates, and the values do not change afterwards (RC-12) | F:functions/postSeries.test.ts "saves exactly the reviewed draft...", "saves the snapped dates the review stored, and the hash still matches", "rejects a changed series with draft-changed and writes nothing", "hashSeriesInput on the stored input matches the draft hash"; F:rules/series.test.ts (no client write); A:series/ReviewViewModelTest postSendsTheStoredInputUnchangedAndExitsToHosting, draftChangedGoesBackToTheFormWithAMessage | Pass (automated) |
| 04.6 | If the series was reviewed on an earlier day and its start date has passed, posting fails and the host must fix the dates and review again | F:functions/postSeries.test.ts "fails when the start date has passed since review"; A:series/ReviewViewModelTest invalidSeriesStaysThenGoBackCarriesTheErrors | Pass (automated) |

## US-05 – View Hosted Series

| # | Pass/fail sentence | Evidence | Result |
|---|---|---|---|
| 05.1 | The host sees every series they host that is not cancelled and not past its end date, with the full schedule and, per weekday, the accepted riders and the open seats | A:hosting/HostingViewModelTest loadsCampusNamesAndShowsTheSeries, liveUpdatesReplaceTheList, openingSelectsTheFirstDayAndDaysSwitch; A:hosting/HostedSeriesParserTest; A:hosting/HostActionsTest ridersAreOrderedByAcceptanceThenNameAndShowTheirAcceptedDays, rostersAreListenedToPerAcceptedWeekdayAndNamesAreRead; F:rules/rosters.test.ts (host reads rosters); S:hosting_list, hosted_series_details, host_actions_riders | Pass (automated) |
| 05.2 | A cancelled series disappears from the host's list | A:hosting/HostingViewModelTest aSeriesThatDisappearsClosesItsDetails; F:functions/closeSeries.test.ts "one transaction: the full cancelled state". F:rules/series-list-queries.test.ts "the host's Hosting list returns only the active series, not the cancelled or the ended one". | Pass (automated) |
| 05.3 | Series whose end date has passed no longer appear (RC-17) | A:hosting/HostingViewModelTest pastEndDateIsHidden; A:hosting/HostingTextTest endedSeriesAreHiddenAndTodayStillShows, pacificDateAcrossTheFallBackDaylightSaving, pacificDateAcrossTheSpringForwardDaylightSaving; F:functions/endSeries.test.ts | Pass (automated) |

## US-06 – Cancel a Ride Series

| # | Pass/fail sentence | Evidence | Result |
|---|---|---|---|
| 06.1 | Cancelling requires confirmation | A:hosting/HostActionsTest cancelSeriesAsksFirstThenCallsAndGoesBack, cancelSeriesIsBusyAndIgnoresADoubleTap; S:host_cancel_series_sheet | Pass (automated) |
| 06.2 | A cancelled series disappears from search and from the host's and riders' lists (RC-17) | F:functions/closeSeries.test.ts "one transaction: the full cancelled state" (status cancelled, open weekdays emptied); F:functions/cancelSeries.test.ts "the host cancels..."; A:hosting/HostingViewModelTest aSeriesThatDisappearsClosesItsDetails; A:riding/RidingRulesTest listsOnlyActiveSeriesWithALiveDay. F:rules/series-list-queries.test.ts "search returns only the active series, not the cancelled or the ended one". | Pass (automated) |
| 06.3 | All of its remaining trips end and its pending weekdays become declined | F:functions/closeSeries.test.ts (full cancelled state: pending days declined, accepted days stay accepted); F:functions/cancelSeries.test.ts; F:shared/close-plan.test.ts; race tests F:functions/cancelSeries.race.test.ts (an accept racing a cancel, and a request racing a cancel; #49) | Pass (automated) |
| 06.4 | Every rider with a pending or accepted request gets one cancellation notification, not one per weekday; none to the host | F:functions/cancelSeries.test.ts "the host cancels: closed, one series_cancelled per rider (pending-only included), none to the host"; F:functions/closeSeries.test.ts "closing twice changes nothing the second time" | Pass (automated) |
| 06.5 | Trips that departed before the cancellation remain in the institution export (RC-23) | F:trips/count-trips.test.ts "cancelled mid-week: Monday counts, Wednesday and later do not", "cancelled exactly at the departure still counts that trip"; F:functions/exportTrips.test.ts "a cancelled series and a rider who left partway" | Pass (automated) |

## US-07 – View Incoming Requests

| # | Pass/fail sentence | Evidence | Result |
|---|---|---|---|
| 07.1 | For each series the host sees every request with at least one pending weekday, with the requester's name and the status of each requested weekday (pending, accepted, declined) | A:hosting/HostRequestRulesTest listsOnlyRequestsWithAPendingDayOldestFirst, statusValues, perSeriesCountsMixedDaysOnceAndSkipsDecided; A:hosting/HostRequestsViewModelTest seriesRequestsAreFilteredOrderedAndNamed, aNewRequestAppearsLive; F:rules/requests.test.ts (host can get and list); S:hosted_series_requests, host_actions_requests | Pass (automated) |
| 07.2 | The host sees the accepted riders for each weekday | A:hosting/HostActionsTest ridersAreOrderedByAcceptanceThenNameAndShowTheirAcceptedDays; F:rules/rosters.test.ts "the host can get any weekday roster"; F:functions/roster.test.ts; S:host_actions_riders | Pass (automated) |

## US-08 – Manage Requests

| # | Pass/fail sentence | Evidence | Result |
|---|---|---|---|
| 08.1 | The host accepts or declines each pending weekday separately; deciding one weekday does not change the others | F:functions/decideRequestDay.test.ts "takes one seat, keeps other weekdays...", "declines one weekday, keeps seats..."; F:shared/seats.test.ts planAccept, planDecline; A:hosting/HostActionsTest acceptCallsTheCallableOnceAndShowsProgressUntilItEnds, declineAsksFirstAndKeepingItCallsNothing; A:hosting/HostBulkTest acceptAllCallsEachPendingDayMondayFirstOnce; S:host_actions_decline_sheet, host_bulk_accept_sheet | Pass (automated) |
| 08.2 | A weekday can be accepted only if it has an open seat, trips left (RC-33) and no conflict with the rider's schedule (RC-32); accepting reduces open seats by one | F:functions/decideRequestDay.test.ts "a full weekday can't be accepted...", "is rejected for no trips left and for a conflict with an accepted weekday", "back-to-back ranges don't conflict"; F:shared/seats.test.ts "refuses a full weekday, then no trips left, then a conflict", "planAccept time boundaries" (DST); race tests F:functions/decideRequestDay.race.test.ts (7 tests: two accepts for the last seat give one success, roster cap, conflicting weekdays); F:functions/cancelSeries.race.test.ts (accept vs cancel, #49) | Pass (automated) |
| 08.3 | A request leaves the host's list once none of its weekdays are pending | A:hosting/HostRequestRulesTest listsOnlyRequestsWithAPendingDayOldestFirst; F:functions/decideRequestDay.test.ts "an accepted day keeps the request on the list after the rest are decided" | Pass (automated) |
| 08.4 | The host can remove a rider from any one accepted weekday at any time; one seat reopens on that weekday; the rider's other weekdays are unchanged | F:functions/exitSeat.test.ts removeRiderDay ("removes one weekday: reopens the seat...", "keeps access while another reason applies..."); F:functions/exitSeat.race.test.ts "remove vs leave on the same rider and day..."; A:hosting/HostActionsTest removeConfirmedCallsRemoveRiderDay; S:host_actions_remove_sheet | Pass (automated) |
| 08.5 | When a weekday reaches its maximum riders, it is declined automatically in every pending request that includes it | F:functions/decideRequestDay.test.ts "taking the last seat auto-declines that weekday in other pending requests only"; F:shared/seats.test.ts "taking the last seat drops the weekday from openWeekdays and auto-declines..." | Pass (automated) |

## US-09 – Search for Ride Series

| # | Pass/fail sentence | Evidence | Result |
|---|---|---|---|
| 09.1 | The rider selects one or more weekdays | A:search/SearchViewModelTest pickingDaysRunsOneSeriesQueryOneRequestsListAndNamesForShownHosts, unpickingEverythingGoesBackToThePrompt; A:search/SearchRulesTest picksAreMondayFirst; S:search_pick_days | Pass (automated) |
| 09.2 | Results include only series with an open seat and trips left (RC-33) on at least one selected weekday, and mark which selected weekdays are available | A:search/SearchRulesTest qualifiesOnlyWithAPickedDayThatIsOpenWithTripsLeft, aSeriesWhoseOnlyOpenDayHasNoTripsLeftIsExcluded, dayStateTable, tripsLeftComparesTheInstant, lastDepartureAcrossTheChangeStillCounts, chipsCoverTheSeriesDaysAndFirstOpenPickedDayLeads; A:search/ConflictRulesTest; S:search_results, search_conflicting_days | Pass (automated) |
| 09.3 | Results are ordered by straight-line distance from the rider's starting address to each pickup spot, nearest first, and each shows that distance (RC-19) | A:search/SearchRulesTest haversineKnownPairs, nearestFirst, distanceIsStraightLineFromTheRidersStartToThePickupSpot, roundsToOneDecimal, tiesBreakByStartDateThenId, withoutStartingCoordinatesThereIsNoRankingOrDistance; A:search/SearchViewModelTest noStartingAddressMeansNoDistances | Pass (automated) |
| 09.4 | Results never include the rider's own series or series already requested | A:search/SearchRulesTest ownAndAlreadyRequestedSeriesAreLeftOut; A:search/SearchViewModelTest excludesOwnAndRequested; A:search/ConflictRulesTest theStudentsOwnSeriesIsAlwaysHidden | Pass (automated) |
| 09.5 | Results never include cancelled series or series whose end date has passed | Ended: covered through trips left (A:search/SearchRulesTest aSeriesWhoseOnlyOpenDayHasNoTripsLeftIsExcluded) and F:functions/endSeries.test.ts. Cancelled and ended status: F:rules/series-list-queries.test.ts "search returns only the active series, not the cancelled or the ended one" runs the `FirebaseSearchBackend` query against the emulator. | Pass (automated) |
| 09.6 | The rider can open any result to see its full schedule and the host's profile | A:details/DetailsViewModelTest openShowsTheSeriesAndLoadsTheProfileAndLabels, unreadableProfileKeepsTheHintName; A:details/DetailsScreenTest; A:details/DetailsRulesTest hostFieldsShowOnlyFilledInFieldsInOrder; F:rules/profiles-read.test.ts "case 1: any student can read an active host's profile"; S:series_details | Pass (automated) |
| 09.7 | Search is fast and never calls a mapping service (RC-26, RC-28, not a US sentence but part of the search check) | No Maps call in `FirebaseSearchBackend` (Firestore only); 60 of 60 searches under 3 s, p95 1.42 s, after the #265 fix (owner's run 2026-12-11, [ADR 0020](adr/0020-performance-check.md) §4) | Pass (owner measured) |

## US-10 – Preference Match

| # | Pass/fail sentence | Evidence | Result |
|---|---|---|---|
| 10.1 | The rider can select any number of preferred interests and traits, and at most one major and one year (RC-20) | A:search/PreferencesViewModelTest oneMajorAndOneYearAtMostAndTheSameChoiceClears, preferencesAreStoredPerUidAndComeBack; A:search/PreferencesScreenTest; S:search_preferences_panel, search_preferences_major_typing | Pass (automated) |
| 10.2 | Each search result then shows a match percentage (RC-21) | A:search/MatchRulesTest everythingMatchingIs100, nothingMatchingIs0NotNull, yearCreditFallsByTheStep, partialYearCombinesWithTheOtherItems, roundsHalfUp; A:search/PreferencesViewModelTest matchPercentComesFromTheHostsProfileAndHidesWithoutPreferences; S:search_results_match, series_details_match_highlights | Pass (automated) |
| 10.3 | The percentage does not change the order of results | A:search/PreferencesViewModelTest orderIsIdenticalWithPreferencesOnAndOff, orderStaysByDistanceWhenTheNearestMatchesWorstAndTheFarthestBest | Pass (automated) |
| 10.4 | Clearing all preferences removes the percentage | A:search/MatchRulesTest noPreferencesMeansNoPercentageAtAll; A:search/PreferencesViewModelTest matchPercentComesFromTheHostsProfileAndHidesWithoutPreferences | Pass (automated) |

## US-11 – Request to Join

| # | Pass/fail sentence | Evidence | Result |
|---|---|---|---|
| 11.1 | The rider selects one or more of the series' weekdays and sends a request | A:details/DetailsViewModelTest onlyOpenDaysCanBePicked, selectAllPicksEveryRequestableDayAndSkipsTheRest, confirmNeedsADayAndSendSendsOnceInDayOrder, sendNeedsTheConfirmSheet; F:functions/sendRequest.test.ts "creates the request, pending entries, both profile grants and one host notification"; S:series_details_confirm, search_request_sent_banner | Pass (automated) |
| 11.2 | A request can be sent only if each selected weekday has an open seat and trips left (RC-33) | F:functions/sendRequest.test.ts "rejects the whole request when a weekday is full, and writes nothing", "trips left" (DST-end week, spring-forward week, no last departure); A:details/DetailsRulesTest dayStatesAreSeatsTimesTripsLeftOnRunningDaysOnly, tripsLeftAroundTheFallBackChange; S:series_details_day_errors | Pass (automated) |
| 11.3 | No selected weekday conflicts with a weekday the rider is already accepted on or hosts (RC-32) | F:functions/sendRequest.test.ts "conflicts (RC-32)" (4 tests); A:search/ConflictRulesTest | Pass (automated) |
| 11.4 | The series is not the rider's own | F:functions/sendRequest.test.ts "rejects a missing series, own series, a cancelled series..."; A:details/DetailsViewModelTest ownSeriesHasNoPickerAndReadsNoRequest | Pass (automated) |
| 11.5 | The rider has never requested this series before (RC-16) | F:functions/sendRequest.test.ts "rejects a second request, even with different weekdays", "parallel duplicate requests create exactly one request and one notification"; A:details/DetailsViewModelTest anAlreadyRequestedSeriesHasNoPicker; S:series_details_already_requested | Pass (automated) |
| 11.6 | A series that has already started can be requested; the rider rides each accepted weekday from its first trip that departs after the weekday is accepted | F:functions/sendRequest.test.ts "a series that already started can be requested"; F:trips/count-trips.test.ts "accepted after Monday's departure starts the next week", "accepted exactly at the departure does not count that trip" | Pass (automated) |

## US-12 – Leave Days or Cancel a Request

| # | Pass/fail sentence | Evidence | Result |
|---|---|---|---|
| 12.1 | Each action requires confirmation | A:riding/RidingViewModelTest leaveOneDayAsksThenCallsOnce, withdrawOneDay, keepItCallsNothing, aSecondTapWhileBusyDoesNothing; S:request_details_leave_sheet, request_details_leave_all_sheet, request_details_withdraw_all_sheet | Pass (automated) |
| 12.2 | Leaving an accepted weekday reopens one seat on that weekday and notifies the host; withdrawing a pending weekday removes it from the host's pending requests and notifies the host | F:functions/exitSeat.test.ts leaveRequest ("leaves an accepted weekday: reopens the seat, keeps acceptedAt, tells only the host", "withdraws a pending weekday: no seat change, host told..."); F:shared/seats.test.ts "planRemove, planLeave and withdraw"; F:functions/exitSeat.race.test.ts ("withdraw vs accept", "leave vs another rider's accept") | Pass (automated) |
| 12.3 | The rider's other weekdays are unchanged; leaving all weekdays ends the rider's participation | F:functions/exitSeat.test.ts "'all' with mixed days...", "'all-accepted' leaves only accepted days...", "'all-pending' withdraws only pending days..."; A:riding/RidingViewModelTest leaveAllIsOneAllAcceptedCallEvenWithPendingDays, withdrawAllIsOneAllPendingCallEvenWithAcceptedDays, returnsToTheListWhenNoLiveDayRemains, staysOpenWhileALiveDayRemains | Pass (automated) |
| 12.4 | The rider cannot rejoin a weekday they left and cannot request the series again (RC-16) | F:functions/exitSeat.test.ts "is final: a left or withdrawn day can't be left, withdrawn or accepted again", removeRiderDay "is final..."; F:functions/sendRequest.test.ts "rejects a second request..." | Pass (automated) |

## US-13 – View My Rides

| # | Pass/fail sentence | Evidence | Result |
|---|---|---|---|
| 13.1 | The rider sees every pending and accepted request on a series that is not cancelled and not past its end date | A:riding/RidingRulesTest listsOnlyActiveSeriesWithALiveDay, keepsTheGivenOrder; A:riding/RidingViewModelTest listsARequestOnceItsSeriesIsKnownActive, failureShowsFailedAndRetryRestarts; S:riding_list, riding_empty | Pass (automated) |
| 13.2 | Each shows the status of each requested weekday, the schedule and expected times for pending and accepted weekdays, the price, the pickup spot and the host's profile | A:riding/RidingRulesTest sixStatusesInPlainWords, summaryNamesEveryRequestedDayWithoutRawCodes, standingTellsMixedFromFullyAccepted; A:riding/RidingScreenTest; A:riding/RidingViewModelTest chipsChooseOnlyRequestedDays; S:request_details, request_details_pending_day, riding_list_partly_accepted | Pass (automated) |
| 13.3 | For each accepted weekday the rider can open the profiles of the other riders accepted on that weekday | A:riding/RidingViewModelTest rostersAreReadForAcceptedDaysOnly, profileOpensForAPersonOnTheDay; A:riding/RidingRulesTest peopleAreTheHostThenOtherRidersAndNeverTheRider; F:rules/rosters.test.ts "an accepted rider can get only their weekday" | Pass (automated) |
| 13.4 | Series whose end date has passed no longer appear | A:riding/RidingViewModelTest returnsToTheListWhenTheSeriesEnds; A:riding/RidingRulesTest endedIsNeverDecidedFromTheClock (the list follows the backend's close); F:functions/endSeries.test.ts | Pass (automated) |

## US-14 – View Profiles of People in My Series

| # | Pass/fail sentence | Evidence | Result |
|---|---|---|---|
| 14.1 | A host can open the profile of anyone with a pending or accepted request on their series | F:rules/profiles-read.test.ts "case 2: a host can read a requester's profile"; F:rules/rc01-matrix.test.ts "send a request..."; A:hosting/HostRequestsViewModelTest profileOpensWithLabelsAndCloses; S:requester_profile | Pass (automated) |
| 14.2 | A rider can open the profile of the host, and of other riders accepted on a weekday the rider is also accepted on | F:rules/profiles-read.test.ts "case 3", "case 4: co-riders accepted on the same weekday can read each other"; F:rules/rc01-matrix.test.ts "accept: same-weekday riders see each other, other weekdays do not..."; A:riding/RidingViewModelTest profileOpensForAPersonOnTheDay | Pass (automated) |
| 14.3 | No other profiles can be opened from these screens; access ends immediately when the reason stops (RC-01) | F:rules/profiles-read.test.ts "an unrelated student is denied...", "access ends immediately when the last reason is removed", "denies listing profiles..."; F:rules/rc01-matrix.test.ts ("decline", "auto-decline", "withdraw, leave and remove each deny", "cancel or end: ... lose access"); S:requester_profile_unavailable | Pass (automated) |

## US-15 – Ride Notifications

| # | Pass/fail sentence | Evidence | Result |
|---|---|---|---|
| 15.1 | A banner appears at the top of the screen and disappears automatically after a short time | A:notifications/NotificationsScreenTest bannerShowsTheServersTextOverTheScreenAndClosesAfterAFewSeconds, closeButtonDismissesAndTheNextOneShows, tappingTheBannerOpensTheNotificationsTab, noBannerWhileTheNotificationsTabIsOpen; A:notifications/NotificationsViewModelTest aNewNotificationShowsOnceAsABanner, severalAtOnceShowOneAtATimeNewestFirst; S:notification_banner | Pass (automated) |
| 15.2 | Banner reaches a user with the app open within 10 seconds (RC-27, not a US sentence but its performance target) | 60 of 60 notifications under 10 s, p95 2.19 s (owner's run 2026-12-11, [ADR 0020](adr/0020-performance-check.md) §4) | Pass (owner measured) |
| 15.3 | New request on one of the user's series (host) | F:functions/sendRequest.test.ts "creates the request, pending entries, both profile grants and one host notification"; F:functions/notifications.test.ts "renders exact text per event" | Pass (automated) |
| 15.4 | A weekday of the user's request is accepted, declined, or automatically declined because it filled up or because of a schedule conflict (rider); each weekday decision sends its own notification, even when the host decides several weekdays at once | F:functions/decideRequestDay.test.ts "takes one seat... tells only the rider", "taking the last seat auto-declines...", "auto-declines the rider's conflicting pending weekdays in other series, one notification each"; A:hosting/HostBulkTest acceptAllCallsEachPendingDayMondayFirstOnce, declineAllCallsDecline (one call per weekday) | Pass (automated) |
| 15.5 | The host removes the user from a weekday (rider) | F:functions/exitSeat.test.ts removeRiderDay "removes one weekday: ... tells only the rider" | Pass (automated) |
| 15.6 | A rider leaves one of their accepted weekdays (host) | F:functions/exitSeat.test.ts "leaves an accepted weekday: ... tells only the host" | Pass (automated) |
| 15.7 | A rider withdraws a pending weekday from their request (host) | F:functions/exitSeat.test.ts "withdraws a pending weekday: no seat change, host told...", "'all' with only pending days sends one request_withdrawn" | Pass (automated) |
| 15.8 | A series the user has a pending or accepted request on is cancelled (rider) | F:functions/cancelSeries.test.ts "the host cancels: ... one series_cancelled per rider (pending-only included)" | Pass (automated) |
| 15.9 | A series the user hosts, or has a pending or accepted request on, reaches its end date (host and riders) | F:functions/endSeries.test.ts "running twice sends exactly one series_ended each, pending-only riders included", "closes a series that ended yesterday..." at 12:05 AM Pacific in both DST weeks; F:functions/closeSeries.test.ts "one transaction: end tells riders and the host once" | Pass (automated) |
| 15.10 | When a series is cancelled or ends, pending weekdays become declined without separate decline notifications | F:functions/closeSeries.test.ts (pending days declined, one notice per person); F:functions/endSeries.test.ts "ends a series entered Mon-Fri but saved Tue-Thu..." | Pass (automated) |
| 15.11 | Notification text uses plain terms and never includes starting addresses or emails (RC-05, RC-29) | F:functions/notifications.test.ts "never leaks private sentinels", `describe("notifications module source")` "never mentions private details, starting addresses or email" | Pass (automated) |

## US-16 – Notification History

| # | Pass/fail sentence | Evidence | Result |
|---|---|---|---|
| 16.1 | Users can open a scrollable list of past notifications, newest first | F:rules/notifications.test.ts "recipient can list newest first (orderBy createdAt)"; A:notifications/NotificationRulesTest newestFirstPutsMissingTimesLast; A:notifications/NotificationsScreenTest historyShowsTitleTimeBodyAndSeriesLineWithNewTagsOnUnreadOnly, emptyState; S:notifications_history, notifications_empty. Scrolling with a long list is not measured. | Pass (automated) |
| 16.2 | Each includes the event type, the related series and a timestamp | A:data/NotificationParserTest fullRecord; A:notifications/NotificationsScreenTest historyShowsTitleTimeBodyAndSeriesLine...; A:notifications/NotificationRulesTest sameDayYesterdayAndOlder, twelveHourClockEdges, daylightSavingEndsOnNov1; F:functions/notifications.test.ts "writes text, server createdAt, read=false..." | Pass (automated) |
| 16.3 | Unread notifications are clearly marked, and the app shows when any are unread | A:notifications/NotificationsScreenTest badgeShowsTheCountAndSaysItAloud, badgeIsHiddenAtZeroAndCapsAtNinePlus; A:notifications/NotificationsViewModelTest openingTheTabClearsTheBadgeAtOnceAndKeepsNewTagsForTheVisit, markReadSendsOnlyUnreadIdsOnceAndNothingWhenAllRead; F:rules/notifications.test.ts "recipient can flip read false -> true", denies other changes; S:notifications_badge, shell_nav_badges | Pass (automated) |

## US-17 – Export Carpool Data

| # | Pass/fail sentence | Evidence | Result |
|---|---|---|---|
| 17.1 | Staff choose a start date and an end date no later than today (university time zone, RC-18) | A:export/ExportViewModelTest defaultsAreFirstOfMonthToTodayWithAccountEmail, defaultsUsePacificDateWhenUtcIsAlreadyTomorrow, defaultsInTheDaylightSavingStartWeek; A:export/ExportRulesTest datesAfterTodayAreNotSelectable; S:staff_export | Pass (automated) |
| 17.2 | A range with a start after its end, or an end after today, is rejected | F:functions/exportTrips.test.ts "refuses an end date after today (Pacific), accepts today", "uses the Pacific date for today, not UTC", "refuses a start after the end", "refuses malformed or impossible dates..."; A:export/ExportViewModelTest fromAfterToShowsErrorAndDoesNotCallTheBackend; S:staff_export_range_error | Pass (automated) |
| 17.3 | The export is a CSV file that opens in Excel | F:functions/exportTrips.test.ts (BOM and CRLF checked in the parser helper); A:export/AndroidExportFilesTest writesTheCsvExactlyAsGivenWithOneBomAndCrlf; F:functions/exportTrips.test.ts "csvField ... defuses formulas". Opening it in Excel is manual. | Needs device check |
| 17.4 | One row per student, series and calendar week (Monday to Sunday) in the range with at least one scheduled round trip | F:functions/exportTrips.test.ts "golden CSV, byte for byte", "a range that starts mid-week counts only trips inside the range", "summary equals the CSV rows"; F:trips/count-trips.test.ts "countSeriesTrips: week boundaries" | Pass (automated) |
| 17.5 | Each row has the student's name and email, host or rider, the host's name, the pickup spot, the dates of scheduled round trips, the number of round trips, and estimated miles labelled passenger miles (rider) or vehicle miles (host) | F:functions/exportTrips.test.ts "golden CSV, byte for byte"; F:trips/count-trips.test.ts "is sorted by date, riderIds sorted, roundTripMeters is both legs..." | Pass (automated) |
| 17.6 | A host's trip counts only if at least one accepted rider is scheduled on it | F:trips/count-trips.test.ts "lists a date with one counted rider and omits a date where every rider fails"; F:functions/exportTrips.test.ts "a host with riders on only some days lists only those dates" | Pass (automated) |
| 17.7 | Trips count according to RC-23, including trips from cancelled and ended series that departed before the cancel or end | F:trips/count-trips.test.ts (acceptance, leave and remove, series cancel, end date, DST groups); F:functions/exportTrips.test.ts "a cancelled series and a rider who left partway", "DST: 02:30 on 2026-03-08 is 10:30Z", "DST: 01:30 on 2026-11-01 is the earlier 08:30Z" | Pass (automated) |
| 17.8 | The file states that it lists scheduled trips, not verified ones | F:functions/exportTrips.test.ts "an empty range gives the notice and header only", "golden CSV, byte for byte" | Pass (automated) |
| 17.9 | The file can be shared through Android's standard share menu | A:export/ExportViewModelTest shareSavesTheCsvAsReturnedAndAsksForTheShareSheet; A:export/AndroidExportFilesTest savingDeletesPreviousExportsAndReturnsAContentUri. The real share sheet is manual. | Needs device check |
| 17.10 | Only institution accounts can export | F:functions/exportTrips.test.ts "refuses a call with no sign-in", "refuses a student"; F:rules/institution-and-no-consent.test.ts | Pass (automated) |
