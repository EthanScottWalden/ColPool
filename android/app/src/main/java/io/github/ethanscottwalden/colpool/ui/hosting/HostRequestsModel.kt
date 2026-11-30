package io.github.ethanscottwalden.colpool.ui.hosting

import android.content.res.Resources
import androidx.annotation.StringRes
import io.github.ethanscottwalden.colpool.R
import io.github.ethanscottwalden.colpool.data.requests.HostProfile
import io.github.ethanscottwalden.colpool.data.requests.IncomingRequest
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday

/** The six day statuses (data-model 2.12). [Unknown] is anything else: it is never shown, and never as raw text. */
sealed interface DayStatus {
    data object Pending : DayStatus
    data object Accepted : DayStatus
    data object Declined : DayStatus
    data object Withdrawn : DayStatus
    data object Left : DayStatus
    data object Removed : DayStatus
    data object Unknown : DayStatus
}

/** Which requests the host sees and how they read (US-07, US-14). Pure, so JVM tests can check it. */
object HostRequestRules {
    const val PENDING = "pending"

    fun status(raw: String): DayStatus = when (raw) {
        PENDING -> DayStatus.Pending
        "accepted" -> DayStatus.Accepted
        "declined" -> DayStatus.Declined
        "withdrawn" -> DayStatus.Withdrawn
        "left" -> DayStatus.Left
        "removed" -> DayStatus.Removed
        else -> DayStatus.Unknown
    }

    fun hasPending(r: IncomingRequest): Boolean = r.days.any { it.status == PENDING }

    /** Requests with at least one pending day, oldest first (then id, so the order never flickers). */
    fun listed(requests: List<IncomingRequest>, seriesId: String? = null): List<IncomingRequest> =
        requests.filter { (seriesId == null || it.seriesId == seriesId) && hasPending(it) }
            .sortedWith(compareBy({ it.createdAtMillis }, { it.id }))

    /** Requests with a pending day across [activeSeriesIds] (the Hosting tab badge). */
    fun pendingCount(requests: List<IncomingRequest>, activeSeriesIds: Set<String>): Int =
        requests.count { it.seriesId in activeSeriesIds && hasPending(it) }

    /** A request's days in Mon..Fri order; days that are not a weekday of the app, or have an unknown status, are skipped. */
    fun orderedDays(r: IncomingRequest): List<Pair<SeriesWeekday, DayStatus>> =
        r.days.mapNotNull { d -> SeriesWeekday.fromId(d.weekdayId)?.let { it to status(d.status) } }
            .filter { it.second != DayStatus.Unknown }.sortedBy { it.first.ordinal }

    /** The weekdays of [r] that are pending, Mon..Fri. */
    fun pendingDays(r: IncomingRequest): List<SeriesWeekday> = orderedDays(r).filter { it.second == DayStatus.Pending }.map { it.first }

    @StringRes
    private fun label(s: DayStatus): Int? = when (s) {
        DayStatus.Pending -> R.string.requests_status_pending
        DayStatus.Accepted -> R.string.requests_status_accepted
        DayStatus.Declined -> R.string.requests_status_declined
        DayStatus.Withdrawn -> R.string.requests_status_withdrawn
        DayStatus.Left -> R.string.requests_status_left
        DayStatus.Removed -> R.string.requests_status_removed
        DayStatus.Unknown -> null
    }

    /** `Tue · pending`. */
    fun dayText(res: Resources, w: SeriesWeekday, s: DayStatus): String =
        res.getString(R.string.requests_day_status, res.getString(w.shortName), label(s)?.let { res.getString(it) }.orEmpty())

    /** `Tue · pending, Thu · accepted`. */
    fun rowDays(res: Resources, r: IncomingRequest): String = orderedDays(r).joinToString(", ") { (w, s) -> dayText(res, w, s) }
}

/** One accepted rider on a weekday's roster, with what the row needs. */
data class RosterRider(val riderId: String, val requestId: String?, val acceptedAtMillis: Long, val ridesDays: List<SeriesWeekday>)

/** What the host's actions need, as pure rules (RC-15, RC-16, US-08). */
object HostActionRules {
    /** A weekday is full when no seat is open (the Accept button then reads "Full"). */
    fun isFull(openSeats: Int?): Boolean = (openSeats ?: 0) <= 0

    /**
     * The accepted riders of [weekdayId] from that weekday's roster, by acceptance time (unknown last), then name
     * (a missing name sorts as "?"), then id. [ridesDays] are the rider's accepted weekdays across the series' requests.
     */
    fun riders(weekdayId: String, rosterIds: List<String>, requests: List<IncomingRequest>, names: Map<String, HostProfile?>): List<RosterRider> =
        rosterIds.distinct().map { id ->
            val r = requests.firstOrNull { it.riderId == id }
            val accepted = r?.days.orEmpty().filter { HostRequestRules.status(it.status) == DayStatus.Accepted }
            val at = accepted.firstOrNull { it.weekdayId == weekdayId }?.acceptedAtMillis ?: Long.MAX_VALUE
            val days = accepted.mapNotNull { SeriesWeekday.fromId(it.weekdayId) }.distinct().sortedBy { it.ordinal }
            RosterRider(id, r?.id, at, days.ifEmpty { listOfNotNull(SeriesWeekday.fromId(weekdayId)) })
        }.sortedWith(compareBy({ it.acceptedAtMillis }, { displayName(names[it.riderId])?.lowercase() ?: "?" }, { it.riderId }))

    /** `Maya Okafor`, or null when the profile can't be read. */
    fun displayName(p: HostProfile?): String? = p?.let { "${it.firstName} ${it.lastName}" }

    /** What the host reads when the backend refuses an action. No message reveals the rider's other schedule. */
    @StringRes
    fun errorText(reason: String?): Int = when (reason) {
        "full" -> R.string.host_error_full
        "conflict" -> R.string.host_error_conflict
        "no-trips-left" -> R.string.host_error_no_trips
        "day-not-pending" -> R.string.host_error_not_pending
        "series-not-active" -> R.string.host_error_not_active
        else -> R.string.host_error_generic
    }

    /** `Rides Tue, Thu`. */
    fun ridesText(res: Resources, days: List<SeriesWeekday>): String = res.getString(R.string.host_rider_rides, days.joinToString(", ") { res.getString(it.shortName) })
}
