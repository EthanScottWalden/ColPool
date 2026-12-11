package io.github.ethanscottwalden.colpool.ui.search

import io.github.ethanscottwalden.colpool.perf.PerfTrace
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday.Mon
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday.Thu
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

/** #50: a search is timed from the chip tap to the first frame of its results, and nothing else is. */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchPerfTraceTest {
    private class Event(val name: String, val id: String?, val fields: Map<String, Long>)

    private val events = mutableListOf<Event>()
    private val trace = object : PerfTrace {
        override fun event(name: String, id: String?, vararg fields: Pair<String, Long>) {
            events += Event(name, id, fields.toMap())
        }
    }
    private var nanos = 0L
    private val backend = FakeSearchBackend().apply {
        series = listOf(SearchTestData.far(), SearchTestData.mid(), SearchTestData.near(), SearchTestData.last())
        names = mapOf("hostA" to "Ava", "hostB" to "Riley", "hostC" to "Jamal", "hostD" to "Maya")
    }

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm() = SearchViewModel(backend, SearchTestData.CLOCK, perf = trace, nanoTime = { nanos })

    @Test fun logsOnceFromTheChipTapToTheFirstFrame() {
        val vm = vm()
        nanos = 1_000_000_000L
        vm.toggle(Mon)
        assertEquals(1, vm.state.value.runSeq)
        assertTrue("nothing is logged before the frame", events.isEmpty())
        nanos += 412_000_000L
        vm.onResultsFrame(1)
        val e = events.single()
        assertEquals("search first-frame", e.name)
        assertNull(e.id)
        assertEquals(mapOf("run" to 1L, "ms" to 412L, "results" to 2L, "days" to 1L), e.fields)
        vm.onResultsFrame(1)
        assertEquals("one line per run", 1, events.size)
    }

    @Test fun eachChipTapIsItsOwnRun() {
        val vm = vm()
        vm.toggle(Mon)
        vm.onResultsFrame(1)
        vm.toggle(Thu)
        assertEquals(2, vm.state.value.runSeq)
        vm.onResultsFrame(1)
        assertEquals("a stale frame callback is ignored", 1, events.size)
        vm.onResultsFrame(2)
        assertEquals(listOf(1L, 2L), events.map { it.fields["run"] })
    }

    @Test fun refreshAndRetryAreNotTimed() {
        val vm = vm()
        vm.toggle(Mon)
        vm.refresh()
        vm.onResultsFrame(1)
        assertTrue(events.isEmpty())
        vm.retry()
        assertEquals(1, vm.state.value.runSeq)
        vm.onResultsFrame(1)
        assertTrue(events.isEmpty())
    }

    @Test fun clearingTheDaysIsNotTimed() {
        val vm = vm()
        vm.toggle(Mon)
        vm.toggle(Mon)
        vm.onResultsFrame(1)
        assertTrue(events.isEmpty())
    }

    @Test fun logLinesCarryNoSearchContent() {
        val vm = vm()
        vm.toggle(Mon)
        vm.onResultsFrame(1)
        val text = events.joinToString { it.name + it.id + it.fields }
        assertTrue(listOf("Ava", "Riley", "hostA", "Demo").none { it in text })
    }
}
