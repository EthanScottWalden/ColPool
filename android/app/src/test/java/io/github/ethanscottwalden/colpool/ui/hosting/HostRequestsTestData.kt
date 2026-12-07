package io.github.ethanscottwalden.colpool.ui.hosting

import com.google.firebase.Timestamp
import io.github.ethanscottwalden.colpool.data.model.ProfileOptions
import io.github.ethanscottwalden.colpool.data.requests.HostActionResult
import io.github.ethanscottwalden.colpool.data.requests.HostProfile
import io.github.ethanscottwalden.colpool.data.requests.HostRequestsBackend
import io.github.ethanscottwalden.colpool.data.requests.IncomingRequest
import io.github.ethanscottwalden.colpool.data.requests.IncomingRequestParser
import io.github.ethanscottwalden.colpool.data.requests.RequestDay
import io.github.ethanscottwalden.colpool.data.requests.RequestsUpdate
import io.github.ethanscottwalden.colpool.ui.details.DetailsTestData
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

class FakeHostRequestsBackend : HostRequestsBackend {
    /** One flow per listener kind; replay keeps the latest for a late collector. */
    val all = MutableSharedFlow<RequestsUpdate>(replay = 1)
    val bySeries = MutableSharedFlow<RequestsUpdate>(replay = 1)
    val observed = mutableListOf<String?>()
    val profiles = mutableMapOf<String, HostProfile?>()
    var options: ProfileOptions = DetailsTestData.OPTIONS
    var optionsError: Exception? = null

    override fun observeRequests(seriesId: String?): Flow<RequestsUpdate> {
        observed += seriesId
        return if (seriesId == null) all else bySeries
    }

    /** When set, profile reads wait for it (to test a read in flight). */
    var gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    override suspend fun loadRequesterProfile(riderId: String): HostProfile? {
        gate?.await()
        return profiles[riderId]
    }
    val rosters = mutableMapOf<String, MutableSharedFlow<List<String>?>>()
    fun roster(weekday: String) = rosters.getOrPut(weekday) { MutableSharedFlow(replay = 1) }
    override fun observeRoster(seriesId: String, weekdayId: String): Flow<List<String>?> = roster(weekdayId)

    /** Each call made: `decide:<requestId>:<weekday>:<accept|decline>` or `remove:<requestId>:<weekday>`. */
    val calls = mutableListOf<String>()
    var actionResult: HostActionResult = HostActionResult.Done
    /** Per-weekday answers for [decideDay] (else [actionResult]), and a hook run at the start of each call. */
    val dayResults = mutableMapOf<String, HostActionResult>()
    var onDecide: ((String) -> Unit)? = null
    var actionGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    override suspend fun decideDay(requestId: String, weekdayId: String, accept: Boolean): HostActionResult {
        calls += "decide:$requestId:$weekdayId:${if (accept) "accept" else "decline"}"
        onDecide?.invoke(weekdayId)
        actionGate?.await()
        return dayResults[weekdayId] ?: actionResult
    }

    override suspend fun removeRiderDay(requestId: String, weekdayId: String): HostActionResult {
        calls += "remove:$requestId:$weekdayId"
        actionGate?.await()
        return actionResult
    }

    override suspend fun cancelSeries(seriesId: String): HostActionResult {
        calls += "cancel:$seriesId"
        actionGate?.await()
        return actionResult
    }

    override suspend fun loadOptions(): ProfileOptions = optionsError?.let { throw it } ?: options
}

/** Made-up riders and requests (no real students). */
object HostRequestsTestData {
    val MAYA = HostProfile("Maya", "Okafor", age = 21, year = "junior", major = "nursing", interests = listOf("music", "coffee"), aboutMe = "Early classes, quiet rides.")
    val JORDAN = HostProfile("Jordan", "Reyes")
    val GRACE = HostProfile("Grace", "Wu")
    val PRIYA = HostProfile("Priya", "Nair")

    fun request(id: String, seriesId: String = "s1", riderId: String = "rider-$id", created: Long = 1_000, vararg days: Pair<String, String>) =
        IncomingRequest("${seriesId}_$riderId", seriesId, riderId, created, days.map { RequestDay(it.first, it.second, if (it.second == "accepted") created else null) })

    fun doc(seriesId: String = "s1", riderId: String = "r1", days: Map<String, Any?> = mapOf("tue" to mapOf("status" to "pending")), created: Any? = Timestamp(1_764_000_000, 0)): Map<String, Any?> =
        mapOf("seriesId" to seriesId, "riderId" to riderId, "hostId" to "host1", "weekdays" to days.keys.toList(), "days" to days, "createdAt" to created)

    fun parsed(doc: Map<String, Any?>): IncomingRequest = requireNotNull(IncomingRequestParser.parse("${doc["seriesId"]}_${doc["riderId"]}", doc))

    /** Maya: Tue pending, Thu accepted. Jordan: Fri pending. */
    val MIXED = listOf(
        request("a", riderId = "maya", created = 1_000, days = arrayOf("tue" to "pending", "thu" to "accepted")),
        request("b", riderId = "jordan", created = 2_000, days = arrayOf("fri" to "pending")),
    )

    val NAMES: Map<String, HostProfile?> = mapOf("maya" to MAYA, "jordan" to JORDAN)
}

/** Host-action sample state. Seat counts match the rosters so screenshots read consistently. */
object HostActionsTestData {
    /** Pending view: Tuesday has no riders yet (3 of 3 open); Thursday is full (Maya, Grace, Priya). */
    val SERIES = HostingTestData.series("s1", HostingTestData.doc(open = mapOf("tue" to 3, "thu" to 0)))

    /** Riders view: two riders on each day, so one seat open on each. */
    val RIDERS_SERIES = HostingTestData.series("s1", HostingTestData.doc(open = mapOf("tue" to 1, "thu" to 1)))

    private val names = HostRequestsTestData.NAMES + ("grace" to HostRequestsTestData.GRACE) + ("priya" to HostRequestsTestData.PRIYA)

    private val requests = listOf(
        HostRequestsTestData.request("a", riderId = "maya", created = 1_000, days = arrayOf("tue" to "pending", "thu" to "accepted")),
        HostRequestsTestData.request("b", riderId = "jordan", created = 2_000, days = arrayOf("tue" to "pending", "thu" to "pending")),
    )

    /** Thursday is full: its three seats are held by Maya, Grace and Priya. */
    private val thuRiders = listOf(
        HostRequestsTestData.request("g", riderId = "grace", created = 1_500, days = arrayOf("thu" to "accepted")),
        HostRequestsTestData.request("p", riderId = "priya", created = 1_800, days = arrayOf("thu" to "accepted")),
    )

    fun pending() = HostRequestsUiState(
        forSeries = requests, seriesRequests = requests + thuRiders, seriesLoaded = true, names = names,
        rosters = mapOf("thu" to listOf("maya", "grace", "priya")),
    )

    private val riderRequests = listOf(
        HostRequestsTestData.request("g", riderId = "grace", created = 1_000, days = arrayOf("tue" to "accepted", "thu" to "accepted")),
        HostRequestsTestData.request("p", riderId = "priya", created = 2_000, days = arrayOf("tue" to "accepted")),
        HostRequestsTestData.request("m", riderId = "maya", created = 3_000, days = arrayOf("thu" to "accepted")),
    )

    fun withRiders() = HostRequestsUiState(
        forSeries = requests, seriesRequests = requests + riderRequests, seriesLoaded = true, names = names,
        rosters = mapOf("tue" to listOf("priya", "grace"), "thu" to listOf("grace", "maya")),
    )
}
