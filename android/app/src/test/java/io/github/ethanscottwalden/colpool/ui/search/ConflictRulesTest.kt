package io.github.ethanscottwalden.colpool.ui.search

import io.github.ethanscottwalden.colpool.data.search.Commitment
import io.github.ethanscottwalden.colpool.data.search.FirebaseSearchBackend
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday.Fri
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday.Mon
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday.Thu
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday.Tue
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday.Wed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RC-32 conflicts and own-series filtering on Search (#202). Mirrors functions/src/shared/validation/conflicts.ts:
 * a weekday conflicts only when both share an actual ride date on it, today or later (Pacific), inside both ranges.
 * "Today" is Mon Nov 2, 2026 (the Monday after the fall-back change).
 */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [36], application = android.app.Application::class)
class ConflictRulesTest {
    private val now = SearchTestData.NOW
    private val today = "2026-11-02"

    // near(): mon, wed, fri from 2026-11-30 to 2027-01-28.
    private fun near() = SearchTestData.near()
    private fun c(vararg days: String, start: String = "2026-11-30", end: String = "2027-01-28") = Commitment(days.toSet(), start, end)

    @Test fun pacificTodayUsesThePacificDate() {
        // 06:30Z on Nov 2 is still Sunday Nov 1 in Pacific time (11:30 PM PST).
        assertEquals("2026-11-01", SearchRules.pacificToday(java.time.Instant.parse("2026-11-02T06:30:00Z")))
        assertEquals("2026-11-02", SearchRules.pacificToday(now))
    }

    @Test fun conflictsAreSharedWeekdaysInOverlappingRanges() {
        assertEquals(setOf(Mon, Fri), SearchRules.conflictDays(near(), listOf(c("mon", "tue", "fri")), today))
        assertTrue(SearchRules.conflictDays(near(), listOf(c("tue", "thu")), today).isEmpty())
        assertTrue(SearchRules.conflictDays(near(), emptyList(), today).isEmpty())
    }

    @Test fun conflictsUnionAcrossCommitments() {
        assertEquals(setOf(Mon, Wed), SearchRules.conflictDays(near(), listOf(c("mon"), c("wed")), today))
    }

    @Test fun rangesThatOverlapOnlyOnOtherWeekdaysDoNotConflict() {
        // Shared range is Tue Dec 1 only: no Monday date, so Monday does not conflict (ADR 0007).
        val s = SearchTestData.series("s", SearchTestData.doc("h", "P", 33.9, -117.3, listOf("mon", "tue"), start = "2026-12-01", end = "2026-12-08"))
        assertEquals(setOf(Tue), SearchRules.conflictDays(s, listOf(c("mon", "tue", start = "2026-11-25", end = "2026-12-01")), today))
        // A range ending the day before the series starts shares nothing.
        assertTrue(SearchRules.conflictDays(near(), listOf(c("mon", start = "2026-10-01", end = "2026-11-29")), today).isEmpty())
    }

    @Test fun onceSharedDatesArePastTheConflictStopsBlocking() {
        val s = SearchTestData.series("s", SearchTestData.doc("h", "P", 33.9, -117.3, listOf("mon"), start = "2026-10-01", end = "2026-12-31"))
        // Ends Sunday Nov 1, before today: nothing left to clash.
        assertTrue(SearchRules.conflictDays(s, listOf(c("mon", start = "2026-10-01", end = "2026-11-01")), today).isEmpty())
        // Ends Monday Nov 2, today: that ride date still counts.
        assertEquals(setOf(Mon), SearchRules.conflictDays(s, listOf(c("mon", start = "2026-10-01", end = "2026-11-02")), today))
        // Seen from Tuesday Nov 3, the same commitment no longer conflicts.
        assertTrue(SearchRules.conflictDays(s, listOf(c("mon", start = "2026-10-01", end = "2026-11-02")), "2026-11-03").isEmpty())
    }

    @Test fun theStudentsOwnSeriesIsAlwaysHidden() {
        val mine = SearchTestData.series("mine", SearchTestData.doc("me", "P", 33.9, -117.3, listOf("mon", "wed")))
        assertTrue(SearchRules.rank(listOf(mine), setOf(Mon), now, "me", emptySet(), null, emptyList()).isEmpty())
    }

    @Test fun aSeriesWhoseEveryDayConflictsIsHidden() {
        val all = listOf(c("mon", "wed", "fri"))
        assertTrue(SearchRules.rank(listOf(near()), setOf(Mon, Wed, Fri), now, "me", emptySet(), null, all).isEmpty())
        // Hidden even when the rider picked only one of its days.
        assertTrue(SearchRules.rank(listOf(near()), setOf(Mon), now, "me", emptySet(), null, all).isEmpty())
    }

    @Test fun aSeriesWithSomeConflictingDaysIsShownWithThoseDaysDisabled() {
        val r = SearchRules.rank(listOf(near()), setOf(Mon, Wed, Fri), now, "me", emptySet(), null, listOf(c("mon")))
        assertEquals(1, r.size)
        assertEquals(setOf(Mon), r[0].conflictDays)
        assertEquals(listOf(Mon to DayState.Conflict, Wed to DayState.Open, Fri to DayState.Open), r[0].days)
        assertEquals(Wed, r[0].firstOpen)
    }

    @Test fun aConflictingDayIsNotNeededWhenNotPickedAndNeverCountsAsOpen() {
        // Only Monday picked and it conflicts: nothing the rider needs can be requested, so it is not listed.
        assertTrue(SearchRules.rank(listOf(near()), setOf(Mon), now, "me", emptySet(), null, listOf(c("mon"))).isEmpty())
        // Monday and Wednesday picked: shown, Monday disabled.
        val r = SearchRules.rank(listOf(near()), setOf(Mon, Wed), now, "me", emptySet(), null, listOf(c("mon")))
        assertEquals(listOf(Mon to DayState.Conflict, Wed to DayState.Open, Fri to DayState.NotNeeded), r[0].days)
    }

    @Test fun noCommitmentsLeavesResultsUnchanged() {
        val with = SearchRules.rank(listOf(near()), setOf(Mon, Wed, Fri), now, "me", emptySet(), null, emptyList())
        val without = SearchRules.rank(listOf(near()), setOf(Mon, Wed, Fri), now, "me", emptySet(), null)
        assertEquals(with, without)
        assertTrue(with[0].conflictDays.isEmpty())
    }

    @Test fun conflictStateHasPlainWording() {
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>().resources
        assertEquals("conflict", SearchText.dayState(res, DayState.Conflict))
        assertEquals(setOf(Thu), SearchRules.conflictDays(SearchTestData.mid(), listOf(c("thu")), today))
    }

    @Test fun parseCommitmentTakesOnlyActiveSeriesAndTheGivenDays() {
        val doc = SearchTestData.doc("me", "P", 33.9, -117.3, listOf("mon", "wed", "fri"))
        assertEquals(Commitment(setOf("mon", "wed", "fri"), "2026-11-30", "2027-01-28"), FirebaseSearchBackend.parseCommitment(doc, null))
        assertEquals(Commitment(setOf("wed"), "2026-11-30", "2027-01-28"), FirebaseSearchBackend.parseCommitment(doc, setOf("wed", "tue")))
        assertNull(FirebaseSearchBackend.parseCommitment(doc, setOf("tue")))
        assertNull(FirebaseSearchBackend.parseCommitment(doc + ("status" to "cancelled"), null))
        assertNull(FirebaseSearchBackend.parseCommitment(null, null))
    }
}
