package io.github.ethanscottwalden.colpool.ui.riding

import io.github.ethanscottwalden.colpool.data.requests.HostProfile
import io.github.ethanscottwalden.colpool.ui.hosting.HostingTestData
import io.github.ethanscottwalden.colpool.ui.riding.RidingTestData.request
import io.github.ethanscottwalden.colpool.ui.riding.RidingTestData.series
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday

/** Ready-made screen states built from made-up data. */
object RidingStates {
    val NAMES: Map<String, HostProfile?> = mapOf("host1" to RidingTestData.PRIYA, "maya" to RidingTestData.MAYA, "jordan" to RidingTestData.JORDAN)

    /** Mon accepted, Tue pending, Wed ended (you left): the Request Details sample. */
    val MIXED = request("s1", 2_000, "mon" to "accepted", "tue" to "pending", "wed" to "left")

    fun list() = RidingUiState(
        load = RidingLoad.Loaded, me = "me", names = NAMES, campusNames = HostingTestData.CAMPUS,
        requests = listOf(request("s1", 2_000, "mon" to "accepted", "wed" to "accepted", "fri" to "declined"), request("s2", 1_000, "tue" to "pending", "thu" to "pending")),
        series = mapOf("s1" to series("s1"), "s2" to series("s2", weekdays = listOf("tue", "thu"))),
    )

    /** One request fully accepted, one partly accepted (Mon accepted, Tue pending), one pending: the three pills side by side. */
    fun listMixed() = RidingUiState(
        load = RidingLoad.Loaded, me = "me", names = NAMES, campusNames = HostingTestData.CAMPUS,
        requests = listOf(
            request("s1", 3_000, "mon" to "accepted", "wed" to "accepted"),
            request("s2", 2_000, "mon" to "accepted", "tue" to "pending"),
            request("s3", 1_000, "thu" to "pending"),
        ),
        series = mapOf("s1" to series("s1"), "s2" to series("s2", weekdays = listOf("mon", "tue")), "s3" to series("s3", weekdays = listOf("thu"))),
    )

    fun empty() = RidingUiState(load = RidingLoad.Loaded, me = "me")

    fun details(
        request: io.github.ethanscottwalden.colpool.data.requests.IncomingRequest = MIXED,
        active: SeriesWeekday = SeriesWeekday.Mon,
        rosters: Map<String, List<String>> = mapOf("mon" to listOf("maya", "me", "jordan")),
        confirm: RideConfirm? = null,
        busy: Boolean = false,
        errorText: Int? = null,
    ) = RidingUiState(
        load = RidingLoad.Loaded, me = "me", names = NAMES, campusNames = HostingTestData.CAMPUS,
        requests = listOf(request), series = mapOf(request.seriesId to series(request.seriesId)),
        openedId = request.id, activeDay = active, rosters = rosters, confirm = confirm, busy = busy, errorText = errorText,
    )
}
