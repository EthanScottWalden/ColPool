package io.github.ethanscottwalden.colpool.ui.riding

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.ethanscottwalden.colpool.R
import io.github.ethanscottwalden.colpool.ui.hosting.DayStatus
import io.github.ethanscottwalden.colpool.ui.riding.RidingTestData.request
import io.github.ethanscottwalden.colpool.ui.riding.RidingTestData.series
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class RidingRulesTest {
    private val res = ApplicationProvider.getApplicationContext<Application>().resources

    @Test fun listsOnlyActiveSeriesWithALiveDay() {
        val reqs = listOf(
            request("a", 3, "mon" to "accepted"),
            request("b", 2, "mon" to "left", "tue" to "declined"),
            request("c", 1, "mon" to "pending"),
            request("d", 0, "mon" to "pending"),
            request("e", 0, "mon" to "pending"),
        )
        val map = mapOf("a" to series("a"), "b" to series("b"), "c" to series("c", active = false), "d" to null)
        assertEquals(listOf("a_me"), RidingRules.listed(reqs, map).map { it.request.id })
    }

    @Test fun keepsTheGivenOrder() {
        val reqs = listOf(request("a", 3, "mon" to "pending"), request("b", 2, "tue" to "accepted"))
        assertEquals(listOf("a_me", "b_me"), RidingRules.listed(reqs, mapOf("a" to series("a"), "b" to series("b"))).map { it.request.id })
    }

    @Test fun endedIsNeverDecidedFromTheClock() {
        // The series ended long ago by its dates, but the backend still says active: it is listed.
        val old = series("a")
        assertTrue(RidingRules.listed(listOf(request("a", 1, "mon" to "accepted")), mapOf("a" to old)).isNotEmpty())
    }

    @Test fun sixStatusesInPlainWords() {
        fun w(s: DayStatus) = RidingRules.label(res, s)
        assertEquals("Pending", w(DayStatus.Pending))
        assertEquals("Accepted", w(DayStatus.Accepted))
        assertEquals("Declined", w(DayStatus.Declined))
        assertEquals("You left", w(DayStatus.Left))
        assertEquals("Removed by host", w(DayStatus.Removed))
        assertEquals("Withdrawn", w(DayStatus.Withdrawn))
        assertEquals("", w(DayStatus.Unknown))
    }

    @Test fun summaryNamesEveryRequestedDayWithoutRawCodes() {
        val r = request("a", 1, "mon" to "accepted", "wed" to "accepted", "fri" to "declined", "tue" to "left", "thu" to "removed")
        assertEquals("Accepted: Mon, Wed · Declined: Fri · You left: Tue · Removed by host: Thu", RidingRules.summary(res, r))
        assertEquals("Mon, Wed", RidingRules.liveDaysText(res, r))
    }

    @Test fun bulkButtonsFollowTheLiveKinds() {
        val acc = request("a", 1, "mon" to "accepted", "tue" to "declined")
        val pen = request("a", 1, "mon" to "pending")
        val both = request("a", 1, "mon" to "accepted", "tue" to "pending")
        val ended = request("a", 1, "mon" to "left", "tue" to "withdrawn")
        assertTrue(RidingRules.showLeaveAll(acc)); assertFalse(RidingRules.showWithdrawAll(acc))
        assertFalse(RidingRules.showLeaveAll(pen)); assertTrue(RidingRules.showWithdrawAll(pen))
        assertTrue(RidingRules.showLeaveAll(both)); assertTrue(RidingRules.showWithdrawAll(both))
        assertFalse(RidingRules.showLeaveAll(ended)); assertFalse(RidingRules.showWithdrawAll(ended))
    }

    @Test fun standingTellsMixedFromFullyAccepted() {
        assertEquals(RideStanding.Accepted, RidingRules.standing(request("a", 1, "mon" to "accepted", "tue" to "accepted")))
        assertEquals(RideStanding.Accepted, RidingRules.standing(request("a", 1, "mon" to "accepted", "tue" to "declined", "wed" to "left")))
        assertEquals(RideStanding.Partly, RidingRules.standing(request("a", 1, "mon" to "accepted", "tue" to "pending")))
        assertEquals(RideStanding.Partly, RidingRules.standing(request("a", 1, "mon" to "accepted", "tue" to "pending", "wed" to "declined")))
        assertEquals(RideStanding.Pending, RidingRules.standing(request("a", 1, "mon" to "pending", "tue" to "declined")))
        assertEquals("Partly accepted", res.getString(RidingRules.standingText(RideStanding.Partly)))
        assertEquals("Accepted", res.getString(RidingRules.standingText(RideStanding.Accepted)))
        assertEquals("Some days accepted", res.getString(RidingRules.standingTitle(RideStanding.Partly)))
    }

    @Test fun peopleAreTheHostThenOtherRidersAndNeverTheRider() {
        assertEquals(listOf("host1", "maya", "jordan"), RidingRules.people("host1", "me", listOf("maya", "me", "jordan", "maya", "host1")))
        assertEquals(listOf("host1"), RidingRules.people("host1", "me", emptyList()))
    }

    @Test fun errorMapping() {
        assertEquals(R.string.host_error_not_active, RidingRules.errorText("series-not-active"))
        assertEquals(R.string.host_error_generic, RidingRules.errorText("day-not-live"))
        assertEquals(R.string.host_error_generic, RidingRules.errorText(null))
        assertEquals("This series is no longer active.", res.getString(R.string.host_error_not_active))
        assertEquals("Couldn’t do that. Try again.", res.getString(R.string.host_error_generic))
    }
}
