package io.github.ethanscottwalden.colpool.ui.hosting

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.ethanscottwalden.colpool.R
import io.github.ethanscottwalden.colpool.data.requests.HostActionResult
import io.github.ethanscottwalden.colpool.data.requests.RequestsUpdate
import io.github.ethanscottwalden.colpool.ui.hosting.HostRequestsTestData.request
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Rules and view-model behavior of the host's accept, decline and remove actions (#43). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class HostActionsTest {
    private val res get() = ApplicationProvider.getApplicationContext<Application>().resources
    private val backend = FakeHostRequestsBackend()

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    // ---- status mapping: no raw code reaches the UI ----

    @Test fun everyStatusHasPlainWordingOrIsHidden() {
        val r = request("a", riderId = "maya", days = arrayOf("mon" to "pending", "tue" to "accepted", "wed" to "withdrawn", "thu" to "removed", "fri" to "totally-new"))
        assertEquals("Mon · pending, Tue · accepted, Wed · withdrawn, Thu · removed", HostRequestRules.rowDays(res, r))
        val odd = request("b", riderId = "x", days = arrayOf("tue" to "pending", "wed" to "left", "thu" to "weird_code_7"))
        assertFalse(HostRequestRules.rowDays(res, odd).contains("weird"))
        assertEquals(listOf(SeriesWeekday.Tue), HostRequestRules.pendingDays(odd))
    }

    // ---- Full ----

    @Test fun fullMeansNoSeatOpen() {
        assertTrue(HostActionRules.isFull(0))
        assertTrue(HostActionRules.isFull(null))
        assertFalse(HostActionRules.isFull(1))
    }

    // ---- error mapping ----

    @Test fun errorReasonsMapToTheApprovedText() {
        fun text(reason: String?) = res.getString(HostActionRules.errorText(reason))
        assertEquals("That day is full.", text("full"))
        assertEquals("This rider already has a trip that day.", text("conflict"))
        assertEquals("That day has no trips left.", text("no-trips-left"))
        assertEquals("That day was already decided.", text("day-not-pending"))
        assertEquals("This series is no longer active.", text("series-not-active"))
        for (other in listOf(null, "not-found", "internal", "day-not-requested", "")) assertEquals("Couldn’t do that. Try again.", text(other))
    }

    // ---- riders: order and "Rides" ----

    @Test fun ridersAreOrderedByAcceptanceThenNameAndShowTheirAcceptedDays() {
        val reqs = listOf(
            HostRequestsTestData.request("a", riderId = "priya", created = 2_000, days = arrayOf("tue" to "accepted", "thu" to "accepted")),
            HostRequestsTestData.request("b", riderId = "grace", created = 1_000, days = arrayOf("tue" to "accepted")),
            HostRequestsTestData.request("c", riderId = "ann", created = 2_000, days = arrayOf("tue" to "accepted", "fri" to "removed")),
            HostRequestsTestData.request("d", riderId = "zed", created = 2_000, days = arrayOf("tue" to "accepted")),
        )
        val names = mapOf("priya" to HostRequestsTestData.PRIYA, "grace" to HostRequestsTestData.GRACE, "ann" to io.github.ethanscottwalden.colpool.data.requests.HostProfile("Ann", "Lee"), "zed" to null)
        val riders = HostActionRules.riders("tue", listOf("zed", "priya", "ann", "grace", "ghost"), reqs, names)
        // grace first (earliest); then the 2_000 group by name ("?" for the unreadable zed sorts first, then ann, priya); a roster id with no request is last.
        assertEquals(listOf("grace", "zed", "ann", "priya", "ghost"), riders.map { it.riderId })
        assertEquals("Rides Tue, Thu", HostActionRules.ridesText(res, riders.first { it.riderId == "priya" }.ridesDays))
        assertEquals("Rides Tue", HostActionRules.ridesText(res, riders.first { it.riderId == "ann" }.ridesDays))
        assertEquals("Rides Tue", HostActionRules.ridesText(res, riders.first { it.riderId == "ghost" }.ridesDays))
    }

    // ---- view model ----

    @Test fun acceptCallsTheCallableOnceAndShowsProgressUntilItEnds() = runTest {
        val vm = HostRequestsViewModel(backend)
        val gate = CompletableDeferred<Unit>().also { backend.actionGate = it }
        vm.accept("s1_maya", SeriesWeekday.Tue)
        assertTrue(vm.state.value.busy)
        vm.accept("s1_maya", SeriesWeekday.Tue)
        vm.askDecline("s1_jordan", "jordan", SeriesWeekday.Tue)
        assertNull(vm.state.value.confirm)
        gate.complete(Unit)
        assertFalse(vm.state.value.busy)
        assertEquals(listOf("decide:s1_maya:tue:accept"), backend.calls)
        assertNull(vm.state.value.errorText)
    }

    @Test fun declineAsksFirstAndKeepingItCallsNothing() = runTest {
        val vm = HostRequestsViewModel(backend)
        vm.askDecline("s1_maya", "maya", SeriesWeekday.Thu)
        assertEquals(HostConfirm.Decline("s1_maya", "maya", SeriesWeekday.Thu), vm.state.value.confirm)
        vm.dismissConfirm()
        assertNull(vm.state.value.confirm)
        assertTrue(backend.calls.isEmpty())
        vm.askDecline("s1_maya", "maya", SeriesWeekday.Thu)
        vm.confirm()
        assertEquals(listOf("decide:s1_maya:thu:decline"), backend.calls)
        assertNull(vm.state.value.confirm)
    }

    @Test fun removeConfirmedCallsRemoveRiderDay() = runTest {
        val vm = HostRequestsViewModel(backend)
        vm.askRemove("s1_grace", "grace", SeriesWeekday.Tue)
        vm.confirm()
        assertEquals(listOf("remove:s1_grace:tue"), backend.calls)
    }

    @Test fun cancelSeriesAsksFirstThenCallsAndGoesBack() = runTest {
        val vm = HostRequestsViewModel(backend)
        var back = 0
        vm.askCancelSeries("s1")
        assertEquals("s1", vm.state.value.confirmCancel)
        vm.dismissConfirm()
        assertNull(vm.state.value.confirmCancel)
        assertTrue(backend.calls.isEmpty())
        vm.askCancelSeries("s1")
        vm.confirmCancelSeries { back++ }
        assertEquals(listOf("cancel:s1"), backend.calls)
        assertEquals(1, back)
        assertNull(vm.state.value.confirmCancel)
        assertNull(vm.state.value.errorText)
        assertFalse(vm.state.value.busy)
    }

    @Test fun cancelSeriesErrorsMapAndStayOnTheScreen() = runTest {
        val vm = HostRequestsViewModel(backend)
        var back = 0
        backend.actionResult = HostActionResult.Failed("series-not-active")
        vm.askCancelSeries("s1")
        vm.confirmCancelSeries { back++ }
        assertEquals(R.string.host_error_not_active, vm.state.value.errorText)
        assertEquals("This series is no longer active.", res.getString(vm.state.value.errorText!!))
        backend.actionResult = HostActionResult.Failed(null)
        vm.askCancelSeries("s1")
        vm.confirmCancelSeries { back++ }
        assertEquals("Couldn’t do that. Try again.", res.getString(vm.state.value.errorText!!))
        assertEquals(0, back)
        assertNull(vm.state.value.confirmCancel)
    }

    @Test fun cancelSeriesIsBusyAndIgnoresADoubleTap() = runTest {
        val vm = HostRequestsViewModel(backend)
        val gate = CompletableDeferred<Unit>()
        backend.actionGate = gate
        vm.askCancelSeries("s1")
        vm.confirmCancelSeries {}
        assertTrue(vm.state.value.busy)
        vm.confirmCancelSeries {}
        vm.askCancelSeries("s2")
        assertEquals(listOf("cancel:s1"), backend.calls)
        assertEquals("s1", vm.state.value.confirmCancel)
        gate.complete(Unit)
        assertFalse(vm.state.value.busy)
        assertEquals(listOf("cancel:s1"), backend.calls)
    }

    @Test fun aRefusedActionShowsItsMessageAndCanBeDismissed() = runTest {
        val vm = HostRequestsViewModel(backend)
        backend.actionResult = HostActionResult.Failed("full")
        vm.accept("s1_maya", SeriesWeekday.Tue)
        assertEquals(R.string.host_error_full, vm.state.value.errorText)
        assertFalse(vm.state.value.busy)
        vm.dismissError()
        assertNull(vm.state.value.errorText)
        backend.actionResult = HostActionResult.Failed(null)
        vm.accept("s1_maya", SeriesWeekday.Tue)
        assertEquals(R.string.host_error_generic, vm.state.value.errorText)
    }

    @Test fun rostersAreListenedToPerAcceptedWeekdayAndNamesAreRead() = runTest {
        val vm = HostRequestsViewModel(backend)
        backend.profiles["grace"] = HostRequestsTestData.GRACE
        vm.openSeries("s1")
        backend.bySeries.emit(RequestsUpdate.Loaded(listOf(request("a", riderId = "grace", days = arrayOf("tue" to "accepted")))))
        backend.roster("tue").emit(listOf("grace"))
        assertEquals(listOf("grace"), vm.state.value.rosters["tue"])
        assertEquals("Grace", vm.state.value.names["grace"]?.firstName)
        assertEquals(1, vm.state.value.seriesRequests.size)
        backend.roster("tue").emit(emptyList())
        assertEquals(emptyList<String>(), vm.state.value.rosters["tue"])
        vm.closeSeries()
        assertTrue(vm.state.value.rosters.isEmpty())
    }
}

