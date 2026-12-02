package io.github.ethanscottwalden.colpool.ui.riding

import io.github.ethanscottwalden.colpool.R
import io.github.ethanscottwalden.colpool.data.requests.HostActionResult
import io.github.ethanscottwalden.colpool.data.requests.RequestsUpdate
import io.github.ethanscottwalden.colpool.ui.riding.RidingTestData.request
import io.github.ethanscottwalden.colpool.ui.riding.RidingTestData.series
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

@OptIn(ExperimentalCoroutinesApi::class)
class RidingViewModelTest {
    private val backend = FakeRidingBackend()
    private val people = FakePeopleReader().also {
        it.profiles["host1"] = RidingTestData.PRIYA
        it.profiles["maya"] = RidingTestData.MAYA
    }

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm() = RidingViewModel(backend, people)

    /** Started, with one request (Mon accepted, Tue pending, Wed declined) on an active series. */
    private suspend fun loaded(vararg days: Pair<String, String> = arrayOf("mon" to "accepted", "tue" to "pending", "wed" to "declined")): RidingViewModel {
        val vm = vm()
        vm.start()
        backend.requests.emit(RequestsUpdate.Loaded(listOf(request("s1", 1_000, *days))))
        backend.series("s1").emit(series())
        return vm
    }

    @Test fun listsARequestOnceItsSeriesIsKnownActive() = runTest {
        val vm = vm()
        vm.start()
        backend.requests.emit(RequestsUpdate.Loaded(listOf(request("s1", 1_000, "mon" to "accepted"))))
        assertEquals(RidingLoad.Loaded, vm.state.value.load)
        assertTrue(vm.state.value.items.isEmpty())
        backend.series("s1").emit(series())
        assertEquals(listOf("s1_me"), vm.state.value.items.map { it.request.id })
        assertEquals("Priya", vm.state.value.names["host1"]?.firstName)
        backend.series("s1").emit(series(active = false))
        assertTrue(vm.state.value.items.isEmpty())
    }

    @Test fun failureShowsFailedAndRetryRestarts() = runTest {
        val vm = vm()
        vm.start()
        backend.requests.emit(RequestsUpdate.Failed)
        assertEquals(RidingLoad.Failed, vm.state.value.load)
        vm.retry()
        backend.requests.emit(RequestsUpdate.Loaded(emptyList()))
        assertEquals(RidingLoad.Loaded, vm.state.value.load)
    }

    @Test fun rostersAreReadForAcceptedDaysOnly() = runTest {
        val vm = loaded()
        vm.open("s1_me")
        assertEquals(listOf("mon"), people.observed)
        people.roster("mon").emit(listOf("maya", "me"))
        assertEquals(listOf("maya", "me"), vm.state.value.rosters["mon"])
        assertEquals("Maya", vm.state.value.names["maya"]?.firstName)
        vm.selectDay(SeriesWeekday.Tue)
        assertEquals(SeriesWeekday.Tue, vm.state.value.activeDay)
        assertEquals(listOf("mon"), people.observed)
    }

    @Test fun aDeniedRosterIsEmpty() = runTest {
        val vm = loaded()
        vm.open("s1_me")
        people.roster("mon").emit(null)
        assertEquals(emptyList<String>(), vm.state.value.rosters["mon"])
    }

    @Test fun chipsChooseOnlyRequestedDays() = runTest {
        val vm = loaded()
        vm.open("s1_me")
        assertEquals(SeriesWeekday.Mon, vm.state.value.activeDay)
        vm.selectDay(SeriesWeekday.Thu)
        assertEquals(SeriesWeekday.Mon, vm.state.value.activeDay)
        vm.selectDay(SeriesWeekday.Wed)
        assertEquals(SeriesWeekday.Wed, vm.state.value.activeDay)
    }

    @Test fun leaveOneDayAsksThenCallsOnce() = runTest {
        val vm = loaded()
        vm.open("s1_me")
        vm.askLeave(SeriesWeekday.Mon)
        assertEquals(RideConfirm.Leave(SeriesWeekday.Mon), vm.state.value.confirm)
        assertTrue(backend.calls.isEmpty())
        vm.confirm()
        assertEquals(listOf("leave:mon"), backend.calls)
        assertFalse(vm.state.value.busy)
        assertNull(vm.state.value.confirm)
        assertNull(vm.state.value.errorText)
    }

    @Test fun withdrawOneDay() = runTest {
        val vm = loaded()
        vm.open("s1_me")
        vm.askWithdraw(SeriesWeekday.Tue)
        vm.confirm()
        assertEquals(listOf("withdraw:tue"), backend.calls)
    }

    @Test fun keepItCallsNothing() = runTest {
        val vm = loaded()
        vm.open("s1_me")
        vm.askLeave(SeriesWeekday.Mon)
        vm.dismissConfirm()
        assertNull(vm.state.value.confirm)
        assertTrue(backend.calls.isEmpty())
    }

    @Test fun aSecondTapWhileBusyDoesNothing() = runTest {
        backend.gate = CompletableDeferred()
        val vm = loaded()
        vm.open("s1_me")
        vm.askLeave(SeriesWeekday.Mon)
        vm.confirm()
        assertTrue(vm.state.value.busy)
        vm.confirm()
        vm.askWithdraw(SeriesWeekday.Tue)
        assertEquals(RideConfirm.Leave(SeriesWeekday.Mon), vm.state.value.confirm)
        assertEquals(1, backend.calls.size)
        backend.gate!!.complete(Unit)
        assertFalse(vm.state.value.busy)
    }

    @Test fun leaveAllWithOnlyAcceptedDaysIsOneAllCall() = runTest {
        val vm = loaded("mon" to "accepted", "wed" to "accepted", "fri" to "declined")
        vm.open("s1_me")
        vm.askLeaveAll()
        vm.confirm()
        assertEquals(listOf("all"), backend.calls)
    }

    @Test fun withdrawAllWithOnlyPendingDaysIsOneAllCall() = runTest {
        val vm = loaded("mon" to "pending", "wed" to "pending")
        vm.open("s1_me")
        vm.askWithdrawAll()
        vm.confirm()
        assertEquals(listOf("all"), backend.calls)
    }

    @Test fun bulkWithBothKindsRunsSingleDayCallsOfItsOwnKindOnly() = runTest {
        val vm = loaded("mon" to "accepted", "wed" to "accepted", "tue" to "pending")
        vm.open("s1_me")
        vm.askLeaveAll()
        vm.confirm()
        assertEquals(listOf("leave:mon", "leave:wed"), backend.calls)
        backend.calls.clear()
        vm.askWithdrawAll()
        vm.confirm()
        assertEquals(listOf("withdraw:tue"), backend.calls)
    }

    @Test fun aSequenceStopsAtTheFirstRefusal() = runTest {
        val vm = loaded("mon" to "accepted", "wed" to "accepted", "tue" to "pending")
        backend.results[0] = HostActionResult.Failed("series-not-active")
        vm.open("s1_me")
        vm.askLeaveAll()
        vm.confirm()
        assertEquals(listOf("leave:mon"), backend.calls)
        assertEquals(R.string.host_error_not_active, vm.state.value.errorText)
        assertFalse(vm.state.value.busy)
        vm.dismissError()
        assertNull(vm.state.value.errorText)
    }

    @Test fun anUnexpectedFailureIsTheGenericMessage() = runTest {
        backend.result = HostActionResult.Failed(null)
        val vm = loaded()
        vm.open("s1_me")
        vm.askLeave(SeriesWeekday.Mon)
        vm.confirm()
        assertEquals(R.string.host_error_generic, vm.state.value.errorText)
    }

    @Test fun returnsToTheListWhenNoLiveDayRemains() = runTest {
        val vm = loaded("mon" to "accepted", "tue" to "declined")
        vm.open("s1_me")
        assertNotNull(vm.state.value.selected)
        backend.requests.emit(RequestsUpdate.Loaded(listOf(request("s1", 1_000, "mon" to "left", "tue" to "declined"))))
        assertNull(vm.state.value.openedId)
        assertTrue(vm.state.value.items.isEmpty())
    }

    @Test fun staysOpenWhileALiveDayRemains() = runTest {
        val vm = loaded("mon" to "accepted", "tue" to "pending")
        vm.open("s1_me")
        backend.requests.emit(RequestsUpdate.Loaded(listOf(request("s1", 1_000, "mon" to "left", "tue" to "pending"))))
        assertEquals("s1_me", vm.state.value.openedId)
    }

    @Test fun returnsToTheListWhenTheSeriesEnds() = runTest {
        val vm = loaded()
        vm.open("s1_me")
        backend.series("s1").emit(series(active = false))
        assertNull(vm.state.value.openedId)
    }

    @Test fun profileOpensForAPersonOnTheDay() = runTest {
        val vm = loaded()
        vm.open("s1_me")
        vm.openProfile("host1")
        assertEquals("Priya", vm.state.value.profile?.profile?.firstName)
        vm.closeProfile()
        assertNull(vm.state.value.profile)
    }

    @Test fun resetForgetsEverything() = runTest {
        val vm = loaded()
        vm.open("s1_me")
        vm.reset()
        assertEquals(RidingLoad.Loading, vm.state.value.load)
        assertTrue(vm.state.value.requests.isEmpty())
    }
}
