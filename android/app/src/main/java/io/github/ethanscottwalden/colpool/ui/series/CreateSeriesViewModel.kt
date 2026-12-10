package io.github.ethanscottwalden.colpool.ui.series

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.ethanscottwalden.colpool.data.places.SelectedAddress
import io.github.ethanscottwalden.colpool.data.series.RoutePreviewResult
import io.github.ethanscottwalden.colpool.data.series.SeriesBackend
import io.github.ethanscottwalden.colpool.data.series.SeriesError
import io.github.ethanscottwalden.colpool.ui.profile.OptionsStatus
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

val PacificZone: ZoneId = ZoneId.of("America/Los_Angeles")

/**
 * Create Series form (US-03). Continue runs the client pre-checks, then `routePreview`; success sets
 * [CreateSeriesUiState.reviewDraftId] so the screen can open Review (#31). The backend stays authoritative.
 */
class CreateSeriesViewModel(
    private val backend: SeriesBackend,
    private val todayPacific: () -> LocalDate = { LocalDate.now(PacificZone) },
) : ViewModel() {
    private val _state = MutableStateFlow(CreateSeriesUiState())
    val state: StateFlow<CreateSeriesUiState> = _state.asStateFlow()
    private var generation = 0

    /** Pacific "today": the earliest date the pickers allow. */
    fun today(): LocalDate = todayPacific()

    fun loadCampusPoints() {
        val mine = ++generation
        _state.update { it.copy(campusStatus = OptionsStatus.Loading) }
        viewModelScope.launch {
            try {
                val points = backend.loadCampusPoints()
                if (mine == generation) _state.update { it.copy(campusStatus = OptionsStatus.Loaded, campusPoints = points) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (mine == generation) _state.update { it.copy(campusStatus = OptionsStatus.Failed) }
            }
        }
    }

    /** Clears the form (opening it fresh, or after log out). */
    fun reset() {
        generation++
        _state.value = CreateSeriesUiState()
    }

    private fun edit(vararg clearPaths: String, block: (CreateSeriesUiState) -> CreateSeriesUiState) = _state.update {
        val next = block(it)
        next.copy(errors = next.errors.filterNot { e -> clearPaths.any { p -> e.path == p || e.path.startsWith("$p.") } })
    }

    fun setPickup(a: SelectedAddress) = edit("pickupSpot") { it.copy(pickup = a) }
    fun setStartDate(iso: String) = edit("startDate", "endDate", "") { it.copy(startDate = iso) }
    fun setEndDate(iso: String) = edit("endDate", "startDate", "") { it.copy(endDate = iso) }

    fun setPrice(v: String) = edit("priceDollars") { it.copy(price = v.filter { c -> c in '0'..'9' }.take(3)) }

    fun setRiders(n: Int) = edit("maxRiders") { it.copy(riders = n.coerceIn(SeriesLimits.RIDERS_MIN, SeriesLimits.RIDERS_MAX)) }

    /** Input beyond 60 characters is refused (RC-30). */
    fun setVehicle(v: String) = edit("vehicle") { if (v.length > SeriesLimits.VEHICLE_MAX) it else it.copy(vehicle = v) }

    fun toggleWeekday(w: SeriesWeekday) = edit("weekdays", "") { s ->
        if (w in s.weekdays) {
            val left = s.weekdays - w
            // Unselecting only hides the day: its times and stops stay in [days] and come back on reselect (#192).
            s.copy(
                copyNote = null,
                weekdays = left,
                activeDay = if (s.activeDay == w) SeriesWeekday.entries.firstOrNull { it in left } else s.activeDay,
            )
        } else {
            s.copy(copyNote = null, weekdays = s.weekdays + w, days = if (w in s.days) s.days else s.days + (w to DayForm()), activeDay = w)
        }
    }

    /**
     * Copies [source]'s times, campus points and stops to the other chosen days (#200). Only days the host drives are
     * targets; a day turned off (kept by #192) is never touched. Days with their own setup are not replaced until
     * [confirmCopy]: this sets [CreateSeriesUiState.pendingCopy] instead. Empty days fill in at once.
     * Returns true when the copy happened now.
     */
    fun copyDay(source: SeriesWeekday, targets: Collection<SeriesWeekday>): Boolean {
        val s = _state.value
        if (source !in s.weekdays) return false
        val chosen = s.orderedWeekdays.filter { it in targets && it != source }
        if (chosen.isEmpty()) return false
        val overwrites = chosen.filter { s.day(it).isSetUp }
        if (overwrites.isNotEmpty()) {
            _state.update { it.copy(pendingCopy = PendingCopy(source, chosen, overwrites)) }
            return false
        }
        applyCopy(source, chosen)
        return true
    }

    /** The host said yes to replacing the set-up days. */
    fun confirmCopy() {
        val p = _state.value.pendingCopy ?: return
        _state.update { it.copy(pendingCopy = null) }
        applyCopy(p.source, p.targets)
    }

    fun cancelCopy() = _state.update { it.copy(pendingCopy = null) }

    // Days are immutable values, so each target gets its own independent copy of the source (editing one never changes another).
    private fun applyCopy(source: SeriesWeekday, targets: List<SeriesWeekday>) =
        edit(*targets.map { "days.${it.id}" }.toTypedArray()) { s ->
            val from = s.day(source)
            s.copy(days = s.days + targets.map { it to from }, copyNote = CopyNote(source, targets))
        }

    fun selectDay(w: SeriesWeekday) = _state.update { if (w in it.weekdays) it.copy(activeDay = w, copyNote = null) else it }

    private fun editLeg(w: SeriesWeekday, d: Direction, clear: String, block: (LegForm) -> LegForm) {
        val base = "days.${w.id}.${d.id}"
        edit("$base.$clear") { s ->
            if (w !in s.weekdays) s else {
                val day = s.day(w)
                s.copy(days = s.days + (w to day.withLeg(d, block(day.leg(d)))))
            }
        }
    }

    fun setDepartTime(w: SeriesWeekday, d: Direction, minutes: Int) =
        editLeg(w, d, "departTime") { it.copy(departMinutes = minutes.coerceIn(0, 24 * 60 - 1)) }

    fun setCampusPoint(w: SeriesWeekday, d: Direction, id: String) =
        editLeg(w, d, "campusPointId") { if (_state.value.campusPoints.any { p -> p.id == id }) it.copy(campusPointId = id) else it }

    /** Adds a stop at the end. The 11th stop in a direction is refused. */
    fun addStop(w: SeriesWeekday, d: Direction, stop: StopForm) = editLeg(w, d, "stops") { leg ->
        if (leg.stops.size >= SeriesLimits.MAX_STOPS_PER_DIRECTION) leg
        else leg.copy(stops = leg.stops + stop.copy(minutes = stop.minutes.coerceIn(SeriesLimits.STOP_MINUTES_MIN, SeriesLimits.STOP_MINUTES_MAX)))
    }

    /** Changes the minutes at an added stop without removing it; out-of-range values are clamped to 0..120. */
    fun setStopMinutes(w: SeriesWeekday, d: Direction, index: Int, minutes: Int) = editLeg(w, d, "stops") { leg ->
        if (index !in leg.stops.indices) leg else leg.copy(
            stops = leg.stops.mapIndexed { i, st ->
                if (i == index) st.copy(minutes = minutes.coerceIn(SeriesLimits.STOP_MINUTES_MIN, SeriesLimits.STOP_MINUTES_MAX)) else st
            },
        )
    }

    /** Replaces the place and minutes of an added stop together (#247); the minutes are clamped to 0..120. */
    fun editStop(w: SeriesWeekday, d: Direction, index: Int, stop: StopForm) = editLeg(w, d, "stops") { leg ->
        if (index !in leg.stops.indices) leg else leg.copy(
            stops = leg.stops.mapIndexed { i, st ->
                if (i == index) stop.copy(minutes = stop.minutes.coerceIn(SeriesLimits.STOP_MINUTES_MIN, SeriesLimits.STOP_MINUTES_MAX)) else st
            },
        )
    }

    fun removeStop(w: SeriesWeekday, d: Direction, index: Int) = editLeg(w, d, "stops") { leg ->
        if (index !in leg.stops.indices) leg else leg.copy(stops = leg.stops.filterIndexed { i, _ -> i != index })
    }

    fun submit() {
        val s = _state.value
        if (s.submitting) return
        val local = SeriesChecks.run(s, todayPacific())
        if (local.isNotEmpty()) {
            showErrors(local)
            return
        }
        val payload = SeriesPayload.build(s)
        _state.update { it.copy(submitting = true, errors = emptyList()) }
        viewModelScope.launch {
            suspend fun call(draftId: String?) = try {
                backend.routePreview(payload, draftId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                RoutePreviewResult.Failed
            }
            val sent = s.draftId
            var result = call(sent)
            // The old draft is gone or already posted: forget it and retry once as a new draft.
            if (result == RoutePreviewResult.DraftRejected && sent != null) {
                _state.update { it.copy(draftId = null) }
                result = call(null)
            }
            when (result) {
                is RoutePreviewResult.Success -> _state.update { it.copy(submitting = false, draftId = result.draftId, reviewDraftId = result.draftId) }
                is RoutePreviewResult.Invalid -> showErrors(result.errors)
                RoutePreviewResult.Unavailable -> showErrors(listOf(SeriesError("unavailable", "")))
                RoutePreviewResult.Failed, RoutePreviewResult.DraftRejected -> showErrors(listOf(SeriesError("internal", "")))
            }
        }
    }

    /** Shows the errors and jumps the schedule card to the first weekday that has one. */
    fun showErrors(errors: List<SeriesError>) = _state.update { s ->
        val day = errors.firstNotNullOfOrNull { SeriesErrorText.weekdayOf(it.path) }?.takeIf { it in s.weekdays }
        s.copy(submitting = false, errors = errors, activeDay = day ?: s.activeDay)
    }

    /** Errors from Review (the series changed, or the backend refused it): shown on the form, which is kept. */
    fun showReviewErrors(errors: List<SeriesError>) { if (errors.isNotEmpty()) showErrors(errors) }

    /** The screen has opened Review. */
    fun consumeReview() = _state.update { it.copy(reviewDraftId = null) }
}
