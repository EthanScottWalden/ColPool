package io.github.ethanscottwalden.colpool.ui.requests

import androidx.annotation.StringRes
import io.github.ethanscottwalden.colpool.R
import io.github.ethanscottwalden.colpool.ui.hosting.DayStatus

/** The six day statuses in words, shared by the host's and the rider's screens (#45). [DayStatus.Unknown] has none and is never shown. */
object DayStatusWording {
    /** Lowercase, for the host's `Tue · pending` lines. */
    @StringRes
    fun host(s: DayStatus): Int? = when (s) {
        DayStatus.Pending -> R.string.requests_status_pending
        DayStatus.Accepted -> R.string.requests_status_accepted
        DayStatus.Declined -> R.string.requests_status_declined
        DayStatus.Withdrawn -> R.string.requests_status_withdrawn
        DayStatus.Left -> R.string.requests_status_left
        DayStatus.Removed -> R.string.requests_status_removed
        DayStatus.Unknown -> null
    }

    /** Plain wording for the rider: "Pending", "Accepted", "Declined", "You left", "Removed by host", "Withdrawn". */
    @StringRes
    fun rider(s: DayStatus): Int? = when (s) {
        DayStatus.Pending -> R.string.riding_status_pending
        DayStatus.Accepted -> R.string.riding_status_accepted
        DayStatus.Declined -> R.string.riding_status_declined
        DayStatus.Withdrawn -> R.string.riding_status_withdrawn
        DayStatus.Left -> R.string.riding_status_left
        DayStatus.Removed -> R.string.riding_status_removed
        DayStatus.Unknown -> null
    }
}
