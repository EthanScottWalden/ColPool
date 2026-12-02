package io.github.ethanscottwalden.colpool.data.riding

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import io.github.ethanscottwalden.colpool.data.requests.HostActionResult
import io.github.ethanscottwalden.colpool.data.requests.IncomingRequestParser
import io.github.ethanscottwalden.colpool.data.requests.RequestsUpdate
import io.github.ethanscottwalden.colpool.data.series.FirebaseSeriesBackend
import io.github.ethanscottwalden.colpool.data.series.HostedSeries
import io.github.ethanscottwalden.colpool.data.series.HostedSeriesParser
import io.github.ethanscottwalden.colpool.data.session.await
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** A series as a rider reads it. [active] is the stored `status == "active"` (never decided from the device clock, RC-17). */
data class RiderSeries(val series: HostedSeries, val active: Boolean)

/** What a rider's `leaveRequest` call targets (ADR 0014). */
sealed interface LeaveTarget {
    /** One weekday: [withdraw] for a pending day, else leave an accepted one. */
    data class Day(val weekdayId: String, val withdraw: Boolean) : LeaveTarget

    /** "all-accepted": the backend leaves every accepted day in one call (ADR 0014 amendment, #45). */
    data object AllAccepted : LeaveTarget

    /** "all-pending": the backend withdraws every pending day in one call (ADR 0014 amendment, #45). */
    data object AllPending : LeaveTarget
}

/** Firebase access for the Riding tab and Request Details. Faked in JVM tests. The client never writes a request. */
interface RidingBackend {
    /** The signed-in student's uid, or null. */
    fun currentUid(): String?

    /** Live listener on this rider's requests, newest first. Failures arrive as [RequestsUpdate.Failed]. */
    fun observeMyRequests(): Flow<RequestsUpdate>

    /** Live read of one series. Emits null when it can't be read or isn't a complete series document. */
    fun observeSeries(seriesId: String): Flow<RiderSeries?>

    /** Campus point id to name. Throws on failure. */
    suspend fun loadCampusNames(): Map<String, String>

    /** Calls `leaveRequest` (ADR 0014). Never throws except cancellation. */
    suspend fun leave(seriesId: String, target: LeaveTarget): HostActionResult
}

class FirebaseRidingBackend(
    private val firestore: FirebaseFirestore,
    private val functions: FirebaseFunctions,
    private val uid: () -> String?,
) : RidingBackend {
    override fun currentUid(): String? = uid()

    override fun observeMyRequests(): Flow<RequestsUpdate> = callbackFlow {
        val me = uid()
        if (me == null) {
            trySend(RequestsUpdate.Failed)
            close()
            return@callbackFlow
        }
        // The rule needs riderId in the query; riderId + createdAt is an existing index.
        val reg = firestore.collection("requests").whereEqualTo("riderId", me).orderBy("createdAt", Query.Direction.DESCENDING).addSnapshotListener { snap, err ->
            if (err != null || snap == null) {
                trySend(RequestsUpdate.Failed)
            } else {
                trySend(RequestsUpdate.Loaded(snap.documents.mapNotNull { IncomingRequestParser.parse(it.id, it.data ?: emptyMap()) }))
            }
        }
        awaitClose { reg.remove() }
    }

    override fun observeSeries(seriesId: String): Flow<RiderSeries?> = callbackFlow {
        val reg = firestore.collection("series").document(seriesId).addSnapshotListener { snap, err ->
            val doc = snap?.data
            if (err != null || doc == null) {
                trySend(null)
            } else {
                trySend(HostedSeriesParser.parse(snap.id, doc)?.let { RiderSeries(it, doc["status"] == "active") })
            }
        }
        awaitClose { reg.remove() }
    }

    override suspend fun loadCampusNames(): Map<String, String> {
        val snap = firestore.collection("campusPoints").get().await()
        return FirebaseSeriesBackend.parseCampusPoints(snap.documents.map { it.id to (it.data ?: emptyMap()) }).associate { it.id to it.name }
    }

    override suspend fun leave(seriesId: String, target: LeaveTarget): HostActionResult = try {
        val t: Any = when (target) {
            LeaveTarget.AllAccepted -> "all-accepted"
            LeaveTarget.AllPending -> "all-pending"
            is LeaveTarget.Day -> mapOf("weekday" to target.weekdayId, "action" to if (target.withdraw) "withdraw" else "leave")
        }
        functions.getHttpsCallable("leaveRequest").call(mapOf("seriesId" to seriesId, "target" to t)).await()
        HostActionResult.Done
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val reason = if (e is FirebaseFunctionsException && e.code == FirebaseFunctionsException.Code.FAILED_PRECONDITION) (e.details as? Map<*, *>)?.get("reason") as? String else null
        HostActionResult.Failed(reason)
    }
}
