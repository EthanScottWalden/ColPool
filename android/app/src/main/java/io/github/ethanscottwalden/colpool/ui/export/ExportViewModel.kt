package io.github.ethanscottwalden.colpool.ui.export

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.ethanscottwalden.colpool.R
import io.github.ethanscottwalden.colpool.data.export.ExportBackend
import io.github.ethanscottwalden.colpool.data.export.ExportFailure
import io.github.ethanscottwalden.colpool.data.export.ExportFile
import io.github.ethanscottwalden.colpool.data.export.ExportFiles
import io.github.ethanscottwalden.colpool.data.export.ExportOutcome
import java.time.Clock
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A finished export with the dates it was made for. Holds student emails inside the file. */
data class ExportShown(val from: LocalDate, val to: LocalDate, val file: ExportFile)

data class ExportUiState(
    val from: LocalDate,
    val to: LocalDate,
    /** The staff account's own email (shown on screen only). */
    val email: String? = null,
    val busy: Boolean = false,
    val result: ExportShown? = null,
    @StringRes val errorText: Int? = null,
    /** Content URI of the saved file, set until the screen has opened the share sheet. */
    val shareUri: String? = null,
) {
    override fun toString(): String = "ExportUiState(redacted)"
}

/** Export Carpool Data (US-17). Only calls the `exportTrips` callable; nothing is written to Firestore. */
class ExportViewModel(
    private val backend: ExportBackend,
    private val files: ExportFiles,
    private val clock: Clock = Clock.systemUTC(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    // Bumped by start and reset: an answer that arrives after a log out is dropped.
    private var generation = 0
    private val _state = MutableStateFlow(initial(withEmail = false))
    val state: StateFlow<ExportUiState> = _state.asStateFlow()

    private fun initial(withEmail: Boolean): ExportUiState {
        val today = ExportRules.today(clock)
        return ExportUiState(from = ExportRules.defaultFrom(today), to = today, email = if (withEmail) backend.accountEmail() else null)
    }

    /** The staff screen opened: fresh default dates (this month to today, Pacific) and the account email. */
    fun start() {
        generation++
        // A file left in the cache by a killed process goes now.
        files.clear()
        _state.value = initial(withEmail = true)
    }

    /** The current Pacific date, for the pickers. */
    fun today(): LocalDate = ExportRules.today(clock)

    fun setFrom(date: LocalDate) = changeDates { it.copy(from = date) }

    fun setTo(date: LocalDate) = changeDates { it.copy(to = date) }

    // A new date forgets the old result and error, so a summary never sits next to other dates. Ignored while an export runs.
    private fun changeDates(change: (ExportUiState) -> ExportUiState) = _state.update {
        if (it.busy) it else change(it).copy(result = null, errorText = null, shareUri = null)
    }

    fun generate() {
        val s = _state.value
        if (s.busy) return
        if (s.from.isAfter(s.to)) {
            _state.update { it.copy(result = null, shareUri = null, errorText = R.string.export_error_range) }
            return
        }
        _state.update { it.copy(busy = true, result = null, errorText = null, shareUri = null) }
        val (from, to) = s.from to s.to
        val mine = generation
        viewModelScope.launch {
            val outcome = try {
                backend.export(from.toString(), to.toString())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ExportOutcome.Failed(ExportFailure.Unknown)
            }
            if (mine != generation) return@launch
            _state.update {
                // Dates can't change while busy, so this is still the export that was asked for.
                when (outcome) {
                    is ExportOutcome.Success -> it.copy(busy = false, result = ExportShown(from, to, outcome.file))
                    is ExportOutcome.Failed -> it.copy(busy = false, errorText = failureText(outcome.reason))
                }
            }
        }
    }

    /** Saves the file and asks the screen to open the share sheet. */
    fun share() {
        val s = _state.value
        val shown = s.result ?: return
        if (s.busy) return
        _state.update { it.copy(busy = true, errorText = null) }
        val mine = generation
        viewModelScope.launch {
            val uri = try {
                withContext(io) { files.save(shown.file.fileName, shown.file.csv) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (mine != generation) {
                files.clear()
                return@launch
            }
            _state.update {
                if (uri == null) it.copy(busy = false, errorText = R.string.export_error_share) else it.copy(busy = false, shareUri = uri)
            }
        }
    }

    /** The screen opened the share sheet for [ExportUiState.shareUri]. */
    fun shareHandled() = _state.update { it.copy(shareUri = null) }

    /** Log out or leaving the staff screen: forget everything and delete the saved file. */
    fun reset() {
        generation++
        files.clear()
        _state.value = initial(withEmail = false)
    }

    companion object {
        @StringRes
        fun failureText(reason: ExportFailure): Int = when (reason) {
            ExportFailure.DateInvalid -> R.string.export_error_date_invalid
            ExportFailure.RangeStartAfterEnd -> R.string.export_error_range
            ExportFailure.RangeEndAfterToday -> R.string.export_error_future
            ExportFailure.InstitutionOnly -> R.string.export_error_institution
            ExportFailure.Network -> R.string.export_error_network
            ExportFailure.Unknown -> R.string.export_error_unknown
        }
    }
}
