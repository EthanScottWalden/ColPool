package io.github.ethanscottwalden.colpool.ui.search

import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday.Mon
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday.Thu
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday.Tue
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday.Wed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    private val backend = FakeSearchBackend().apply {
        series = listOf(SearchTestData.far(), SearchTestData.mid(), SearchTestData.near(), SearchTestData.last())
        names = mapOf("hostA" to "Ava", "hostB" to "Riley", "hostC" to "Jamal", "hostD" to "Maya")
    }

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm() = SearchViewModel(backend, SearchTestData.CLOCK)

    @Test fun startsWithNothingPickedAndNoReads() {
        val vm = vm()
        assertEquals(SearchLoad.Idle, vm.state.value.load)
        assertTrue(backend.searches.isEmpty())
    }

    @Test fun pickingDaysRunsOneSeriesQueryOneRequestsListAndNamesForShownHosts() {
        val vm = vm()
        vm.toggle(Mon)
        assertEquals(listOf(listOf("mon")), backend.searches)
        assertEquals(1, backend.requestLists)
        assertEquals(SearchLoad.Loaded, vm.state.value.load)
        // Monday: near (open), last (open); mid is full on Monday so the query drops it; far has no Monday.
        assertEquals(listOf("near", "last"), vm.state.value.results.map { it.series.id })
        assertEquals(listOf("hostA", "hostD"), backend.nameReads.sorted())
        assertEquals("Ava", vm.state.value.hostNames["hostA"])
        assertTrue(vm.state.value.hasStart)
    }

    @Test fun changingDaysUpdatesResultsAndRereadsNames() {
        val vm = vm()
        vm.toggle(Mon)
        vm.toggle(Thu)
        assertEquals(listOf("mon", "thu"), backend.searches.last())
        assertEquals(listOf("near", "last", "mid", "far"), vm.state.value.results.map { it.series.id })
        // Profiles are re-read on every search; every host in the results was read.
        assertEquals(setOf("hostA", "hostB", "hostC", "hostD"), backend.nameReads.toSet())
        vm.toggle(Mon)
        assertEquals(listOf("mid", "far"), vm.state.value.results.map { it.series.id })
    }

    private fun vmFirst(n: Int) = SearchViewModel(backend, SearchTestData.CLOCK, firstResultCount = n)

    @Test fun onlyTheFirstResultsHostsAreReadBeforeLoadedAndTheRestMergeAfter() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        backend.hostGates["hostD"] = gate
        val vm = vmFirst(1)
        vm.toggle(Mon)
        val s = vm.state.value
        assertEquals(SearchLoad.Loaded, s.load)
        assertEquals(listOf("near", "last"), s.results.map { it.series.id })
        assertEquals("Ava", s.hostNames["hostA"])
        assertEquals(setOf("hostD"), s.pendingHosts)
        assertTrue(s.isHostPending("hostD"))
        assertNull(s.hostFullName("hostD"))
        gate.complete(Unit)
        val after = vm.state.value
        assertEquals(emptySet<String>(), after.pendingHosts)
        assertEquals("Maya", after.hostNames["hostD"])
        assertEquals(listOf("near", "last"), after.results.map { it.series.id })
    }

    @Test fun pendingIsNotUnreadable() {
        backend.names = backend.names + ("hostD" to null)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        backend.hostGates["hostD"] = gate
        val vm = vmFirst(1)
        vm.toggle(Mon)
        assertTrue(vm.state.value.isHostPending("hostD"))
        assertTrue("hostD" !in vm.state.value.hostNames)
        gate.complete(Unit)
        val s = vm.state.value
        assertTrue(!s.isHostPending("hostD"))
        assertTrue("unreadable keeps a null entry", s.hostNames.containsKey("hostD"))
        assertNull(s.hostNames["hostD"])
    }

    @Test fun aSupersededRunDoesNotMergeItsLateHosts() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        backend.hostGates["hostD"] = gate
        val vm = vmFirst(1)
        vm.toggle(Mon)
        assertTrue(vm.state.value.isHostPending("hostD"))
        vm.toggle(Mon) // clears the days: that run is over
        gate.complete(Unit)
        assertEquals(SearchLoad.Idle, vm.state.value.load)
        assertTrue("hostD" !in vm.state.value.hostNames)
        assertTrue(vm.state.value.pendingHosts.isEmpty())
    }

    @Test fun unpickingEverythingGoesBackToThePrompt() {
        val vm = vm()
        vm.toggle(Mon)
        vm.toggle(Mon)
        assertEquals(SearchLoad.Idle, vm.state.value.load)
        assertTrue(vm.state.value.results.isEmpty())
    }

    @Test fun excludesOwnAndRequested() {
        backend.requested = setOf("near")
        val vm = vm()
        vm.toggle(Mon)
        assertEquals(listOf("last"), vm.state.value.results.map { it.series.id })
        backend.uid = "hostD"
        vm.retry()
        assertTrue(vm.state.value.results.isEmpty())
        assertEquals(SearchLoad.Loaded, vm.state.value.load)
    }

    @Test fun committedDaysAreGreyedAndAFailedCommitmentReadShowsThePlainList() {
        backend.commitments = listOf(io.github.ethanscottwalden.colpool.data.search.Commitment(setOf("mon"), "2026-11-30", "2027-01-28"))
        val vm = vm()
        vm.toggle(Mon)
        // near and last both run Monday and conflict on it; with only Monday picked nothing is left to request.
        assertTrue(vm.state.value.results.isEmpty())
        backend.commitmentsError = IllegalStateException("offline")
        vm.retry()
        assertEquals(SearchLoad.Loaded, vm.state.value.load)
        assertEquals(listOf("near", "last"), vm.state.value.results.map { it.series.id })
    }

    @Test fun noStartingAddressMeansNoDistances() {
        backend.start = null
        val vm = vm()
        vm.toggle(Mon)
        assertEquals(false, vm.state.value.hasStart)
        assertTrue(vm.state.value.results.all { it.distanceTenths == null })
    }

    @Test fun failureThenRetry() {
        backend.searchError = RuntimeException("offline")
        val vm = vm()
        vm.toggle(Wed)
        assertEquals(SearchLoad.Failed, vm.state.value.load)
        backend.searchError = null
        vm.retry()
        assertEquals(SearchLoad.Loaded, vm.state.value.load)
    }

    @Test fun unreadableHostNameStillShowsTheSeries() {
        backend.names = emptyMap()
        val vm = vm()
        vm.toggle(Mon)
        assertEquals(2, vm.state.value.results.size)
        assertNull(vm.state.value.hostNames["hostA"])
    }

    @Test fun openAndCloseKeepTheResults() {
        val vm = vm()
        vm.toggle(Mon)
        vm.open("near")
        assertEquals("near", vm.state.value.openedSeriesId)
        vm.close()
        assertNull(vm.state.value.openedSeriesId)
        assertEquals(2, vm.state.value.results.size)
        vm.open("not-shown")
        assertNull(vm.state.value.openedSeriesId)
    }

    @Test fun refreshReadsAgainOnlyWhenDaysArePicked() {
        val vm = vm()
        vm.refresh()
        assertTrue(backend.searches.isEmpty())
        vm.toggle(Mon)
        vm.refresh()
        assertEquals(2, backend.searches.size)
        assertEquals(SearchLoad.Loaded, vm.state.value.load)
    }

    @Test fun resetForgetsEverything() {
        val vm = vm()
        vm.toggle(Tue)
        vm.reset()
        assertTrue(vm.state.value.picked.isEmpty())
        assertEquals(SearchLoad.Idle, vm.state.value.load)
    }

    private fun withHosts() = backend.apply {
        matchFields = mapOf(
            "hostA" to io.github.ethanscottwalden.colpool.data.search.HostMatchFields("Ava", year = "junior", major = "nursing", lastName = "Johnson"),
            "hostD" to io.github.ethanscottwalden.colpool.data.search.HostMatchFields("Maya", year = "senior"),
        )
    }

    @Test fun cardNameIsFirstAndLastFromTheProfileAlreadyRead() {
        withHosts()
        val vm = vm()
        vm.toggle(Mon)
        assertEquals("Ava Johnson", vm.state.value.hostFullName("hostA"))
        // A host without a last name shows the first name only; an unreadable or unknown host stays null.
        assertEquals("Maya", vm.state.value.hostFullName("hostD"))
        assertNull(vm.state.value.hostFullName("nobody"))
        // Details still gets the first name only as its hint.
        assertEquals("Ava", vm.state.value.hostNames["hostA"])
        assertEquals(listOf("hostA", "hostD"), backend.nameReads.sorted())
    }

    @Test fun cardSubtitleIsYearAndMajorWhenSet() {
        withHosts()
        val vm = vm()
        vm.toggle(Mon)
        assertEquals("Junior · Nursing", vm.state.value.hostSubtitle("hostA"))
    }

    @Test fun cardSubtitleWithOneFieldMissingShowsTheOther() {
        withHosts()
        val vm = vm()
        vm.toggle(Mon)
        assertEquals("Senior", vm.state.value.hostSubtitle("hostD"))
    }

    @Test fun cardSubtitleIsNullWhenNothingIsSetOrHostUnknown() {
        val vm = vm()
        vm.toggle(Mon)
        assertNull(vm.state.value.hostSubtitle("hostA"))
        assertNull(vm.state.value.hostSubtitle("nobody"))
    }

    @Test fun cardSubtitleIsNullWhenOptionsFailedAndSearchStillWorks() {
        withHosts()
        backend.optionsError = RuntimeException("offline")
        val vm = vm()
        vm.toggle(Mon)
        assertEquals(SearchLoad.Loaded, vm.state.value.load)
        assertNull(vm.state.value.hostSubtitle("hostA"))
        assertEquals(false, vm.state.value.optionsFailed)
    }

    @Test fun optionsAreReadOnceForResultsAndReusedByThePanel() {
        withHosts()
        val vm = vm()
        vm.toggle(Mon)
        vm.toggle(Tue)
        vm.openPanel()
        assertEquals(1, backend.optionLoads)
    }
}
