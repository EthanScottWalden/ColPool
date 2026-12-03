package io.github.ethanscottwalden.colpool.ui.export

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportRulesTest {
    private val today = LocalDate.of(2026, 10, 30)

    @Test fun datesShowAsMmDdYyyy() {
        assertEquals("10/05/2026", ExportRules.dateText(LocalDate.of(2026, 10, 5)))
        assertEquals("03/08/2026", ExportRules.dateText(LocalDate.of(2026, 3, 8)))
    }

    @Test fun milesAlwaysShowOneDecimal() {
        assertEquals("0.0", ExportRules.milesText(0.0))
        assertEquals("212.4", ExportRules.milesText(212.4))
        assertEquals("12.0", ExportRules.milesText(12.0))
        // A sum of one-decimal values can carry binary noise; it still shows what the file shows.
        assertEquals("0.6", ExportRules.milesText(0.1 + 0.2 + 0.3))
        assertEquals("1234.5", ExportRules.milesText(1234.5))
    }

    @Test fun rangeTitleOmitsTheYearInsideTheCurrentYear() {
        assertEquals("Oct 5 – Oct 30", ExportRules.rangeTitle(LocalDate.of(2026, 10, 5), today, today))
    }

    @Test fun rangeTitleAddsTheYearForOtherYearsAndSpans() {
        assertEquals("Oct 5, 2025 – Oct 30, 2025", ExportRules.rangeTitle(LocalDate.of(2025, 10, 5), LocalDate.of(2025, 10, 30), today))
        assertEquals("Dec 28, 2025 – Jan 3, 2026", ExportRules.rangeTitle(LocalDate.of(2025, 12, 28), LocalDate.of(2026, 1, 3), today))
    }

    @Test fun datesAfterTodayAreNotSelectable() {
        assertTrue(ExportRules.selectable(today, today))
        assertTrue(ExportRules.selectable(today.minusDays(1), today))
        assertFalse(ExportRules.selectable(today.plusDays(1), today))
    }

    @Test fun firstOfMonthDefault() {
        assertEquals(LocalDate.of(2026, 2, 1), ExportRules.defaultFrom(LocalDate.of(2026, 2, 28)))
    }
}
