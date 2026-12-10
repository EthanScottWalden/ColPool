package io.github.ethanscottwalden.colpool.ui.series

import io.github.ethanscottwalden.colpool.data.series.RoutePreviewResult
import io.github.ethanscottwalden.colpool.data.series.SeriesError
import io.github.ethanscottwalden.colpool.ui.profile.OptionsStatus
import io.github.ethanscottwalden.colpool.ui.series.SeriesTestData.TODAY
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CreateSeriesViewModelTest {
    private val backend = FakeSeriesBackend()

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm() = CreateSeriesViewModel(backend) { TODAY }.also { it.loadCampusPoints() }

    /** A view model holding the complete sample form. */
    private fun filledVm(): CreateSeriesViewModel {
        val vm = vm()
        vm.setPickup(SeriesTestData.NORCO)
        vm.setStartDate("2026-11-30"); vm.setEndDate("2026-12-11")
        vm.setPrice("5"); vm.setRiders(2); vm.setVehicle("Blue 2017 Honda Fit")
        vm.toggleWeekday(SeriesWeekday.Mon)
        for (d in Direction.entries) {
            vm.setDepartTime(SeriesWeekday.Mon, d, if (d == Direction.ToCampus) 450 else 930)
            vm.setCampusPoint(SeriesWeekday.Mon, d, "yeager-center")
        }
        return vm
    }

    @Test fun campusPointsLoadAndFailureCanRetry() {
        backend.campusError = RuntimeException("offline")
        val vm = vm()
        assertEquals(OptionsStatus.Failed, vm.state.value.campusStatus)
        backend.campusError = null
        vm.loadCampusPoints()
        assertEquals(OptionsStatus.Loaded, vm.state.value.campusStatus)
        assertEquals(5, vm.state.value.campusPoints.size)
    }

    @Test fun weekdayToggleKeepsCardsAndActiveDay() {
        val vm = vm()
        vm.toggleWeekday(SeriesWeekday.Wed)
        vm.toggleWeekday(SeriesWeekday.Mon)
        assertEquals(SeriesWeekday.Mon, vm.state.value.activeDay)
        assertEquals(listOf(SeriesWeekday.Mon, SeriesWeekday.Wed), vm.state.value.orderedWeekdays)
        vm.selectDay(SeriesWeekday.Wed)
        vm.toggleWeekday(SeriesWeekday.Wed)
        assertEquals(SeriesWeekday.Mon, vm.state.value.activeDay)
        assertFalse(SeriesWeekday.Wed in vm.state.value.weekdays)
        vm.toggleWeekday(SeriesWeekday.Mon)
        assertNull(vm.state.value.activeDay)
    }

    @Test fun unselectingADayKeepsItsSetupAndReselectRestoresIt() {
        val vm = filledVm()
        val stop = SeriesTestData.stop()
        vm.addStop(SeriesWeekday.Mon, Direction.ToCampus, stop)
        val before = vm.state.value.day(SeriesWeekday.Mon)
        vm.toggleWeekday(SeriesWeekday.Mon)
        assertFalse(SeriesWeekday.Mon in vm.state.value.weekdays)
        assertEquals(before, vm.state.value.days[SeriesWeekday.Mon])
        // Hidden days can't be edited.
        vm.setDepartTime(SeriesWeekday.Mon, Direction.ToCampus, 600)
        assertEquals(before, vm.state.value.day(SeriesWeekday.Mon))
        vm.toggleWeekday(SeriesWeekday.Mon)
        assertEquals(SeriesWeekday.Mon, vm.state.value.activeDay)
        assertEquals(before, vm.state.value.day(SeriesWeekday.Mon))
        assertEquals(listOf(stop), vm.state.value.day(SeriesWeekday.Mon).toCampus.stops)
    }

    @Test fun onlySelectedDaysAreCheckedAndPosted() {
        val vm = filledVm()
        // Wednesday is set up but left incomplete, then unselected: it must not block or be sent.
        vm.toggleWeekday(SeriesWeekday.Wed)
        vm.setDepartTime(SeriesWeekday.Wed, Direction.ToCampus, 480)
        vm.toggleWeekday(SeriesWeekday.Wed)
        assertTrue(SeriesChecks.run(vm.state.value, TODAY).isEmpty())
        vm.submit()
        val sent = backend.calls.single()
        assertEquals(listOf("mon"), sent["weekdays"])
        assertEquals(setOf("mon"), (sent["days"] as Map<*, *>).keys)
        // Selecting it again brings its kept time back, and its missing fields block the post.
        vm.toggleWeekday(SeriesWeekday.Wed)
        assertEquals(480, vm.state.value.day(SeriesWeekday.Wed).toCampus.departMinutes)
        assertTrue(SeriesChecks.run(vm.state.value, TODAY).any { it.path == "days.wed.toCampus.campusPointId" })
    }

    @Test fun editStopChangesPlaceMinutesOrBothInOneStep() {
        val vm = filledVm()
        val mon = SeriesWeekday.Mon
        val d = Direction.ToCampus
        vm.addStop(mon, d, SeriesTestData.stop(SeriesTestData.STARBUCKS, 5))
        vm.addStop(mon, d, SeriesTestData.stop(SeriesTestData.GAS_STATION, 3))
        // Place only.
        vm.editStop(mon, d, 0, StopForm(SeriesTestData.GAS_STATION, 5))
        assertEquals(StopForm(SeriesTestData.GAS_STATION, 5), vm.state.value.day(mon).toCampus.stops[0])
        // Minutes only.
        vm.editStop(mon, d, 0, StopForm(SeriesTestData.GAS_STATION, 20))
        assertEquals(StopForm(SeriesTestData.GAS_STATION, 20), vm.state.value.day(mon).toCampus.stops[0])
        // Both.
        vm.editStop(mon, d, 0, StopForm(SeriesTestData.STARBUCKS, 45))
        assertEquals(StopForm(SeriesTestData.STARBUCKS, 45), vm.state.value.day(mon).toCampus.stops[0])
        // The other stop, the order and the count are untouched; out-of-range minutes clamp; a bad index changes nothing.
        assertEquals(StopForm(SeriesTestData.GAS_STATION, 3), vm.state.value.day(mon).toCampus.stops[1])
        vm.editStop(mon, d, 1, StopForm(SeriesTestData.STARBUCKS, 500))
        assertEquals(120, vm.state.value.day(mon).toCampus.stops[1].minutes)
        val before = vm.state.value.day(mon).toCampus.stops
        vm.editStop(mon, d, 7, StopForm(SeriesTestData.STARBUCKS, 1))
        assertEquals(before, vm.state.value.day(mon).toCampus.stops)
    }

    @Test fun editedStopsAreCopiedWithTheSchedule() {
        val vm = filledVm()
        vm.addStop(SeriesWeekday.Mon, Direction.ToCampus, SeriesTestData.stop())
        vm.editStop(SeriesWeekday.Mon, Direction.ToCampus, 0, StopForm(SeriesTestData.GAS_STATION, 11))
        assertEquals(listOf(StopForm(SeriesTestData.GAS_STATION, 11)), vm.state.value.day(SeriesWeekday.Mon).toCampus.stops)
    }

    @Test fun stopMinutesChangeAfterTheStopIsAdded() {
        val vm = filledVm()
        vm.addStop(SeriesWeekday.Mon, Direction.ToCampus, SeriesTestData.stop(minutes = 5))
        vm.addStop(SeriesWeekday.Mon, Direction.ToCampus, SeriesTestData.stop(SeriesTestData.GAS_STATION, minutes = 3))
        vm.setStopMinutes(SeriesWeekday.Mon, Direction.ToCampus, 1, 15)
        val stops = vm.state.value.day(SeriesWeekday.Mon).toCampus.stops
        assertEquals(listOf(5, 15), stops.map { it.minutes })
        assertEquals(SeriesTestData.GAS_STATION, stops[1].address)
        vm.setStopMinutes(SeriesWeekday.Mon, Direction.ToCampus, 0, 500)
        assertEquals(120, vm.state.value.day(SeriesWeekday.Mon).toCampus.stops[0].minutes)
        vm.setStopMinutes(SeriesWeekday.Mon, Direction.ToCampus, 9, 10)
        assertEquals(2, vm.state.value.day(SeriesWeekday.Mon).toCampus.stops.size)
    }

    @Test fun limitsAreEnforcedWhileTyping() {
        val vm = vm()
        vm.setRiders(9); assertEquals(6, vm.state.value.riders)
        vm.setRiders(0); assertEquals(1, vm.state.value.riders)
        vm.setPrice("1a2b3c4"); assertEquals("123", vm.state.value.price)
        vm.setVehicle("x".repeat(60)); vm.setVehicle("x".repeat(61))
        assertEquals(60, vm.state.value.vehicle.length)
    }

    @Test fun stopCapIsTenPerDirectionAndIndependent() {
        val vm = filledVm()
        repeat(12) { vm.addStop(SeriesWeekday.Mon, Direction.ToCampus, SeriesTestData.stop()) }
        assertEquals(10, vm.state.value.day(SeriesWeekday.Mon).toCampus.stops.size)
        vm.addStop(SeriesWeekday.Mon, Direction.FromCampus, SeriesTestData.stop())
        assertEquals(1, vm.state.value.day(SeriesWeekday.Mon).fromCampus.stops.size)
        vm.removeStop(SeriesWeekday.Mon, Direction.ToCampus, 0)
        assertEquals(9, vm.state.value.day(SeriesWeekday.Mon).toCampus.stops.size)
        vm.addStop(SeriesWeekday.Mon, Direction.ToCampus, SeriesTestData.stop(minutes = 500))
        assertEquals(120, vm.state.value.day(SeriesWeekday.Mon).toCampus.stops.last().minutes)
    }

    @Test fun unknownCampusPointIsRefused() {
        val vm = filledVm()
        vm.setCampusPoint(SeriesWeekday.Mon, Direction.ToCampus, "nowhere")
        assertEquals("yeager-center", vm.state.value.day(SeriesWeekday.Mon).toCampus.campusPointId)
    }

    @Test fun clientChecksBlockTheCall() {
        val vm = vm()
        vm.submit()
        assertTrue(backend.calls.isEmpty())
        assertTrue(vm.state.value.errors.any { it.code == "required" && it.path == "pickupSpot" })
        assertFalse(vm.state.value.submitting)
    }

    @Test fun fixingAFieldClearsItsError() {
        val vm = vm()
        vm.submit()
        vm.setPickup(SeriesTestData.NORCO)
        assertTrue(vm.state.value.errors.none { it.path == "pickupSpot" })
        assertTrue(vm.state.value.errors.any { it.path == "vehicle" })
    }

    @Test fun successSendsThePayloadOnceAndNavigatesWithTheDraftId() {
        val vm = filledVm()
        vm.submit()
        assertEquals(1, backend.calls.size)
        assertEquals(listOf("mon"), backend.calls.single()["weekdays"])
        assertEquals("draft1234567890123456", vm.state.value.reviewDraftId)
        assertFalse(vm.state.value.submitting)
        vm.consumeReview()
        assertNull(vm.state.value.reviewDraftId)
    }

    @Test fun backendErrorsAreShownAndJumpToTheDay() {
        val vm = filledVm()
        vm.toggleWeekday(SeriesWeekday.Wed)
        for (d in Direction.entries) { vm.setDepartTime(SeriesWeekday.Wed, d, 450); vm.setCampusPoint(SeriesWeekday.Wed, d, "yeager-center") }
        vm.selectDay(SeriesWeekday.Mon)
        val errors = listOf(SeriesError("hostingWeekdayOverlap", "days.wed", mapOf("weekday" to "wed")), SeriesError("hostingLimitReached", "", mapOf("limit" to 5)))
        backend.result = RoutePreviewResult.Invalid(errors)
        vm.submit()
        assertEquals(errors, vm.state.value.errors)
        assertEquals(SeriesWeekday.Wed, vm.state.value.activeDay)
        assertNull(vm.state.value.reviewDraftId)
        assertFalse(vm.state.value.submitting)
    }

    @Test fun busyAndFailedBecomeWholeFormErrors() {
        val vm = filledVm()
        backend.result = RoutePreviewResult.Unavailable
        vm.submit()
        assertEquals(listOf(SeriesError("unavailable", "")), vm.state.value.errors)
        backend.result = RoutePreviewResult.Failed
        vm.submit()
        assertEquals(listOf(SeriesError("internal", "")), vm.state.value.errors)
    }

    @Test fun nextContinueOverwritesTheSameDraft() {
        val vm = filledVm()
        vm.submit()
        vm.consumeReview()
        vm.submit()
        assertEquals(listOf(null, "draft1234567890123456"), backend.draftIdsSent)
    }

    @Test fun rejectedDraftIsForgottenAndRetriedOnceWithoutIt() {
        val vm = filledVm()
        vm.submit()
        backend.draftIdsSent.clear()
        backend.queue += RoutePreviewResult.DraftRejected
        backend.queue += RoutePreviewResult.Success("newdraft000000000000", "h")
        vm.submit()
        assertEquals(listOf("draft1234567890123456", null), backend.draftIdsSent)
        assertEquals("newdraft000000000000", vm.state.value.draftId)
        assertEquals("newdraft000000000000", vm.state.value.reviewDraftId)
        assertTrue(vm.state.value.errors.isEmpty())
    }

    @Test fun rejectedWithNoDraftIsAnError() {
        val vm = filledVm()
        backend.result = RoutePreviewResult.DraftRejected
        vm.submit()
        assertEquals(1, backend.calls.size)
        assertEquals(listOf(SeriesError("internal", "")), vm.state.value.errors)
    }

    @Test fun retryHappensOnlyOnce() {
        val vm = filledVm()
        vm.submit()
        backend.draftIdsSent.clear()
        backend.result = RoutePreviewResult.DraftRejected
        vm.submit()
        assertEquals(listOf("draft1234567890123456", null), backend.draftIdsSent)
        assertEquals(listOf(SeriesError("internal", "")), vm.state.value.errors)
        assertNull(vm.state.value.draftId)
    }

    @Test fun resetForgetsTheDraft() {
        val vm = filledVm()
        vm.submit()
        vm.reset()
        assertNull(vm.state.value.draftId)
    }

    @Test fun resetClearsTheForm() {
        val vm = filledVm()
        vm.reset()
        assertEquals(CreateSeriesUiState().copy(), vm.state.value)
    }

    // --- Copy a day's schedule (#200) ---

    private val mon = SeriesWeekday.Mon
    private val tue = SeriesWeekday.Tue
    private val wed = SeriesWeekday.Wed
    private val fri = SeriesWeekday.Fri

    /** Monday set up with two stops and distinct times; Wed and Fri driven but empty. */
    private fun copyVm(): CreateSeriesViewModel {
        val vm = filledVm()
        vm.addStop(mon, Direction.ToCampus, SeriesTestData.stop(SeriesTestData.STARBUCKS, 7))
        vm.addStop(mon, Direction.FromCampus, SeriesTestData.stop(SeriesTestData.GAS_STATION, 12))
        vm.toggleWeekday(wed)
        vm.toggleWeekday(fri)
        vm.selectDay(mon)
        return vm
    }

    @Test fun copyToEmptyDaysFillsThemAtOnce() {
        val vm = copyVm()
        assertTrue(vm.copyDay(mon, setOf(wed, fri)))
        val s = vm.state.value
        assertNull(s.pendingCopy)
        assertEquals(s.day(mon), s.day(wed))
        assertEquals(s.day(mon), s.day(fri))
        assertEquals(450, s.day(wed).toCampus.departMinutes)
        assertEquals("yeager-center", s.day(fri).fromCampus.campusPointId)
        assertEquals(7, s.day(wed).toCampus.stops.single().minutes)
        assertEquals(12, s.day(fri).fromCampus.stops.single().minutes)
    }

    @Test fun copyToASetUpDayAsksFirstAndChangesNothing() {
        val vm = copyVm()
        vm.setDepartTime(wed, Direction.ToCampus, 480)
        val before = vm.state.value.days
        assertFalse(vm.copyDay(mon, setOf(wed, fri)))
        val s = vm.state.value
        assertEquals(before, s.days)
        assertEquals(PendingCopy(mon, listOf(wed, fri), listOf(wed)), s.pendingCopy)
    }

    @Test fun confirmReplacesSetUpDaysAndFillsTheRest() {
        val vm = copyVm()
        vm.setDepartTime(wed, Direction.ToCampus, 480)
        vm.copyDay(mon, setOf(wed, fri))
        vm.confirmCopy()
        val s = vm.state.value
        assertNull(s.pendingCopy)
        assertEquals(s.day(mon), s.day(wed))
        assertEquals(s.day(mon), s.day(fri))
    }

    @Test fun cancelLeavesEveryDayAsItWas() {
        val vm = copyVm()
        vm.setDepartTime(wed, Direction.ToCampus, 480)
        val before = vm.state.value.days
        vm.copyDay(mon, setOf(wed, fri))
        vm.cancelCopy()
        assertNull(vm.state.value.pendingCopy)
        assertEquals(before, vm.state.value.days)
    }

    @Test fun confirmWithNothingPendingDoesNothing() {
        val vm = copyVm()
        val before = vm.state.value
        vm.confirmCopy()
        assertEquals(before, vm.state.value)
    }

    @Test fun copiedDaysAreEditedIndependently() {
        val vm = copyVm()
        vm.copyDay(mon, setOf(wed, fri))
        vm.setDepartTime(wed, Direction.ToCampus, 540)
        vm.removeStop(fri, Direction.ToCampus, 0)
        vm.setStopMinutes(wed, Direction.FromCampus, 0, 30)
        vm.addStop(mon, Direction.ToCampus, SeriesTestData.stop(SeriesTestData.GAS_STATION, 3))
        val s = vm.state.value
        assertEquals(450, s.day(mon).toCampus.departMinutes)
        assertEquals(450, s.day(fri).toCampus.departMinutes)
        assertEquals(540, s.day(wed).toCampus.departMinutes)
        assertEquals(1, s.day(wed).toCampus.stops.size)
        assertEquals(0, s.day(fri).toCampus.stops.size)
        assertEquals(2, s.day(mon).toCampus.stops.size)
        assertEquals(12, s.day(mon).fromCampus.stops.single().minutes)
        assertEquals(12, s.day(fri).fromCampus.stops.single().minutes)
        assertEquals(30, s.day(wed).fromCampus.stops.single().minutes)
    }

    @Test fun copyNeverTouchesAKeptDayThatIsTurnedOff() {
        val vm = copyVm()
        vm.setDepartTime(wed, Direction.ToCampus, 480)
        vm.toggleWeekday(wed) // off: kept, hidden (#192)
        val kept = vm.state.value.days.getValue(wed)
        assertTrue(vm.copyDay(mon, setOf(wed, fri))) // wed is ignored; fri is empty so no question
        val s = vm.state.value
        assertEquals(kept, s.days.getValue(wed))
        assertEquals(s.day(mon), s.day(fri))
        assertNull(s.pendingCopy)
    }

    @Test fun aKeptDayDoesNotTriggerTheOverwriteQuestion() {
        val vm = copyVm()
        vm.setDepartTime(wed, Direction.ToCampus, 480)
        vm.toggleWeekday(wed)
        assertTrue(vm.copyDay(mon, setOf(wed, fri)))
        assertNull(vm.state.value.pendingCopy)
    }

    @Test fun copiedDayStaysWhenTurnedOffAndOnAgain() {
        val vm = copyVm()
        vm.copyDay(mon, setOf(wed))
        vm.toggleWeekday(wed)
        vm.toggleWeekday(wed)
        assertEquals(vm.state.value.day(mon), vm.state.value.day(wed))
    }

    @Test fun copyIgnoresTheSourceDayAndDaysNotDriven() {
        val vm = copyVm()
        val before = vm.state.value.days
        assertFalse(vm.copyDay(mon, setOf(mon, tue)))
        assertEquals(before, vm.state.value.days)
        assertNull(vm.state.value.pendingCopy)
        assertFalse(vm.copyDay(tue, setOf(wed))) // source not driven
        assertEquals(before, vm.state.value.days)
    }

    @Test fun copyClearsErrorsOnReplacedDaysOnly() {
        val vm = copyVm()
        vm.showErrors(listOf(SeriesError("required", "days.wed.toCampus.departTime"), SeriesError("required", "days.mon.toCampus.departTime"), SeriesError("required", "vehicle")))
        vm.copyDay(mon, setOf(wed))
        assertEquals(listOf("days.mon.toCampus.departTime", "vehicle"), vm.state.value.errors.map { it.path })
    }

    @Test fun copiedScheduleSubmitsPerWeekday() {
        val vm = copyVm()
        vm.copyDay(mon, setOf(wed, fri))
        vm.submit()
        val sent = backend.calls.single().toString()
        assertTrue(sent.contains("wed") && sent.contains("fri") && sent.contains("mon"))
    }

    @Test fun copyLeavesANoteUntilTheHostMovesOn() {
        val vm = copyVm()
        assertNull(vm.state.value.copyNote)
        vm.copyDay(mon, setOf(wed, fri))
        assertEquals(CopyNote(mon, listOf(wed, fri)), vm.state.value.copyNote)
        vm.selectDay(wed)
        assertNull(vm.state.value.copyNote)
    }

    @Test fun noNoteWhileAskingOrAfterCancelButOneAfterConfirm() {
        val vm = copyVm()
        vm.setDepartTime(wed, Direction.ToCampus, 480)
        vm.copyDay(mon, setOf(wed, fri))
        assertNull(vm.state.value.copyNote)
        vm.cancelCopy()
        assertNull(vm.state.value.copyNote)
        vm.copyDay(mon, setOf(wed, fri))
        vm.confirmCopy()
        assertEquals(CopyNote(mon, listOf(wed, fri)), vm.state.value.copyNote)
    }
}
