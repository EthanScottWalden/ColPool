package io.github.ethanscottwalden.colpool.ui.export

import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** Date and number rules of the Export Carpool Data screen (US-17). All dates are Pacific, the university's time zone. */
object ExportRules {
    val PACIFIC: ZoneId = ZoneId.of("America/Los_Angeles")

    fun today(clock: Clock): LocalDate = LocalDate.now(clock.withZone(PACIFIC))

    /** First day of the month [today] is in. */
    fun defaultFrom(today: LocalDate): LocalDate = today.withDayOfMonth(1)

    /** `MM/DD/YYYY`. */
    fun dateText(d: LocalDate): String = String.format(Locale.US, "%02d/%02d/%04d", d.monthValue, d.dayOfMonth, d.year)

    /** One decimal, like the file: the summary values are sums of the file's one-decimal values. */
    fun milesText(miles: Double): String = String.format(Locale.US, "%.1f", miles)

    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    private fun short(d: LocalDate, withYear: Boolean): String = "${MONTHS[d.monthValue - 1]} ${d.dayOfMonth}" + if (withYear) ", ${d.year}" else ""

    /** "Oct 5 – Oct 30". The year is added when the range is not inside the current year. */
    fun rangeTitle(from: LocalDate, to: LocalDate, today: LocalDate): String {
        val years = from.year != to.year || to.year != today.year
        return "${short(from, years)} – ${short(to, years)}"
    }

    /** Dates the pickers allow: nothing after today. */
    fun selectable(date: LocalDate, today: LocalDate): Boolean = !date.isAfter(today)
}
