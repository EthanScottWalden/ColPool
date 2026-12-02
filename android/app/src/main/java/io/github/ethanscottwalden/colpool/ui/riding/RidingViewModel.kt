package io.github.ethanscottwalden.colpool.ui.riding

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.ethanscottwalden.colpool.data.model.ProfileOptions
import io.github.ethanscottwalden.colpool.data.requests.HostActionResult
import io.github.ethanscottwalden.colpool.data.requests.HostProfile
import io.github.ethanscottwalden.colpool.data.requests.IncomingRequest
import io.github.ethanscottwalden.colpool.data.requests.PeopleReader
import io.github.ethanscottwalden.colpool.data.requests.RequestsUpdate
import io.github.ethanscottwalden.colpool.data.riding.LeaveTarget
import io.github.ethanscottwalden.colpool.data.riding.RiderSeries
import io.github.ethanscottwalden.colpool.data.riding.RidingBackend
import io.github.ethanscottwalden.colpool.ui.hosting.RequesterProfileState
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class RidingLoad { Loading, Loaded, Failed }

data class RidingUiState(
    val load: RidingLoad = RidingLoad.Loading,
    /** This rider's requests, newest first (what the listener last said). */
    val requests: List<IncomingRequest> = emptyList(),
    /** Series id to the series; a null value means it can't be read. */
    val series: Map<String, RiderSeries?> = emptyMap(),
    val campusNames: Map<String, String> = emptyMap(),
    /** Uid to the profile that was read; null when unreadable. */
    val names: Map<String, HostProfile?> = emptyMap(),
    val options: ProfileOptions = ProfileOptions(),
    /** The signed-in rider's uid (left out of "People on [day]"). */
    val me: String? = null,
    /** The open request id. */
    val openedId: String? = null,
    val activeDay: SeriesWeekday? = null,
    /** Weekday id to the rider ids on that day's roster, for accepted days of the open request only. A denied or missing roster is empty. */
    val rosters: Map<String, List<String>> = emptyMap(),
    val confirm: RideConfirm? = null,
    val busy: Boolean = false,
    @StringRes val errorText: Int? = null,
    /** The profile that is open (host or co-rider). */
    val profile: RequesterProfileState? = null,
) {
    /** The requests to list. */
    val items: List<RideItem> get() = RidingRules.listed(requests, series)
    val selected: RideItem? get() = items.firstOrNull { it.request.id == openedId }
    override fun toString(): String = "RidingUiState(redacted)"
}

/** The Riding tab and Request Details (US-12, US-13, US-14). Read-only; leave and withdraw are callables and the live listeners show the result. */
class RidingViewModel(private val backend: RidingBackend, private val people: PeopleReader) : ViewModel() {
    private val _state = MutableStateFlow(RidingUiState())
    val state: StateFlow<RidingUiState> = _state.asStateFlow()
    private var requestsJob: Job? = null
    private val seriesJobs = mutableMapOf<String, Job>()
    private val rosterJobs = mutableMapOf<String, Job>()
    private val inFlight = mutableSetOf<String>()
    private val readJobs = mutableSetOf<Job>()
    private var profileJob: Job? = null
    private var actionJob: Job? = null

    /** Starts the listeners (once; [retry] restarts them). */
    fun start() {
        if (requestsJob?.isActive == true) return
        _state.update { it.copy(me = backend.currentUid()) }
        requestsJob = viewModelScope.launch {
            if (_state.value.campusNames.isEmpty()) {
                try {
                    val names = backend.loadCampusNames()
                    _state.update { it.copy(campusNames = names) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Timelines fall back to a neutral campus label.
                }
            }
            try {
                backend.observeMyRequests().collect { u ->
                    when (u) {
                        is RequestsUpdate.Loaded -> {
                            _state.update { it.copy(requests = u.requests, load = RidingLoad.Loaded) }
                            syncSeries(u.requests)
                            refresh()
                        }
                        RequestsUpdate.Failed -> _state.update { it.copy(load = RidingLoad.Failed) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(load = RidingLoad.Failed) }
            }
        }
    }

    fun retry() {
        requestsJob?.cancel()
        requestsJob = null
        _state.update { it.copy(load = RidingLoad.Loading) }
        start()
    }

    /** One listener per series the rider has asked about. */
    private fun syncSeries(requests: List<IncomingRequest>) {
        val ids = requests.map { it.seriesId }.toSet()
        (seriesJobs.keys - ids).forEach { seriesJobs.remove(it)?.cancel() }
        _state.update { s -> s.copy(series = s.series.filterKeys { it in ids }) }
        ids.filter { seriesJobs[it]?.isActive != true }.forEach { id ->
            seriesJobs[id] = viewModelScope.launch {
                try {
                    backend.observeSeries(id).collect { rs ->
                        _state.update { it.copy(series = it.series + (id to rs)) }
                        refresh()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _state.update { it.copy(series = it.series + (id to null)) }
                }
            }
        }
    }

    /** After any update: close a request that is no longer listed (no live day, or the series ended), keep the day valid, listen to the rosters of accepted days and read names. */
    private fun refresh() {
        val s = _state.value
        val host = s.items.mapNotNull { it.series.hostId.takeIf { h -> h.isNotBlank() } }
        loadNames(host)
        if (s.openedId == null) return
        val sel = s.selected
        if (sel == null) {
            close()
            return
        }
        val requested = RidingRules.days(sel.request).map { it.first }
        if (s.activeDay == null || s.activeDay !in requested) {
            _state.update { it.copy(activeDay = (RidingRules.liveDays(sel.request).firstOrNull() ?: requested.firstOrNull())) }
        }
        syncRosters(sel)
    }

    /** Rosters are read for accepted days only: the Rules deny a roster read for a pending day. */
    private fun syncRosters(sel: RideItem) {
        val sid = sel.request.seriesId
        val want = RidingRules.acceptedDays(sel.request).map { it.id }.toSet()
        rosterJobs.keys.filter { it.substringBefore('/') != sid || it.substringAfter('/') !in want }.forEach { rosterJobs.remove(it)?.cancel() }
        _state.update { s -> s.copy(rosters = s.rosters.filterKeys { it in want }) }
        want.filter { rosterJobs["$sid/$it"]?.isActive != true }.forEach { wd ->
            rosterJobs["$sid/$wd"] = viewModelScope.launch {
                try {
                    people.observeRoster(sid, wd).collect { ids ->
                        _state.update { it.copy(rosters = it.rosters + (wd to ids.orEmpty())) }
                        if (ids != null) loadNames(ids)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _state.update { it.copy(rosters = it.rosters + (wd to emptyList())) }
                }
            }
        }
    }

    /** Reads profiles not read yet. A failed read is not kept, so the next update tries again. */
    private fun loadNames(uids: List<String>) {
        uids.filter { _state.value.names[it] == null && inFlight.add(it) }.forEach { uid ->
            val job = viewModelScope.launch {
                try {
                    people.loadProfile(uid)?.let { p -> _state.update { it.copy(names = it.names + (uid to p)) } }
                } finally {
                    inFlight.remove(uid)
                }
            }
            readJobs += job
            job.invokeOnCompletion { readJobs.remove(job) }
        }
    }

    fun open(requestId: String) {
        val item = _state.value.items.firstOrNull { it.request.id == requestId } ?: return
        _state.update { it.copy(openedId = requestId, activeDay = null, rosters = emptyMap(), confirm = null, errorText = null) }
        refresh()
        _state.value.selected ?: return
        if (_state.value.activeDay == null) _state.update { it.copy(activeDay = RidingRules.liveDays(item.request).firstOrNull()) }
    }

    /** Back to the Riding list. */
    fun close() {
        rosterJobs.values.forEach { it.cancel() }
        rosterJobs.clear()
        actionJob?.cancel()
        profileJob?.cancel()
        _state.update { it.copy(openedId = null, activeDay = null, rosters = emptyMap(), confirm = null, busy = false, errorText = null, profile = null) }
    }

    /** A chip chooses which day "People on [day]" and the schedule show. Only requested days can be chosen. */
    fun selectDay(w: SeriesWeekday) = _state.update { s ->
        if (s.selected?.let { sel -> RidingRules.days(sel.request).any { it.first == w } } == true) s.copy(activeDay = w) else s
    }

    fun askLeave(w: SeriesWeekday) = ask(RideConfirm.Leave(w))
    fun askWithdraw(w: SeriesWeekday) = ask(RideConfirm.Withdraw(w))
    fun askLeaveAll() = ask(RideConfirm.LeaveAll)
    fun askWithdrawAll() = ask(RideConfirm.WithdrawAll)

    private fun ask(c: RideConfirm) = _state.update { if (it.busy) it else it.copy(confirm = c, errorText = null) }

    fun dismissConfirm() = _state.update { if (it.busy) it else it.copy(confirm = null) }

    fun dismissError() = _state.update { it.copy(errorText = null) }

    /** Runs the confirmed action. One call at a time: a second tap while one runs does nothing. */
    fun confirm() {
        val s = _state.value
        val c = s.confirm ?: return
        val item = s.selected ?: return
        if (s.busy) return
        _state.update { it.copy(busy = true, errorText = null) }
        actionJob = viewModelScope.launch {
            val result = try {
                run(c, item)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                HostActionResult.Failed(null)
            }
            _state.update { it.copy(busy = false, confirm = null, errorText = (result as? HostActionResult.Failed)?.let { f -> RidingRules.errorText(f.reason) }) }
        }
    }

    private suspend fun run(c: RideConfirm, item: RideItem): HostActionResult {
        val sid = item.request.seriesId
        return when (c) {
            is RideConfirm.Leave -> backend.leave(sid, LeaveTarget.Day(c.weekday.id, withdraw = false))
            is RideConfirm.Withdraw -> backend.leave(sid, LeaveTarget.Day(c.weekday.id, withdraw = true))
            // ADR 0014 "all" does both leave and withdraw. When only one kind is live it is exactly this action: one call, one
            // notification. When both are live it would do too much, so the action runs as single-day calls and stops at the first refusal.
            RideConfirm.LeaveAll -> bulk(sid, RidingRules.acceptedDays(item.request), withdraw = false, onlyKind = RidingRules.pendingDays(item.request).isEmpty())
            RideConfirm.WithdrawAll -> bulk(sid, RidingRules.pendingDays(item.request), withdraw = true, onlyKind = RidingRules.acceptedDays(item.request).isEmpty())
        }
    }

    private suspend fun bulk(seriesId: String, days: List<SeriesWeekday>, withdraw: Boolean, onlyKind: Boolean): HostActionResult {
        if (days.isEmpty()) return HostActionResult.Done
        if (onlyKind) return backend.leave(seriesId, LeaveTarget.All)
        for (d in days) {
            val r = backend.leave(seriesId, LeaveTarget.Day(d.id, withdraw))
            if (r is HostActionResult.Failed) return r
        }
        return HostActionResult.Done
    }

    /** Opens the host's or a co-rider's profile (only reachable from "People on [day]"). */
    fun openProfile(uid: String) {
        _state.update { it.copy(profile = RequesterProfileState(uid, it.names[uid], it.names.containsKey(uid))) }
        profileJob?.cancel()
        profileJob = viewModelScope.launch {
            if (_state.value.options.genders.isEmpty()) {
                try {
                    val o = people.loadOptions()
                    _state.update { it.copy(options = o) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Optional fields without labels are skipped.
                }
            }
            val p = people.loadProfile(uid)
            _state.update { s ->
                if (s.profile?.riderId == uid) s.copy(profile = RequesterProfileState(uid, p, true), names = if (p != null) s.names + (uid to p) else s.names) else s
            }
        }
    }

    fun closeProfile() = _state.update { it.copy(profile = null) }

    /** Stops listening and forgets everything (logging out, or leaving the student shell). */
    fun reset() {
        requestsJob?.cancel()
        requestsJob = null
        seriesJobs.values.forEach { it.cancel() }
        seriesJobs.clear()
        rosterJobs.values.forEach { it.cancel() }
        rosterJobs.clear()
        actionJob?.cancel()
        profileJob?.cancel()
        readJobs.toList().forEach { it.cancel() }
        readJobs.clear()
        inFlight.clear()
        _state.value = RidingUiState()
    }
}
