package io.github.ethanscottwalden.colpool.ui.riding

import android.content.res.Resources
import androidx.annotation.StringRes
import io.github.ethanscottwalden.colpool.R
import io.github.ethanscottwalden.colpool.data.requests.IncomingRequest
import io.github.ethanscottwalden.colpool.data.riding.RiderSeries
import io.github.ethanscottwalden.colpool.data.series.HostedSeries
import io.github.ethanscottwalden.colpool.ui.hosting.DayStatus
import io.github.ethanscottwalden.colpool.ui.hosting.HostRequestRules
import io.github.ethanscottwalden.colpool.ui.requests.DayStatusWording
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday

/** How a request stands as a whole (US-12). [Partly]: some days accepted, others still pending. */
enum class RideStanding { Accepted, Partly, Pending }

/** One request on the Riding list, with its series. */
data class RideItem(val request: IncomingRequest, val series: HostedSeries)

/** Which requests the rider sees and what each day offers (US-12, US-13, US-14). Pure, so JVM tests can check it. */
object RidingRules {
    private val SUMMARY_ORDER = listOf(DayStatus.Accepted, DayStatus.Pending, DayStatus.Declined, DayStatus.Left, DayStatus.Removed, DayStatus.Withdrawn)

    fun days(r: IncomingRequest): List<Pair<SeriesWeekday, DayStatus>> = HostRequestRules.orderedDays(r)

    private fun daysWith(r: IncomingRequest, s: DayStatus): List<SeriesWeekday> = days(r).filter { it.second == s }.map { it.first }

    fun acceptedDays(r: IncomingRequest): List<SeriesWeekday> = daysWith(r, DayStatus.Accepted)
    fun pendingDays(r: IncomingRequest): List<SeriesWeekday> = daysWith(r, DayStatus.Pending)
    fun liveDays(r: IncomingRequest): List<SeriesWeekday> = days(r).filter { it.second.isLive() }.map { it.first }

    private fun DayStatus.isLive() = this == DayStatus.Pending || this == DayStatus.Accepted

    /**
     * The requests to list, in the order given (newest first): the series is `active` as the backend last said (never decided
     * from the clock, RC-17) and at least one day is pending or accepted. A series that isn't read yet or can't be read hides its request.
     */
    fun listed(requests: List<IncomingRequest>, series: Map<String, RiderSeries?>): List<RideItem> =
        requests.mapNotNull { r ->
            val s = series[r.seriesId]
            if (s != null && s.active && liveDays(r).isNotEmpty()) RideItem(r, s.series) else null
        }

    /**
     * The request as a whole: [RideStanding.Accepted] when every live day is accepted, [RideStanding.Partly] when some live days are
     * accepted and others still pending, else [RideStanding.Pending]. Ended days (declined, left, removed, withdrawn) don't count.
     */
    fun standing(r: IncomingRequest): RideStanding = when {
        acceptedDays(r).isEmpty() -> RideStanding.Pending
        pendingDays(r).isEmpty() -> RideStanding.Accepted
        else -> RideStanding.Partly
    }

    /** The pill text for [standing]. */
    @StringRes
    fun standingText(s: RideStanding): Int = when (s) {
        RideStanding.Accepted -> R.string.riding_status_accepted
        RideStanding.Partly -> R.string.riding_status_partly
        RideStanding.Pending -> R.string.riding_status_pending
    }

    /** The status card's headline for [standing]. */
    @StringRes
    fun standingTitle(s: RideStanding): Int = when (s) {
        RideStanding.Accepted -> R.string.riding_card_accepted_title
        RideStanding.Partly -> R.string.riding_card_partly_title
        RideStanding.Pending -> R.string.riding_card_pending_title
    }

    /** "Leave all days" shows when any day is accepted. */
    fun showLeaveAll(r: IncomingRequest): Boolean = acceptedDays(r).isNotEmpty()

    /** "Withdraw all requests" shows when any day is pending. */
    fun showWithdrawAll(r: IncomingRequest): Boolean = pendingDays(r).isNotEmpty()

    /** The people on a weekday: the host first, then the other riders on the roster (never the rider themself), each once. */
    fun people(hostId: String, me: String?, roster: List<String>): List<String> =
        (listOf(hostId) + roster.filter { it != me && it != hostId }).filter { it.isNotBlank() }.distinct()

    /** "series-not-active" has its own message; anything else is the generic one. */
    @StringRes
    fun errorText(reason: String?): Int = if (reason == "series-not-active") R.string.host_error_not_active else R.string.host_error_generic

    /** `Accepted: Mon, Wed · Declined: Fri`. */
    fun summary(res: Resources, r: IncomingRequest): String {
        val all = days(r)
        return SUMMARY_ORDER.mapNotNull { st ->
            val ds = all.filter { it.second == st }
            if (ds.isEmpty()) null else res.getString(R.string.riding_group, label(res, st), ds.joinToString(", ") { res.getString(it.first.shortName) })
        }.joinToString(" · ")
    }

    fun label(res: Resources, s: DayStatus): String = DayStatusWording.rider(s)?.let { res.getString(it) }.orEmpty()

    /** `Mon, Wed`: the live days. */
    fun liveDaysText(res: Resources, r: IncomingRequest): String = liveDays(r).joinToString(", ") { res.getString(it.shortName) }
}

/** A leave or withdraw waiting for the rider's confirmation sheet. */
sealed interface RideConfirm {
    data class Leave(val weekday: SeriesWeekday) : RideConfirm
    data class Withdraw(val weekday: SeriesWeekday) : RideConfirm
    data object LeaveAll : RideConfirm
    data object WithdrawAll : RideConfirm
}
