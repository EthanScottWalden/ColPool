package io.github.ethanscottwalden.colpool.data.requests

import com.google.firebase.firestore.FirebaseFirestore
import io.github.ethanscottwalden.colpool.data.model.ProfileOptions
import io.github.ethanscottwalden.colpool.data.session.FirebaseOnboardingBackend
import io.github.ethanscottwalden.colpool.data.session.await
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * The reads both the host's and the rider's screens share: a weekday's roster, a person's public profile and the option labels.
 * Read-only; split out of the host backend (#45) so rider code never gets the host's callables.
 */
interface PeopleReader {
    /** Live read of one weekday's roster (rider ids only). Emits null when it can't be read (no roster yet, or access ended); the flow then ends. */
    fun observeRoster(seriesId: String, weekdayId: String): Flow<List<String>?>

    /** A person's public profile, or null when it can't be read (access ended). Never throws except cancellation. */
    suspend fun loadProfile(uid: String): HostProfile?

    /** The predefined lists that turn stored ids into labels. Throws on failure. */
    suspend fun loadOptions(): ProfileOptions
}

class FirebasePeopleReader(private val firestore: FirebaseFirestore) : PeopleReader {
    override fun observeRoster(seriesId: String, weekdayId: String): Flow<List<String>?> = callbackFlow {
        val reg = firestore.collection("series").document(seriesId).collection("rosters").document(weekdayId).addSnapshotListener { snap, err ->
            if (err != null || snap == null || !snap.exists()) {
                trySend(null)
                close()
            } else {
                trySend((snap.get("riderIds") as? List<*>)?.filterIsInstance<String>().orEmpty())
            }
        }
        awaitClose { reg.remove() }
    }

    override suspend fun loadProfile(uid: String): HostProfile? = try {
        FirebaseRequestBackend.parseHostProfile(firestore.collection("profiles").document(uid).get().await().data)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    override suspend fun loadOptions(): ProfileOptions {
        val snap = firestore.collection("options").document("profile").get().await()
        return FirebaseOnboardingBackend.parseOptions(snap.data ?: error("options/profile is missing"))
    }
}
