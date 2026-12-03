package io.github.ethanscottwalden.colpool.ui.export

import io.github.ethanscottwalden.colpool.R
import io.github.ethanscottwalden.colpool.data.export.ExportFailure
import io.github.ethanscottwalden.colpool.data.export.ExportOutcome
import java.time.LocalDate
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
class ExportViewModelTest {
    private val backend = FakeExportBackend()
    private val files = FakeExportFiles()

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm(iso: String = "2026-10-30T19:00:00Z") =
        ExportViewModel(backend, files, ExportTestData.clockAt(iso), io = Dispatchers.Main).also { it.start() }

    private val oct5 = LocalDate.of(2026, 10, 5)

    @Test fun startDeletesAnyLeftoverFile() {
        val before = files.clears
        vm()
        assertEquals(before + 1, files.clears)
    }

    @Test fun defaultsAreFirstOfMonthToTodayWithAccountEmail() {
        val s = vm().state.value
        assertEquals(LocalDate.of(2026, 10, 1), s.from)
        assertEquals(LocalDate.of(2026, 10, 30), s.to)
        assertEquals("staff.demo@calbaptist.edu", s.email)
    }

    @Test fun defaultsUsePacificDateWhenUtcIsAlreadyTomorrow() {
        // 03:00 UTC on Nov 2 is 8 pm on Nov 1 in Pacific (the day daylight saving time ends).
        val s = vm("2026-11-02T03:00:00Z").state.value
        assertEquals(LocalDate.of(2026, 11, 1), s.from)
        assertEquals(LocalDate.of(2026, 11, 1), s.to)
        // 03:00 UTC on Dec 1 is still Nov 30 in Pacific: the month is November.
        val e = vm("2026-12-01T03:00:00Z").state.value
        assertEquals(LocalDate.of(2026, 11, 1), e.from)
        assertEquals(LocalDate.of(2026, 11, 30), e.to)
    }

    @Test fun defaultsInTheDaylightSavingStartWeek() {
        // 2026-03-08 is the spring-forward day. 07:30 UTC on Mar 8 is 11:30 pm on Mar 7 (PST); 02:30 UTC on Mar 9 is 7:30 pm on Mar 8 (PDT).
        val before = vm("2026-03-08T07:30:00Z").state.value
        assertEquals(LocalDate.of(2026, 3, 1), before.from)
        assertEquals(LocalDate.of(2026, 3, 7), before.to)
        val after = vm("2026-03-09T02:30:00Z").state.value
        assertEquals(LocalDate.of(2026, 3, 8), after.to)
        assertEquals(LocalDate.of(2026, 3, 8), vm("2026-03-09T02:30:00Z").today())
    }

    @Test fun fromAfterToShowsErrorAndDoesNotCallTheBackend() {
        val vm = vm()
        vm.setFrom(LocalDate.of(2026, 10, 20)); vm.setTo(oct5)
        vm.generate()
        assertEquals(R.string.export_error_range, vm.state.value.errorText)
        assertTrue(backend.calls.isEmpty())
        assertFalse(vm.state.value.busy)
        assertNull(vm.state.value.result)
    }

    @Test fun generateCallsWithIsoDatesAndShowsTheResult() {
        val vm = vm()
        vm.setFrom(oct5)
        vm.generate()
        assertEquals(listOf("2026-10-05" to "2026-10-30"), backend.calls)
        val s = vm.state.value
        assertFalse(s.busy)
        assertEquals(oct5, s.result?.from)
        assertEquals(14, s.result?.file?.summary?.rows)
        assertNull(s.errorText)
    }

    @Test fun eachBackendFailureShowsItsMessageAndRetryWorks() {
        val expected = mapOf(
            ExportFailure.DateInvalid to R.string.export_error_date_invalid,
            ExportFailure.RangeStartAfterEnd to R.string.export_error_range,
            ExportFailure.RangeEndAfterToday to R.string.export_error_future,
            ExportFailure.InstitutionOnly to R.string.export_error_institution,
            ExportFailure.Network to R.string.export_error_network,
            ExportFailure.Unknown to R.string.export_error_unknown,
        )
        val vm = vm()
        for ((reason, text) in expected) {
            backend.outcome = ExportOutcome.Failed(reason)
            vm.generate()
            assertEquals(reason.name, text, vm.state.value.errorText)
            assertFalse(vm.state.value.busy)
            assertNull(vm.state.value.result)
        }
        // Retry after a failure succeeds and clears the message.
        backend.outcome = ExportOutcome.Success(ExportTestData.file())
        vm.generate()
        assertNull(vm.state.value.errorText)
        assertNotNull(vm.state.value.result)
        assertEquals(expected.size + 1, backend.calls.size)
    }

    @Test fun aThrownBackendErrorIsAnUnknownFailure() {
        val vm = ExportViewModel(object : io.github.ethanscottwalden.colpool.data.export.ExportBackend {
            override suspend fun export(from: String, to: String): ExportOutcome = throw IllegalStateException("boom")
            override fun accountEmail(): String? = null
        }, files, ExportTestData.NOON, io = Dispatchers.Main)
        vm.generate()
        assertEquals(R.string.export_error_unknown, vm.state.value.errorText)
        assertFalse(vm.state.value.busy)
    }

    @Test fun secondTapWhileLoadingDoesNothing() = runTest {
        val gate = CompletableDeferred<Unit>()
        backend.gate = gate
        val vm = vm()
        vm.generate()
        assertTrue(vm.state.value.busy)
        vm.generate()
        assertEquals(1, backend.calls.size)
        gate.complete(Unit)
        assertFalse(vm.state.value.busy)
        assertNotNull(vm.state.value.result)
    }

    @Test fun datesCantChangeWhileLoading() {
        val gate = CompletableDeferred<Unit>()
        backend.gate = gate
        val vm = vm()
        vm.generate()
        vm.setFrom(oct5)
        assertEquals(LocalDate.of(2026, 10, 1), vm.state.value.from)
        gate.complete(Unit)
    }

    @Test fun changingEitherDateClearsTheResultAndError() {
        val vm = vm()
        vm.generate()
        assertNotNull(vm.state.value.result)
        vm.setFrom(oct5)
        assertNull(vm.state.value.result)
        vm.generate()
        vm.setTo(LocalDate.of(2026, 10, 29))
        assertNull(vm.state.value.result)
        backend.outcome = ExportOutcome.Failed(ExportFailure.Network)
        vm.generate()
        assertNotNull(vm.state.value.errorText)
        vm.setTo(LocalDate.of(2026, 10, 28))
        assertNull(vm.state.value.errorText)
    }

    @Test fun shareSavesTheCsvAsReturnedAndAsksForTheShareSheet() {
        val vm = vm()
        vm.generate()
        vm.share()
        assertEquals(listOf("colpool_export_2026-10-05_2026-10-30.csv" to "﻿\"notice\"\r\n"), files.saved)
        assertEquals("content://test.exports/exports/colpool_export_2026-10-05_2026-10-30.csv", vm.state.value.shareUri)
        assertFalse(vm.state.value.busy)
        vm.shareHandled()
        assertNull(vm.state.value.shareUri)
        assertNotNull(vm.state.value.result)
    }

    @Test fun shareWithoutAResultDoesNothing() {
        val vm = vm()
        vm.share()
        assertTrue(files.saved.isEmpty())
    }

    @Test fun shareFailureShowsAMessage() {
        files.failSave = true
        val vm = vm()
        vm.generate()
        vm.share()
        assertEquals(R.string.export_error_share, vm.state.value.errorText)
        assertNull(vm.state.value.shareUri)
        assertNotNull(vm.state.value.result)
    }

    @Test fun resetClearsFilesAndStateAndDropsALateAnswer() {
        val gate = CompletableDeferred<Unit>()
        backend.gate = gate
        val vm = vm()
        val clearsBefore = files.clears
        vm.generate()
        vm.reset()
        assertEquals(clearsBefore + 1, files.clears)
        assertNull(vm.state.value.email)
        assertFalse(vm.state.value.busy)
        gate.complete(Unit)
        assertNull(vm.state.value.result)
    }

    @Test fun stateToStringHidesTheCsv() {
        val vm = vm()
        vm.generate()
        assertFalse(vm.state.value.toString().contains("notice"))
        assertFalse(vm.state.value.toString().contains("calbaptist"))
        assertFalse(vm.state.value.result!!.file.toString().contains("notice"))
    }
}
