package io.github.ethanscottwalden.colpool.ui.hosting

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.ethanscottwalden.colpool.data.requests.HostActionResult
import io.github.ethanscottwalden.colpool.data.requests.RequestsUpdate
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Accept all and decline all of one request's pending days (#201). Made-up riders only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class HostBulkTest {
    private val backend = FakeHostRequestsBackend().also { it.profiles["maya"] = HostRequestsTestData.MAYA }
    private val res get() = ApplicationProvider.getApplicationContext<Application>().resources

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    /** Maya asked for Wed, Mon and Fri (out of order on purpose), all pending, plus an accepted Tue. */
    private val maya = HostRequestsTestData.request("a", riderId = "maya", days = arrayOf("wed" to "pending", "mon" to "pending", "fri" to "pending", "tue" to "accepted"))
    private val one = HostRequestsTestData.request("b", riderId = "jordan", days = arrayOf("mon" to "pending", "tue" to "accepted"))

    private suspend fun open(vararg requests: io.github.ethanscottwalden.colpool.data.requests.IncomingRequest): HostRequestsViewModel {
        val vm = HostRequestsViewModel(backend)
        vm.openSeries("s1")
        backend.bySeries.emit(RequestsUpdate.Loaded(requests.toList()))
        return vm
    }

    @Test fun acceptAllCallsEachPendingDayMondayFirstOnce() = runTest {
        val vm = open(maya)
        vm.askBulk("s1_maya", true)
        assertEquals(listOf(SeriesWeekday.Mon, SeriesWeekday.Wed, SeriesWeekday.Fri), vm.state.value.bulkConfirm?.days)
        assertTrue(backend.calls.isEmpty())
        vm.confirmBulk()
        assertEquals(listOf("decide:s1_maya:mon:accept", "decide:s1_maya:wed:accept", "decide:s1_maya:fri:accept"), backend.calls)
        val s = vm.state.value
        assertFalse(s.busy)
        assertNull(s.bulkConfirm)
        assertTrue(HostBulkRules.allDone(s.bulkResult!!))
        assertEquals("Accepted Maya for Monday, Wednesday and Friday.", HostBulkRules.summary(res, "Maya", s.bulkResult!!))
    }

    @Test fun declineAllCallsDecline() = runTest {
        val vm = open(maya)
        vm.askBulk("s1_maya", false)
        vm.confirmBulk()
        assertEquals(listOf("decide:s1_maya:mon:decline", "decide:s1_maya:wed:decline", "decide:s1_maya:fri:decline"), backend.calls)
        assertEquals("Declined Maya for Monday, Wednesday and Friday.", HostBulkRules.summary(res, "Maya", vm.state.value.bulkResult!!))
    }

    @Test fun aRefusalMidSequenceDoesNotStopLaterDays() = runTest {
        val vm = open(maya)
        backend.dayResults["wed"] = HostActionResult.Failed("full")
        vm.askBulk("s1_maya", true)
        vm.confirmBulk()
        assertEquals(3, backend.calls.size)
        val r = vm.state.value.bulkResult!!
        assertEquals(listOf(DayOutcome.Done, DayOutcome.Refused("full"), DayOutcome.Done), r.outcomes.map { it.second })
        assertFalse(HostBulkRules.allDone(r))
        assertEquals("Accepted Maya for Monday and Friday. Wednesday is full, so it wasn’t accepted.", HostBulkRules.summary(res, "Maya", r))
    }

    @Test fun aNetworkFailureIsReportedAndTheRestGoThrough() = runTest {
        val vm = open(maya)
        backend.dayResults["mon"] = HostActionResult.Failed(null)
        vm.askBulk("s1_maya", true)
        vm.confirmBulk()
        assertEquals(3, backend.calls.size)
        assertEquals("Accepted Maya for Wednesday and Friday. Monday couldn’t be accepted. Try again.", HostBulkRules.summary(res, "Maya", vm.state.value.bulkResult!!))
    }

    @Test fun everyDayRefusedSaysSoWithoutRawCodes() = runTest {
        val vm = open(maya)
        backend.actionResult = HostActionResult.Failed("conflict")
        vm.askBulk("s1_maya", true)
        vm.confirmBulk()
        val text = HostBulkRules.summary(res, "Maya", vm.state.value.bulkResult!!)
        assertTrue(text, text.startsWith("No days were accepted for Maya. Monday clashes with another trip for this rider, so it wasn’t accepted."))
        assertFalse(text.contains("conflict"))
    }

    @Test fun aDayDecidedAfterTheSheetOpenedIsSkippedNotCalled() = runTest {
        val vm = open(maya)
        vm.askBulk("s1_maya", true)
        // Wednesday gets decided elsewhere while the sheet is open.
        backend.bySeries.emit(RequestsUpdate.Loaded(listOf(HostRequestsTestData.request("a", riderId = "maya", days = arrayOf("wed" to "declined", "mon" to "pending", "fri" to "pending", "tue" to "accepted")))))
        vm.confirmBulk()
        assertEquals(listOf("decide:s1_maya:mon:accept", "decide:s1_maya:fri:accept"), backend.calls)
        val r = vm.state.value.bulkResult!!
        assertEquals(DayOutcome.Skipped, r.outcomes.first { it.first == SeriesWeekday.Wed }.second)
        assertEquals("Accepted Maya for Monday and Friday. Wednesday was already decided, so it wasn’t accepted.", HostBulkRules.summary(res, "Maya", r))
    }

    @Test fun aDayDecidedDuringTheRunIsSkipped() = runTest {
        val vm = open(maya)
        // While Monday's call runs, a listener update shows Wednesday already accepted.
        val gate = CompletableDeferred<Unit>().also { backend.actionGate = it }
        vm.askBulk("s1_maya", true)
        vm.confirmBulk()
        assertEquals(listOf("decide:s1_maya:mon:accept"), backend.calls)
        backend.bySeries.emit(RequestsUpdate.Loaded(listOf(HostRequestsTestData.request("a", riderId = "maya", days = arrayOf("wed" to "accepted", "mon" to "pending", "fri" to "pending")))))
        gate.complete(Unit)
        assertEquals(listOf("decide:s1_maya:mon:accept", "decide:s1_maya:fri:accept"), backend.calls)
    }

    @Test fun backendSayingNotPendingCountsAsSkipped() = runTest {
        val vm = open(maya)
        backend.dayResults["fri"] = HostActionResult.Failed("day-not-pending")
        vm.askBulk("s1_maya", false)
        vm.confirmBulk()
        assertEquals(DayOutcome.Skipped, vm.state.value.bulkResult!!.outcomes.last().second)
    }

    @Test fun busyIsHeldForTheWholeSequenceAndEveryActionIsBlocked() = runTest {
        val vm = open(maya, one)
        val busyAtCall = mutableListOf<Boolean>()
        backend.onDecide = { busyAtCall += vm.state.value.busy }
        val gate = CompletableDeferred<Unit>().also { backend.actionGate = it }
        vm.askBulk("s1_maya", true)
        vm.confirmBulk()
        assertTrue(vm.state.value.busy)
        // Blocked while it runs: a second bulk, a per-day accept, a decline sheet.
        vm.confirmBulk()
        vm.accept("s1_maya", SeriesWeekday.Wed)
        vm.askBulk("s1_maya", false)
        vm.askDecline("s1_maya", "maya", SeriesWeekday.Wed)
        assertEquals(1, backend.calls.size)
        gate.complete(Unit)
        assertEquals(3, backend.calls.size)
        assertEquals(listOf(true, true, true), busyAtCall)
        assertFalse(vm.state.value.busy)
        assertNotNull(vm.state.value.bulkResult)
    }

    @Test fun oneDayRequestsHaveNoBulkAction() = runTest {
        val vm = open(one)
        vm.askBulk("s1_jordan", true)
        assertNull(vm.state.value.bulkConfirm)
        assertFalse(HostBulkRules.canBulk(one))
        assertTrue(HostBulkRules.canBulk(maya))
    }

    @Test fun dismissingTheSheetCallsNothing() = runTest {
        val vm = open(maya)
        vm.askBulk("s1_maya", true)
        vm.dismissConfirm()
        assertNull(vm.state.value.bulkConfirm)
        vm.confirmBulk()
        assertTrue(backend.calls.isEmpty())
    }

    @Test fun theResultCanBeDismissedAndClosingTheSeriesClearsIt() = runTest {
        val vm = open(maya)
        vm.askBulk("s1_maya", true)
        vm.confirmBulk()
        vm.dismissBulkResult()
        assertNull(vm.state.value.bulkResult)
        vm.askBulk("s1_maya", true)
        vm.confirmBulk()
        vm.closeSeries()
        assertNull(vm.state.value.bulkResult)
    }

    @Test fun dayListReadsNaturally() {
        assertEquals("Monday", HostBulkRules.dayList(res, listOf(SeriesWeekday.Mon)))
        assertEquals("Monday and Friday", HostBulkRules.dayList(res, listOf(SeriesWeekday.Mon, SeriesWeekday.Fri)))
        assertEquals(listOf(SeriesWeekday.Mon, SeriesWeekday.Fri), HostBulkRules.inOrder(listOf(SeriesWeekday.Fri, SeriesWeekday.Mon, SeriesWeekday.Fri)))
    }
}
