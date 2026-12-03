package io.github.ethanscottwalden.colpool.data.export

/** The summary the `exportTrips` callable returns (ADR 0018). Miles are sums of the file's one-decimal values. */
data class ExportSummary(
    val rows: Int,
    val students: Int,
    val riderTrips: Int,
    val passengerMiles: Double,
    val vehicleMiles: Double,
)

/** The CSV exactly as returned (BOM and CRLF included) and its suggested file name. Contains student names and emails: never log it. */
data class ExportFile(val csv: String, val fileName: String, val summary: ExportSummary) {
    override fun toString(): String = "ExportFile(redacted)"
}

/** Why an export failed; mapped from the callable's `details.reason` (provisional strings, ADR 0018). */
enum class ExportFailure { DateInvalid, RangeStartAfterEnd, RangeEndAfterToday, InstitutionOnly, Network, Unknown }

sealed interface ExportOutcome {
    data class Success(val file: ExportFile) : ExportOutcome
    data class Failed(val reason: ExportFailure) : ExportOutcome
}

/** Calls the backend export. Read-only for the app: nothing is written to Firestore. */
interface ExportBackend {
    /** [from] and [to] are Pacific dates, `YYYY-MM-DD`, inclusive. */
    suspend fun export(from: String, to: String): ExportOutcome

    /** The signed-in account's own email, or null. */
    fun accountEmail(): String?
}

/** Where the CSV is kept for sharing. Holds student emails, so it lives in app cache and is deleted on log out. */
interface ExportFiles {
    /** Deletes older export files, writes [csv] exactly as given (UTF-8, no extra BOM) and returns a content URI string to share. */
    fun save(fileName: String, csv: String): String

    /** Deletes every export file. */
    fun clear()
}
