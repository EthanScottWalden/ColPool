package io.github.ethanscottwalden.colpool.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.ethanscottwalden.colpool.data.model.ProfileOptions
import io.github.ethanscottwalden.colpool.data.search.HostMatchFields
import io.github.ethanscottwalden.colpool.data.search.InMemoryPreferenceStore
import io.github.ethanscottwalden.colpool.data.search.PreferenceStore
import io.github.ethanscottwalden.colpool.data.search.SearchBackend
import io.github.ethanscottwalden.colpool.perf.Perf
import io.github.ethanscottwalden.colpool.perf.PerfTrace
import io.github.ethanscottwalden.colpool.ui.hosting.HostingText
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday
import io.github.ethanscottwalden.colpool.ui.shell.PersonText
import java.time.Clock
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

enum class SearchLoad { Idle, Loading, Loaded, Failed }

data class SearchUiState(
    val picked: Set<SeriesWeekday> = emptySet(),
    val load: SearchLoad = SearchLoad.Idle,
    val results: List<SearchResult> = emptyList(),
    /** First names of the hosts shown (null value: not readable). */
    val hostNames: Map<String, String?> = emptyMap(),
    /** False when the rider has no starting coordinates: no distances and no ranking. */
    val hasStart: Boolean = true,
    val currentYear: Int = 0,
    /** The series whose details are open. Never shown. */
    val openedSeriesId: String? = null,
    /** True after a request was sent from the details screen: a "Request sent" banner shows until dismissed. */
    val requestSent: Boolean = false,
    /** What the rider would like in a host. Device-local; never changes order or filters (RC-20). */
    val prefs: MatchPreferences = MatchPreferences(),
    val panelOpen: Boolean = false,
    /** The predefined lists for the panel. Empty until loaded. */
    val options: ProfileOptions = ProfileOptions(),
    val optionsFailed: Boolean = false,
    /** The match fields of the hosts shown (null value: not readable, so no badge). */
    val hostFields: Map<String, HostMatchFields?> = emptyMap(),
    /** Counts the searches started by a weekday-chip tap (#50 timing). Never shown; 0 until the first one. */
    val runSeq: Int = 0,
    /** Hosts of shown results whose profile is still being read (#265). Pending is not unreadable: no name, no badge, no "unavailable" line yet. */
    val pendingHosts: Set<String> = emptySet(),
) {
    /** The match percentage for one host, or null when no preference is chosen or the host is still pending. */
    fun matchPercent(hostId: String): Int? = if (hostId in pendingHosts) null else MatchRules.percent(prefs, hostFields[hostId])

    fun isHostPending(hostId: String): Boolean = hostId in pendingHosts

    /** The host's "<first> <last>" as Series Details shows it; first name only when the last name isn't there; null when the host isn't readable. */
    fun hostFullName(hostId: String): String? {
        if (hostId in pendingHosts) return null
        val first = hostNames[hostId] ?: return null
        val last = hostFields[hostId]?.lastName
        return if (last.isNullOrBlank()) first else "$first $last"
    }

    /** "Year · Major" for a result card, from the host's option ids and the loaded lists; null when neither is set or the lists aren't loaded. Never age or gender (RC-20). */
    fun hostSubtitle(hostId: String): String? {
        if (hostId in pendingHosts) return null
        val f = hostFields[hostId] ?: return null
        return PersonText.subtitle(PersonText.label(options.years, f.year), PersonText.label(options.majors, f.major))
    }

    override fun toString(): String = "SearchUiState(redacted)"
}

/** Search (US-09): one series query, one requests list and the hosts' first names for the series shown. Read-only. */
class SearchViewModel(
    private val backend: SearchBackend,
    private val clock: Clock = Clock.systemUTC(),
    private val store: PreferenceStore = InMemoryPreferenceStore(),
    private val perf: PerfTrace = Perf.trace,
    private val nanoTime: () -> Long = System::nanoTime,
    /** How many top results have their hosts read before the list shows (tests use a smaller number). */
    private val firstResultCount: Int = FIRST_HOSTS_OF,
) : ViewModel() {
    private val _state = MutableStateFlow(SearchUiState(currentYear = HostingText.yearOf(clock)))
    val state: StateFlow<SearchUiState> = _state.asStateFlow()
    private var job: Job? = null
    private val hostCache = HashMap<String, HostMatchFields?>()
    private var prefsUid: String? = null
    private var optionsJob: Job? = null

    // #50: the run started by the latest chip tap and when it began. Only chip taps are timed, never refresh() or retry().
    private var timedSeq = 0
    private var timedStartNanos = 0L
    private var timedPending = false

    // Bumped by every run and by reset(): a run that is no longer the latest must not merge its late host reads (#265).
    private var runId = 0

    fun toggle(w: SeriesWeekday) {
        syncPrefs()
        val picked = _state.value.picked.let { if (w in it) it - w else it + w }
        _state.update { it.copy(picked = picked, requestSent = false) }
        if (picked.isEmpty()) {
            job?.cancel()
            runId++
            _state.update { it.copy(load = SearchLoad.Idle, results = emptyList(), pendingHosts = emptySet()) }
        } else {
            timedSeq = _state.value.runSeq + 1
            timedStartNanos = nanoTime()
            timedPending = true
            _state.update { it.copy(runSeq = timedSeq) }
            run(showLoading = true)
        }
    }

    /**
     * The screen drew its first frame with the results of run [seq] (#50). Logs the time from the chip tap, once per run.
     * Ignored if a newer run or a refresh took over, or the results are not the ones shown.
     */
    fun onResultsFrame(seq: Int) {
        val s = _state.value
        if (!timedPending || seq != timedSeq || s.runSeq != seq || s.load != SearchLoad.Loaded) return
        timedPending = false
        perf.event("search first-frame", null, "run" to seq.toLong(), "ms" to (nanoTime() - timedStartNanos) / 1_000_000, "results" to s.results.size.toLong(), "days" to s.picked.size.toLong())
    }

    fun retry() = run(showLoading = true)

    /** Called when the Search tab is shown again: reads fresh results without blanking the old ones. */
    fun refresh() {
        syncPrefs()
        timedPending = false // a refresh is not a timed search
        if (_state.value.picked.isNotEmpty() && _state.value.load != SearchLoad.Loading) run(showLoading = false)
    }

    fun open(id: String) = _state.update { s -> if (s.results.any { it.series.id == id }) s.copy(openedSeriesId = id) else s }

    fun close() = _state.update { it.copy(openedSeriesId = null) }

    /** A request was sent (#38): back to the list with a confirmation, and the series is gone from the fresh results (RC-16). */
    fun requestSent() {
        _state.update { it.copy(openedSeriesId = null, requestSent = true) }
        refresh()
    }

    fun dismissRequestSent() = _state.update { it.copy(requestSent = false) }

    /** Loads this account's stored preferences when the signed-in account changed. */
    private fun syncPrefs() {
        val uid = backend.currentUid()
        if (uid == prefsUid) return
        prefsUid = uid
        _state.update { it.copy(prefs = uid?.let(store::load) ?: MatchPreferences(), panelOpen = false) }
    }

    private fun setPrefs(change: (MatchPreferences) -> MatchPreferences) {
        syncPrefs()
        val next = change(_state.value.prefs)
        _state.update { it.copy(prefs = next) }
        prefsUid?.let { store.save(it, next) }
    }

    fun toggleInterest(id: String) = setPrefs { it.copy(interests = if (id in it.interests) it.interests - id else it.interests + id) }

    fun toggleTrait(id: String) = setPrefs { it.copy(traits = if (id in it.traits) it.traits - id else it.traits + id) }

    /** At most one major: choosing the chosen one again clears it. */
    fun toggleMajor(id: String) = setPrefs { it.copy(major = if (it.major == id) null else id) }

    /** At most one year: choosing the chosen one again clears it. */
    fun toggleYear(id: String) = setPrefs { it.copy(year = if (it.year == id) null else id) }

    fun clearPrefs() = setPrefs { MatchPreferences() }

    fun openPanel() {
        syncPrefs()
        _state.update { it.copy(panelOpen = true) }
        if (_state.value.options.majors.isEmpty()) loadOptions()
    }

    fun closePanel() = _state.update { it.copy(panelOpen = false) }

    fun retryOptions() = loadOptions()

    private fun loadOptions(reportFailure: Boolean = true) {
        if (optionsJob?.isActive == true) return
        _state.update { it.copy(optionsFailed = false) }
        optionsJob = viewModelScope.launch {
            try {
                val o = backend.loadOptions()
                _state.update { it.copy(options = o, optionsFailed = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (reportFailure) _state.update { it.copy(optionsFailed = true) }
            }
        }
    }

    /** Removes this account's stored preferences. Call while still signed in, as the account logs out. */
    fun clearStoredPreferences() {
        val uid = backend.currentUid() ?: prefsUid
        uid?.let(store::clear)
        _state.update { it.copy(prefs = MatchPreferences(), panelOpen = false) }
    }

    /** Forgets everything (logging out, or leaving the student shell). Stored preferences stay until [clearStoredPreferences]. */
    fun reset() {
        job?.cancel()
        job = null
        runId++
        timedPending = false
        optionsJob?.cancel()
        optionsJob = null
        hostCache.clear()
        prefsUid = null
        _state.value = SearchUiState(currentYear = HostingText.yearOf(clock))
    }

    private fun run(showLoading: Boolean) {
        job?.cancel()
        // Host profiles are re-read on every search so a host's edits show up in the match right away; the map still
        // keeps this run's successful reads so one search never fetches the same host twice.
        hostCache.clear()
        val myRun = ++runId
        val picked = _state.value.picked
        if (showLoading) _state.update { it.copy(load = SearchLoad.Loading) }
        job = viewModelScope.launch {
            try {
                val t0 = nanoTime()
                val ids = SeriesWeekday.entries.filter { it in picked }.map { it.id }
                val (series, start, requested, commitments) = coroutineScope {
                    val s = async { backend.searchSeries(ids) }
                    val p = async { backend.loadStartingPoint() }
                    val r = async { backend.loadRequestedSeriesIds() }
                    // Conflicts only grey out what the backend would refuse anyway, so a failed read shows the plain list.
                    val c = async { try { backend.loadCommitments() } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() } }
                    Quad(s.await(), p.await(), r.await(), c.await())
                }
                val t1 = nanoTime()
                val results = SearchRules.rank(series, picked, clock.instant(), backend.currentUid(), requested, start, commitments)
                val t2 = nanoTime()
                // Only the first screen's hosts are read before the list shows; the rest follow in the same job (#265). Order never uses host fields (RC-20).
                val allHosts = results.map { it.series.hostId }.distinct()
                val firstHosts = results.take(firstResultCount).map { it.series.hostId }.distinct()
                readHosts(firstHosts)
                val t3 = nanoTime()
                if (myRun != runId) return@launch
                if (timedPending && _state.value.runSeq == timedSeq) {
                    perf.event(
                        "search phases", null, "run" to timedSeq.toLong(), "readsMs" to (t1 - t0) / 1_000_000,
                        "rankMs" to (t2 - t1) / 1_000_000, "hostsMs" to (t3 - t2) / 1_000_000, "hosts" to firstHosts.size.toLong(),
                    )
                }
                val rest = allHosts - firstHosts.toSet()
                _state.update {
                    // A refresh keeps what the old list already knew about a host until the new read arrives, so names don't blink back to "loading".
                    val pending = rest.filter { h -> h !in it.hostNames }.toSet()
                    val known = allHosts.filter { h -> h !in pending }
                    it.copy(
                        load = SearchLoad.Loaded, results = results, hasStart = start != null,
                        hostNames = known.associateWith { h -> if (h in firstHosts) hostCache[h]?.firstName else it.hostNames[h] },
                        hostFields = known.associateWith { h -> if (h in firstHosts) hostCache[h] else it.hostFields[h] },
                        pendingHosts = pending,
                        currentYear = HostingText.yearOf(clock),
                        openedSeriesId = it.openedSeriesId?.takeIf { id -> results.any { r -> r.series.id == id } },
                    )
                }
                // The lists give the cards' "Year · Major" line and are reused by the preferences panel. A failed read only leaves the line out.
                if (_state.value.options.majors.isEmpty()) loadOptions(reportFailure = false)
                for (chunk in rest.chunked(REST_CHUNK)) {
                    readHosts(chunk)
                    if (myRun != runId) return@launch
                    _state.update {
                        it.copy(
                            hostNames = it.hostNames + chunk.associateWith { h -> hostCache[h]?.firstName },
                            hostFields = it.hostFields + chunk.associateWith { h -> hostCache[h] },
                            pendingHosts = it.pendingHosts - chunk.toSet(),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (myRun == runId) _state.update { it.copy(load = SearchLoad.Failed, pendingHosts = emptySet()) }
            }
        }
    }

    /** Reads these hosts' profiles in parallel into [hostCache]; an unreadable host leaves no entry. */
    private suspend fun readHosts(hosts: List<String>) {
        val missing = hosts.filter { it !in hostCache }
        coroutineScope { missing.map { h -> async { backend.loadHostFields(h)?.let { f -> hostCache[h] = f } } }.awaitAll() }
    }

    companion object {
        /** Results whose hosts are read before the list shows: about one screen of cards. */
        const val FIRST_HOSTS_OF = 8
        private const val REST_CHUNK = 20
    }
}
