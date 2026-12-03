package io.github.ethanscottwalden.colpool.data.export

import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import io.github.ethanscottwalden.colpool.data.session.await
import kotlin.coroutines.cancellation.CancellationException

class FirebaseExportBackend(
    private val functions: FirebaseFunctions,
    private val email: () -> String?,
) : ExportBackend {

    override suspend fun export(from: String, to: String): ExportOutcome = try {
        val res = functions.getHttpsCallable("exportTrips").call(mapOf("from" to from, "to" to to)).await()
        parse(res.getData())?.let { ExportOutcome.Success(it) } ?: ExportOutcome.Failed(ExportFailure.Unknown)
    } catch (e: CancellationException) {
        throw e
    } catch (e: FirebaseFunctionsException) {
        ExportOutcome.Failed(mapFailure(e.code.name, e.details))
    } catch (e: Exception) {
        ExportOutcome.Failed(ExportFailure.Unknown)
    }

    override fun accountEmail(): String? = email()

    companion object {
        /** `{ csv, fileName, summary: { rows, students, riderTrips, passengerMiles, vehicleMiles } }`; null when malformed. */
        fun parse(data: Any?): ExportFile? {
            val m = data as? Map<*, *> ?: return null
            val csv = m["csv"] as? String ?: return null
            val fileName = m["fileName"] as? String ?: return null
            val s = m["summary"] as? Map<*, *> ?: return null
            fun int(k: String) = (s[k] as? Number)?.toInt()
            fun dbl(k: String) = (s[k] as? Number)?.toDouble()
            return ExportFile(
                csv, fileName,
                ExportSummary(
                    rows = int("rows") ?: return null,
                    students = int("students") ?: return null,
                    riderTrips = int("riderTrips") ?: return null,
                    passengerMiles = dbl("passengerMiles") ?: return null,
                    vehicleMiles = dbl("vehicleMiles") ?: return null,
                ),
            )
        }

        /** [code] is the `FirebaseFunctionsException.Code` name. */
        fun mapFailure(code: String, details: Any?): ExportFailure {
            val reason = (details as? Map<*, *>)?.get("reason") as? String
            return when (code) {
                "INVALID_ARGUMENT" -> when (reason) {
                    "date-invalid" -> ExportFailure.DateInvalid
                    "range-start-after-end" -> ExportFailure.RangeStartAfterEnd
                    "range-end-after-today" -> ExportFailure.RangeEndAfterToday
                    else -> ExportFailure.Unknown
                }
                "PERMISSION_DENIED" -> if (reason == "institution-only") ExportFailure.InstitutionOnly else ExportFailure.Unknown
                "UNAVAILABLE", "DEADLINE_EXCEEDED" -> ExportFailure.Network
                else -> ExportFailure.Unknown
            }
        }
    }
}
