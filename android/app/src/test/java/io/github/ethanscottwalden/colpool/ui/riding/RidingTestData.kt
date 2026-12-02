package io.github.ethanscottwalden.colpool.ui.riding

import io.github.ethanscottwalden.colpool.data.model.ProfileOptions
import io.github.ethanscottwalden.colpool.data.requests.HostActionResult
import io.github.ethanscottwalden.colpool.data.requests.HostProfile
import io.github.ethanscottwalden.colpool.data.requests.IncomingRequest
import io.github.ethanscottwalden.colpool.data.requests.PeopleReader
import io.github.ethanscottwalden.colpool.data.requests.RequestsUpdate
import io.github.ethanscottwalden.colpool.data.riding.LeaveTarget
import io.github.ethanscottwalden.colpool.data.riding.RiderSeries
import io.github.ethanscottwalden.colpool.data.riding.RidingBackend
import io.github.ethanscottwalden.colpool.ui.details.DetailsTestData
import io.github.ethanscottwalden.colpool.ui.hosting.HostRequestsTestData
import io.github.ethanscottwalden.colpool.ui.hosting.HostingTestData
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

class FakeRidingBackend(private val uid: String? = "me") : RidingBackend {
    val requests = MutableSharedFlow<RequestsUpdate>(replay = 1)
    val series = mutableMapOf<String, MutableSharedFlow<RiderSeries?>>()
    fun series(id: String) = series.getOrPut(id) { MutableSharedFlow(replay = 1) }
    val calls = mutableListOf<String>()
    var result: HostActionResult = HostActionResult.Done
    /** Results by call index, to make the second call fail. */
    val results = mutableMapOf<Int, HostActionResult>()
    var gate: CompletableDeferred<Unit>? = null

    override fun currentUid() = uid
    override fun observeMyRequests(): Flow<RequestsUpdate> = requests
    override fun observeSeries(seriesId: String): Flow<RiderSeries?> = series(seriesId)
    override suspend fun loadCampusNames(): Map<String, String> = HostingTestData.CAMPUS

    override suspend fun leave(seriesId: String, target: LeaveTarget): HostActionResult {
        calls += when (target) {
            LeaveTarget.AllAccepted -> "all-accepted"
            LeaveTarget.AllPending -> "all-pending"
            is LeaveTarget.Day -> "${if (target.withdraw) "withdraw" else "leave"}:${target.weekdayId}"
        }
        gate?.await()
        return results[calls.size - 1] ?: result
    }
}

class FakePeopleReader : PeopleReader {
    val rosters = mutableMapOf<String, MutableSharedFlow<List<String>?>>()
    fun roster(weekday: String) = rosters.getOrPut(weekday) { MutableSharedFlow(replay = 1) }
    val observed = mutableListOf<String>()
    val profiles = mutableMapOf<String, HostProfile?>()
    override fun observeRoster(seriesId: String, weekdayId: String): Flow<List<String>?> {
        observed += weekdayId
        return roster(weekdayId)
    }
    override suspend fun loadProfile(uid: String): HostProfile? = profiles[uid]
    override suspend fun loadOptions(): ProfileOptions = DetailsTestData.OPTIONS
}

/** Made-up people and requests (no real students). The series is hosted by "host1" (Priya Nair). */
object RidingTestData {
    val PRIYA = HostProfile("Priya", "Nair")
    val MAYA = HostRequestsTestData.MAYA
    val JORDAN = HostRequestsTestData.JORDAN

    fun series(id: String = "s1", active: Boolean = true, weekdays: List<String> = listOf("mon", "tue", "wed", "fri")): RiderSeries {
        val doc = HostingTestData.doc(weekdays = weekdays, pickup = "Riverside Plaza, Target lot", price = 3, vehicle = "Red 2017 Honda Fit", end = "2026-12-11")
        return RiderSeries(HostingTestData.series(id, doc), active)
    }

    fun request(seriesId: String = "s1", created: Long = 1_000, vararg days: Pair<String, String>): IncomingRequest =
        HostRequestsTestData.request(seriesId, seriesId, "me", created, *days)
}
