package io.github.ethanscottwalden.colpool.ui.hosting

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.ethanscottwalden.colpool.data.model.ProfileOptions
import io.github.ethanscottwalden.colpool.data.requests.HostActionResult
import io.github.ethanscottwalden.colpool.data.requests.HostProfile
import io.github.ethanscottwalden.colpool.data.requests.HostRequestsBackend
import io.github.ethanscottwalden.colpool.data.requests.IncomingRequest
import io.github.ethanscottwalden.colpool.data.requests.RequestsUpdate
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A requester's profile as the host sees it. [profile] is null when it can't be read. */
data class RequesterProfileState(val riderId: String, val profile: HostProfile? = null, val loaded: Boolean = false)

/** A host action waiting for the host's confirmation sheet. */
sealed interface HostConfirm {
    val requestId: String
    val riderId: String
    val weekday: SeriesWeekday

    data class Decline(override val requestId: String, override val riderId: String, override val weekday: SeriesWeekday) : HostConfirm
    data class Remove(override val requestId: String, override val riderId: String, override val weekday: SeriesWeekday) : HostConfirm
}

data class HostRequestsUiState(
    /** Every request on the host's series (for the Hosting tab badge). */
    val all: List<IncomingRequest> = emptyList(),
    /** The open series' requests, oldest first, with at least one pending day. */
    val forSeries: List<IncomingRequest> = emptyList(),
    /** Every request on the open series, with any day statuses (for the rosters' "Rides" text and ordering). */
    val seriesRequests: List<IncomingRequest> = emptyList(),
    /** Weekday id to the rider ids on that weekday's roster (what the backend last said). */
    val rosters: Map<String, List<String>> = emptyMap(),
    /** A callable is running: every action is disabled until it ends. */
    val busy: Boolean = false,
    /** The sheet that asks the host to confirm a decline or a removal. */
    val confirm: HostConfirm? = null,
    /** The id of the series whose "Cancel this series?" sheet is open. */
    val confirmCancel: String? = null,
    /** The sheet that asks the host to confirm accepting or declining all of a request's pending days (#201). */
    val bulkConfirm: BulkConfirm? = null,
    /** What the last bulk action did, day by day, until it is dismissed. */
    val bulkResult: BulkResult? = null,
    /** The message for the last refused action, until it is dismissed. */
    @StringRes val errorText: Int? = null,
    val seriesLoaded: Boolean = false,
    /** The series listener failed; [forSeries] is the last good list, if any. */
    val seriesFailed: Boolean = false,
    /** Rider id to the profile that was read; null when unreadable. */
    val names: Map<String, HostProfile?> = emptyMap(),
    val options: ProfileOptions = ProfileOptions(),
    /** The requester whose profile is open. */
    val opened: RequesterProfileState? = null,
) {
    override fun toString(): String = "HostRequestsUiState(redacted)"
}

/** The host's incoming requests (US-07) and requester profiles (RC-01). The host actions (accept, decline, remove) are callables; the live listeners show their result (#43). */
class HostRequestsViewModel(private val backend: HostRequestsBackend) : ViewModel() {
    private val _state = MutableStateFlow(HostRequestsUiState())
    val state: StateFlow<HostRequestsUiState> = _state.asStateFlow()
    private var allJob: Job? = null
    private var seriesJob: Job? = null
    private var openedSeriesId: String? = null
    private val inFlight = mutableSetOf<String>()
    private val readJobs = mutableSetOf<Job>()
    private var profileJob: Job? = null
    private val rosterJobs = mutableMapOf<String, Job>()
    private var actionJob: Job? = null

    /** Starts the all-requests listener (once) used for the badge. */
    fun start() {
        if (allJob?.isActive == true) return
        allJob = viewModelScope.launch {
            try {
                backend.observeRequests(null).collect { u ->
                    if (u is RequestsUpdate.Loaded) _state.update { it.copy(all = u.requests) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The badge just stays as it was.
            }
        }
    }

    /** Listens to one series' requests while its details are open. */
    fun openSeries(seriesId: String) {
        if (openedSeriesId == seriesId && seriesJob?.isActive == true) return
        closeSeries()
        openedSeriesId = seriesId
        seriesJob = viewModelScope.launch {
            try {
                backend.observeRequests(seriesId).collect { u ->
                    when (u) {
                        is RequestsUpdate.Loaded -> {
                            val list = HostRequestRules.listed(u.requests, seriesId)
                            _state.update { it.copy(forSeries = list, seriesRequests = u.requests.filter { r -> r.seriesId == seriesId }, seriesLoaded = true, seriesFailed = false) }
                            loadNames(list.map { it.riderId })
                            syncRosters(seriesId, u.requests)
                        }
                        RequestsUpdate.Failed -> _state.update { it.copy(seriesLoaded = true, seriesFailed = true) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(seriesLoaded = true, seriesFailed = true) }
            }
        }
    }

    /** Restarts the open series' listener after a failure. */
    fun retrySeries() {
        val id = openedSeriesId ?: return
        seriesJob?.cancel()
        seriesJob = null
        openedSeriesId = null
        openSeries(id)
    }

    /** Accepts one pending day. The listeners show the result. */
    fun accept(requestId: String, weekday: SeriesWeekday) = perform { backend.decideDay(requestId, weekday.id, true) }

    fun askDecline(requestId: String, riderId: String, weekday: SeriesWeekday) = _state.update { if (it.busy) it else it.copy(confirm = HostConfirm.Decline(requestId, riderId, weekday), errorText = null) }

    fun askRemove(requestId: String, riderId: String, weekday: SeriesWeekday) = _state.update { if (it.busy) it else it.copy(confirm = HostConfirm.Remove(requestId, riderId, weekday), errorText = null) }

    /** Opens the accept-all or decline-all sheet for a request with two or more pending days. */
    fun askBulk(requestId: String, accept: Boolean) = _state.update { s ->
        val r = s.forSeries.firstOrNull { it.id == requestId }
        if (s.busy || r == null || !HostBulkRules.canBulk(r)) s
        else s.copy(bulkConfirm = BulkConfirm(r.id, r.riderId, accept, HostBulkRules.inOrder(HostRequestRules.pendingDays(r))), confirm = null, confirmCancel = null, errorText = null, bulkResult = null)
    }

    fun dismissBulkResult() = _state.update { it.copy(bulkResult = null) }

    /**
     * Runs the confirmed bulk action: one `decideRequestDay` per pending day, Monday first, one after the other, with
     * [HostRequestsUiState.busy] held for the whole sequence. The days are re-read from the live request first and again
     * before each call, so a day decided meanwhile is never called. A refusal on one day doesn't stop the rest.
     */
    fun confirmBulk() {
        val c = _state.value.bulkConfirm ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, errorText = null, bulkResult = null) }
        actionJob = viewModelScope.launch {
            fun pendingNow() = _state.value.seriesRequests.firstOrNull { it.id == c.requestId }?.let { HostRequestRules.pendingDays(it) }.orEmpty().toSet()
            // The days the sheet showed; any no longer pending is reported as skipped, never called.
            val outcomes = mutableListOf<Pair<SeriesWeekday, DayOutcome>>()
            for (w in HostBulkRules.inOrder(c.days)) {
                if (w !in pendingNow()) {
                    outcomes += w to DayOutcome.Skipped
                    continue
                }
                val result = try {
                    backend.decideDay(c.requestId, w.id, c.accept)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    HostActionResult.Failed(null)
                }
                outcomes += w to HostBulkRules.outcome(result)
            }
            _state.update { it.copy(busy = false, bulkConfirm = null, bulkResult = BulkResult(c.riderId, c.accept, outcomes)) }
        }
    }

    fun dismissConfirm() = _state.update { if (it.busy) it else it.copy(confirm = null, bulkConfirm = null, confirmCancel = null, errorText = if (it.confirmCancel != null) null else it.errorText) }

    /** Opens the cancel-series sheet (US-06). Nothing is called until [confirmCancelSeries]. */
    fun askCancelSeries(seriesId: String) = _state.update { if (it.busy) it else it.copy(confirmCancel = seriesId, confirm = null, errorText = null) }

    /** Runs the confirmed cancel. On success [onCancelled] runs (the screen goes back to the Hosting list); the live listener drops the series. */
    fun confirmCancelSeries(onCancelled: () -> Unit) {
        val id = _state.value.confirmCancel ?: return
        perform(onCancelled) { backend.cancelSeries(id) }
    }

    fun dismissError() = _state.update { it.copy(errorText = null) }

    /** Runs the confirmed decline or removal. */
    fun confirm() {
        val c = _state.value.confirm ?: return
        perform {
            when (c) {
                is HostConfirm.Decline -> backend.decideDay(c.requestId, c.weekday.id, false)
                is HostConfirm.Remove -> backend.removeRiderDay(c.requestId, c.weekday.id)
            }
        }
    }

    /** One call at a time: a second tap while one runs does nothing. */
    private fun perform(onDone: () -> Unit = {}, call: suspend () -> HostActionResult) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, errorText = null) }
        actionJob = viewModelScope.launch {
            val result = try {
                call()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                HostActionResult.Failed(null)
            }
            val failed = result as? HostActionResult.Failed
            // A failed cancel keeps its sheet open so the error shows where the host is looking.
            _state.update { it.copy(busy = false, confirm = null, confirmCancel = if (failed != null) it.confirmCancel else null, errorText = failed?.let { f -> HostActionRules.errorText(f.reason) }) }
            if (result is HostActionResult.Done) onDone()
        }
    }

    fun closeSeries() {
        rosterJobs.values.forEach { it.cancel() }
        rosterJobs.clear()
        actionJob?.cancel()
        seriesJob?.cancel()
        seriesJob = null
        openedSeriesId = null
        _state.update { it.copy(forSeries = emptyList(), seriesRequests = emptyList(), rosters = emptyMap(), busy = false, confirm = null, bulkConfirm = null, bulkResult = null, confirmCancel = null, errorText = null, seriesLoaded = false, seriesFailed = false, opened = null) }
    }

    /**
     * Listens to the roster of each weekday that has an accepted rider. A roster that can't be read ends its listener
     * (no roster doc yet); the next requests update tries again, which also picks up a roster the first accept creates.
     */
    private fun syncRosters(seriesId: String, requests: List<IncomingRequest>) {
        val weekdays = requests.filter { it.seriesId == seriesId }.flatMap { r -> r.days.filter { HostRequestRules.status(it.status) == DayStatus.Accepted }.map { it.weekdayId } }.toSet()
        weekdays.filter { SeriesWeekday.fromId(it) != null && rosterJobs[it]?.isActive != true }.forEach { wd ->
            rosterJobs[wd] = viewModelScope.launch {
                try {
                    backend.observeRoster(seriesId, wd).collect { ids ->
                        if (ids != null) {
                            _state.update { it.copy(rosters = it.rosters + (wd to ids)) }
                            loadNames(ids)
                        } else {
                            _state.update { it.copy(rosters = it.rosters - wd) }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _state.update { it.copy(rosters = it.rosters - wd) }
                }
            }
        }
    }

    /** Reads names not read yet. A failed read is not kept, so the next update tries again. */
    private fun loadNames(riderIds: List<String>) {
        riderIds.filter { _state.value.names[it] == null && inFlight.add(it) }.forEach { rider ->
            val job = viewModelScope.launch {
                try {
                    backend.loadRequesterProfile(rider)?.let { p -> _state.update { it.copy(names = it.names + (rider to p)) } }
                } finally {
                    inFlight.remove(rider)
                }
            }
            readJobs += job
            job.invokeOnCompletion { readJobs.remove(job) }
        }
    }

    /** Opens the requester's profile (only reachable from a request row). */
    fun openProfile(riderId: String) {
        _state.update { it.copy(opened = RequesterProfileState(riderId, it.names[riderId], it.names.containsKey(riderId))) }
        profileJob?.cancel()
        profileJob = viewModelScope.launch {
            if (_state.value.options.genders.isEmpty()) {
                try {
                    val o = backend.loadOptions()
                    _state.update { it.copy(options = o) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Optional fields without labels are skipped.
                }
            }
            val p = backend.loadRequesterProfile(riderId)
            _state.update { s ->
                if (s.opened?.riderId == riderId) s.copy(opened = RequesterProfileState(riderId, p, true), names = if (p != null) s.names + (riderId to p) else s.names) else s
            }
        }
    }

    fun closeProfile() = _state.update { it.copy(opened = null) }

    /** Stops listening and forgets everything (logging out, or leaving the student shell). */
    fun reset() {
        allJob?.cancel()
        seriesJob?.cancel()
        rosterJobs.values.forEach { it.cancel() }
        rosterJobs.clear()
        actionJob?.cancel()
        allJob = null
        seriesJob = null
        openedSeriesId = null
        readJobs.toList().forEach { it.cancel() }
        readJobs.clear()
        inFlight.clear()
        profileJob?.cancel()
        profileJob = null
        _state.value = HostRequestsUiState()
    }
}
