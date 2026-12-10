package io.github.ethanscottwalden.colpool.ui.series

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The add/edit stop sheet's draft: the confirm button state, and that nothing is built until confirmed (#247). */
class StopSheetDraftTest {
    private val place = SeriesTestData.STARBUCKS

    @Test fun newSheetStartsEmptyWithDefaultMinutesAndCannotConfirm() {
        val d = StopSheetDraft.forNew()
        assertNull(d.place)
        assertEquals("5", d.minutesText)
        assertFalse(d.canConfirm)
        assertNull(d.toStop())
    }

    @Test fun pickingAPlaceOnlyFillsTheSheet() {
        val d = StopSheetDraft.forNew().withPlace(place)
        assertEquals(place, d.place)
        assertTrue(d.canConfirm)
        assertEquals(StopForm(place, 5), d.toStop())
    }

    @Test fun invalidMinutesDisableConfirm() {
        val d = StopSheetDraft.forNew().withPlace(place)
        assertFalse(d.withMinutesText("").canConfirm)
        assertNull(d.withMinutesText("").minutes)
        assertTrue(d.withMinutesText("0").canConfirm)
        assertTrue(d.withMinutesText("120").canConfirm)
    }

    @Test fun minutesAboveTheLimitAreRefusedAsTypedAndNonDigitsDropped() {
        val d = StopSheetDraft.forNew().withMinutesText("12")
        assertEquals("12", d.minutesText)
        assertEquals("12", d.withMinutesText("121").minutesText)
        assertEquals("30", d.withMinutesText("3a0").minutesText)
        assertEquals("120", d.withMinutesText("120").minutesText)
    }

    @Test fun editSheetIsPrefilledAndEachFieldChangesIndependently() {
        val stop = SeriesTestData.stop(place, 9)
        val d = StopSheetDraft.forStop(stop)
        assertEquals(stop, d.toStop())
        assertEquals(StopForm(place, 20), d.withMinutesText("20").toStop())
        assertEquals(StopForm(SeriesTestData.GAS_STATION, 9), d.withPlace(SeriesTestData.GAS_STATION).toStop())
        assertEquals(StopForm(SeriesTestData.GAS_STATION, 20), d.withPlace(SeriesTestData.GAS_STATION).withMinutesText("20").toStop())
    }

    @Test fun draftsAreValuesSoDismissingLeavesTheOriginalStopUnchanged() {
        val stop = SeriesTestData.stop(place, 9)
        StopSheetDraft.forStop(stop).withMinutesText("30").withPlace(SeriesTestData.GAS_STATION)
        assertEquals(StopForm(place, 9), stop)
    }
}
