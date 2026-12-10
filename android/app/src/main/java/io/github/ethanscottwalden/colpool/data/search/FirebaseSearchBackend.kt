package io.github.ethanscottwalden.colpool.data.search

import com.google.firebase.firestore.FirebaseFirestore
import io.github.ethanscottwalden.colpool.data.model.ProfileOptions
import io.github.ethanscottwalden.colpool.data.requests.IncomingRequestParser
import io.github.ethanscottwalden.colpool.data.series.HostedSeries
import io.github.ethanscottwalden.colpool.data.series.HostedSeriesParser
import io.github.ethanscottwalden.colpool.data.session.FirebaseOnboardingBackend
import io.github.ethanscottwalden.colpool.data.session.await
import kotlin.coroutines.cancellation.CancellationException

class FirebaseSearchBackend(
    private val firestore: FirebaseFirestore,
    private val uid: () -> String?,
) : SearchBackend {

    override fun currentUid(): String? = uid()

    override suspend fun searchSeries(weekdayIds: List<String>): List<HostedSeries> {
        if (weekdayIds.isEmpty()) return emptyList()
        val snap = firestore.collection("series")
            .whereEqualTo("status", "active")
            .whereArrayContainsAny("openWeekdays", weekdayIds)
            .get().await()
        return snap.documents.mapNotNull { HostedSeriesParser.parse(it.id, it.data ?: emptyMap()) }
    }

    override suspend fun loadStartingPoint(): GeoPoint? {
        val me = uid() ?: error("Not signed in")
        val doc = firestore.collection("privateDetails").document(me).get().await()
        return parseStartingPoint(doc.data)
    }

    override suspend fun loadRequestedSeriesIds(): Set<String> {
        val me = uid() ?: error("Not signed in")
        val snap = firestore.collection("requests").whereEqualTo("riderId", me).get().await()
        return snap.documents.mapNotNull { it.getString("seriesId") ?: it.id.substringBefore('_').ifEmpty { null } }.toSet()
    }

    override suspend fun loadCommitments(): List<Commitment> {
        val me = uid() ?: error("Not signed in")
        val hosted = firestore.collection("series").whereEqualTo("hostId", me).whereEqualTo("status", "active").get().await()
        val out = hosted.documents.mapNotNull { parseCommitment(it.data, null) }.toMutableList()
        val requests = firestore.collection("requests").whereEqualTo("riderId", me).get().await()
        val acceptedBySeries = requests.documents
            .mapNotNull { IncomingRequestParser.parse(it.id, it.data ?: emptyMap()) }
            .associate { r -> r.seriesId to r.days.filter { it.status == "accepted" }.map { it.weekdayId }.toSet() }
            .filterValues { it.isNotEmpty() }
        for ((seriesId, days) in acceptedBySeries) {
            val doc = firestore.collection("series").document(seriesId).get().await().data
            parseCommitment(doc, days)?.let { out += it }
        }
        return out
    }

    override suspend fun loadHostFields(hostId: String): HostMatchFields? = try {
        parseHostFields(firestore.collection("profiles").document(hostId).get().await().data)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    override suspend fun loadOptions(): ProfileOptions {
        val snap = firestore.collection("options").document("profile").get().await()
        return FirebaseOnboardingBackend.parseOptions(snap.data ?: error("options/profile is missing"))
    }

    companion object {
        /**
         * A commitment from a `series` document: its [only] weekdays (or all of them when null). Null when the series is not active
         * or the document lacks weekdays or dates.
         */
        fun parseCommitment(doc: Map<String, Any?>?, only: Set<String>?): Commitment? {
            if (doc == null || doc["status"] != "active") return null
            val days = (doc["weekdays"] as? List<*>).orEmpty().filterIsInstance<String>().toSet().let { if (only == null) it else it intersect only }
            val start = doc["startDate"] as? String ?: return null
            val end = doc["endDate"] as? String ?: return null
            return if (days.isEmpty()) null else Commitment(days, start, end)
        }

        /** Only the names and the match fields are taken from the profile document. */
        fun parseHostFields(doc: Map<String, Any?>?): HostMatchFields? {
            if (doc == null) return null
            return HostMatchFields(
                firstName = (doc["firstName"] as? String)?.trim()?.ifEmpty { null },
                lastName = (doc["lastName"] as? String)?.trim()?.ifEmpty { null },
                year = doc["year"] as? String,
                major = doc["major"] as? String,
                interests = (doc["interests"] as? List<*>).orEmpty().filterIsInstance<String>(),
                traits = (doc["traits"] as? List<*>).orEmpty().filterIsInstance<String>(),
            )
        }

        /** `startingAddress.{lat,lng}` as a point, or null when either is missing or not a valid coordinate. */
        fun parseStartingPoint(doc: Map<String, Any?>?): GeoPoint? {
            val a = doc?.get("startingAddress") as? Map<*, *> ?: return null
            val lat = (a["lat"] as? Number)?.toDouble() ?: return null
            val lng = (a["lng"] as? Number)?.toDouble() ?: return null
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
            return GeoPoint(lat, lng)
        }
    }
}
