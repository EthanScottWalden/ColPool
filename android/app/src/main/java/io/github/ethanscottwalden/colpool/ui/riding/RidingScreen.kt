package io.github.ethanscottwalden.colpool.ui.riding

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ethanscottwalden.colpool.R
import io.github.ethanscottwalden.colpool.ui.shell.EmptyState
import io.github.ethanscottwalden.colpool.ui.shell.NavIcons
import io.github.ethanscottwalden.colpool.ui.shell.PersonAvatar
import io.github.ethanscottwalden.colpool.ui.shell.Quiet
import io.github.ethanscottwalden.colpool.ui.shell.PersonText
import io.github.ethanscottwalden.colpool.data.requests.HostProfile
import io.github.ethanscottwalden.colpool.data.series.DraftLeg
import io.github.ethanscottwalden.colpool.ui.hosting.DayStatus
import io.github.ethanscottwalden.colpool.ui.hosting.Header
import io.github.ethanscottwalden.colpool.ui.hosting.HostingText
import io.github.ethanscottwalden.colpool.ui.hosting.RequesterProfileContent
import io.github.ethanscottwalden.colpool.ui.series.DayChip
import io.github.ethanscottwalden.colpool.ui.series.VehicleLine
import io.github.ethanscottwalden.colpool.ui.series.Direction
import io.github.ethanscottwalden.colpool.ui.series.DirectionCard
import io.github.ethanscottwalden.colpool.ui.series.Fact
import io.github.ethanscottwalden.colpool.ui.series.ReviewCards
import io.github.ethanscottwalden.colpool.ui.series.ReviewFormat
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday

object RidingTags {
    const val Empty = "riding_empty"
    const val NextStep = "riding_next_step"
    const val Retry = "riding_retry"
    const val Loading = "riding_loading"
    const val Failed = "riding_failed"
    const val Back = "riding_details_back"
    const val Progress = "riding_progress"
    const val Error = "riding_error"
    const val ErrorDismiss = "riding_error_dismiss"
    const val Scrim = "riding_sheet_scrim"
    const val Sheet = "riding_sheet"
    const val SheetConfirm = "riding_sheet_confirm"
    const val SheetKeep = "riding_sheet_keep"
    const val LeaveAll = "riding_leave_all"
    const val WithdrawAll = "riding_withdraw_all"
    const val StatusCard = "riding_status_card"
    const val PeopleNote = "riding_people_note"
    fun row(requestId: String) = "riding_row_$requestId"
    fun day(w: SeriesWeekday) = "riding_day_${w.id}"
    fun leave(w: SeriesWeekday) = "riding_leave_${w.id}"
    fun withdraw(w: SeriesWeekday) = "riding_withdraw_${w.id}"
    fun dayStatus(w: SeriesWeekday) = "riding_day_status_${w.id}"
    fun person(uid: String) = "riding_person_$uid"
    fun profile(uid: String) = "riding_profile_$uid"
}

class RidingActions(
    val onOpen: (requestId: String) -> Unit = {},
    val onRetry: () -> Unit = {},
    val onBack: () -> Unit = {},
    val onSelectDay: (SeriesWeekday) -> Unit = {},
    val onAskLeave: (SeriesWeekday) -> Unit = {},
    val onAskWithdraw: (SeriesWeekday) -> Unit = {},
    val onAskLeaveAll: () -> Unit = {},
    val onAskWithdrawAll: () -> Unit = {},
    val onConfirm: () -> Unit = {},
    val onDismissConfirm: () -> Unit = {},
    val onDismissError: () -> Unit = {},
    /** Opens a profile; the argument is the uid (never shown). */
    val onOpenProfile: (String) -> Unit = {},
)

/** Stateful Riding tab. */
@Composable
fun RidingTab(viewModel: RidingViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    RidingListContent(state, RidingActions(onOpen = viewModel::open, onRetry = viewModel::retry), modifier)
}

/** Stateful Request Details (and the profile opened from it). */
@Composable
fun RequestDetailsScreen(viewModel: RidingViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val profile = state.profile
    if (profile != null) {
        BackHandler { viewModel.closeProfile() }
        val title = stringResource(if (profile.riderId == state.selected?.series?.hostId) R.string.riding_profile_host else R.string.riding_profile_rider)
        RequesterProfileContent(profile, state.options, viewModel::closeProfile, modifier, title)
        return
    }
    BackHandler { viewModel.close() }
    RequestDetailsContent(
        state,
        RidingActions(
            onBack = viewModel::close, onSelectDay = viewModel::selectDay, onAskLeave = viewModel::askLeave, onAskWithdraw = viewModel::askWithdraw,
            onAskLeaveAll = viewModel::askLeaveAll, onAskWithdrawAll = viewModel::askWithdrawAll, onConfirm = viewModel::confirm,
            onDismissConfirm = viewModel::dismissConfirm, onDismissError = viewModel::dismissError, onOpenProfile = viewModel::openProfile,
        ),
        modifier,
    )
}

private fun initials(p: HostProfile?): String = PersonText.initials(p?.firstName, p?.lastName)

private fun fullName(p: HostProfile?): String? = p?.let { "${it.firstName} ${it.lastName}" }

@Composable
private fun StandingPill(status: RideStanding, modifier: Modifier = Modifier) {
    val ok = status == RideStanding.Accepted
    val partly = status == RideStanding.Partly
    Surface(
        modifier, shape = RoundedCornerShape(50), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        color = if (ok) MaterialTheme.colorScheme.secondary else if (partly) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            stringResource(RidingRules.standingText(status)), Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge,
            color = if (ok) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun StatusPill(status: DayStatus, modifier: Modifier = Modifier) {
    val res = LocalContext.current.resources
    val ok = status == DayStatus.Accepted
    Surface(
        modifier, shape = RoundedCornerShape(50), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        color = if (ok) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            RidingRules.label(res, status), Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge,
            color = if (ok) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun RidingListContent(state: RidingUiState, actions: RidingActions, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Header(stringResource(R.string.tab_riding))
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.riding_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val items = state.items
                when {
                    state.load == RidingLoad.Loading -> Row(Modifier.fillMaxWidth().padding(24.dp).testTag(RidingTags.Loading), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.riding_loading), style = MaterialTheme.typography.bodyMedium)
                    }
                    state.load == RidingLoad.Failed && items.isEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.riding_load_failed), Modifier.testTag(RidingTags.Failed).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyLarge)
                        Button(onClick = actions.onRetry, modifier = Modifier.sizeIn(minHeight = 48.dp).testTag(RidingTags.Retry)) { Text(stringResource(R.string.hosting_retry)) }
                    }
                    items.isEmpty() -> EmptyState(NavIcons.Riding, stringResource(R.string.riding_empty_title), stringResource(R.string.riding_empty_body), RidingTags.Empty)
                    else -> items.forEach { RideRow(it, state, actions) }
                }
            }
        }
    }
}

@Composable
private fun RideRow(item: RideItem, state: RidingUiState, actions: RidingActions) {
    val res = LocalContext.current.resources
    val r = item.request
    val host = state.names[item.series.hostId]
    val hostName = fullName(host) ?: stringResource(R.string.details_host_unknown)
    Surface(
        onClick = { actions.onOpen(r.id) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(RidingTags.row(r.id)),
        color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(RidingRules.liveDaysText(res, r), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                StandingPill(RidingRules.standing(r))
            }
            Text(item.series.pickupName, style = MaterialTheme.typography.bodyLarge)
            Text(RidingRules.summary(res, r), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                PersonAvatar(initials(host))
                Column {
                    Text(hostName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.riding_host_line, HostingText.price(res, item.series.priceDollars)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun RequestDetailsContent(state: RidingUiState, actions: RidingActions, modifier: Modifier = Modifier) {
    val item = state.selected
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            // The sheet hides what is behind it from accessibility.
            Column(Modifier.fillMaxSize().then(if (state.confirm != null) Modifier.clearAndSetSemantics {} else Modifier)) {
                Header(stringResource(R.string.riding_details_title), actions.onBack, RidingTags.Back)
                StatusBar(state, actions.onDismissError)
                if (item != null) Details(item, state, actions)
            }
            if (item != null) state.confirm?.let { ConfirmSheet(it, state, actions) }
        }
    }
}

@Composable
private fun StatusBar(state: RidingUiState, onDismiss: () -> Unit) {
    if (state.busy) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag(RidingTags.Progress), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.host_working), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
        }
    }
    state.errorText?.let { msg ->
        Surface(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag(RidingTags.Error),
            color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
        ) {
            Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(msg), Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                TextButton(onClick = onDismiss, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer), modifier = Modifier.sizeIn(minHeight = 48.dp).testTag(RidingTags.ErrorDismiss)) { Text(stringResource(R.string.host_dismiss)) }
            }
        }
    }
}

@Composable
private fun Details(item: RideItem, state: RidingUiState, actions: RidingActions) {
    val res = LocalContext.current.resources
    val r = item.request
    val s = item.series
    val days = RidingRules.days(r)
    val active = state.activeDay ?: days.first().first
    val activeStatus = days.firstOrNull { it.first == active }?.second ?: DayStatus.Unknown
    val overall = RidingRules.standing(r)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Surface(Modifier.fillMaxWidth().testTag(RidingTags.StatusCard), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    StandingPill(overall)
                    Text(stringResource(RidingRules.standingTitle(overall)), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                Text(RidingRules.summary(res, r), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // The next step once any day is accepted (owner decision 2026-12-08, #203 D2). No payment wording (POLICY §11).
                if (overall != RideStanding.Pending) {
                    val hostFirst = state.names[s.hostId]?.firstName?.takeIf { it.isNotBlank() }
                    Text(
                        if (hostFirst != null) stringResource(R.string.riding_next_step, hostFirst) else stringResource(R.string.riding_next_step_unknown),
                        Modifier.testTag(RidingTags.NextStep), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.series_pickup_label).uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(s.pickupName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Fact(R.string.review_price, stringResource(R.string.review_price_value, s.priceDollars), stringResource(R.string.review_price_sub), Modifier.weight(1f))
                    Fact(R.string.riding_fact_days, RidingRules.liveDaysText(res, r), null, Modifier.weight(1f))
                    Fact(R.string.riding_fact_until, HostingText.date(s.endDate, java.time.LocalDate.parse(s.startDate).year), null, Modifier.weight(1f))
                }
                VehicleLine(s.vehicle)
            }
        }
        Text(stringResource(R.string.riding_schedule), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SeriesWeekday.entries.forEach { w ->
                val st = days.firstOrNull { it.first == w }?.second
                val name = stringResource(w.fullName)
                val label = st?.let { RidingRules.label(res, it) }
                DayChip(
                    selected = st != null && w == active, enabled = st != null, onClick = { actions.onSelectDay(w) },
                    title = stringResource(w.shortName), sub = label ?: "—", subMaxLines = 2,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(RidingTags.day(w)).semantics {
                        contentDescription = if (label != null) "$name, $label" else name
                    },
                    role = Role.Tab,
                )
            }
        }
        val day = s.days[active.id]
        if (day != null) {
            val fallback = stringResource(R.string.review_campus_fallback)
            fun campus(l: DraftLeg) = state.campusNames[l.campusPointId] ?: fallback
            val to = ReviewCards.build(day.toCampus, s.pickupName, campus(day.toCampus))
            val from = ReviewCards.build(day.fromCampus, campus(day.fromCampus), s.pickupName)
            DirectionCard(Direction.ToCampus, to)
            DirectionCard(Direction.FromCampus, from)
            Text(
                stringResource(R.string.review_footnote, stringResource(active.fullName), ReviewFormat.tenths(to.totalMilesTenths + from.totalMilesTenths)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        PeopleSection(item, active, activeStatus, state, actions)
        YourDays(days, state, actions)
        BulkSection(r, state, actions)
    }
}

/** "People on [day]": the host and that day's other accepted riders. A day that isn't accepted shows a short note instead. */
@Composable
private fun PeopleSection(item: RideItem, active: SeriesWeekday, status: DayStatus, state: RidingUiState, actions: RidingActions) {
    val dayName = stringResource(active.fullName)
    Text(stringResource(R.string.riding_people_heading, dayName), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
    if (status != DayStatus.Accepted) {
        Text(
            stringResource(if (status == DayStatus.Pending) R.string.riding_people_pending else R.string.riding_people_ended, dayName),
            Modifier.testTag(RidingTags.PeopleNote), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val hostId = item.series.hostId
    val uids = RidingRules.people(hostId, state.me, state.rosters[active.id].orEmpty())
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            uids.forEach { uid ->
                val p = state.names[uid]
                val name = fullName(p) ?: stringResource(R.string.requests_unknown_rider)
                val isHost = uid == hostId
                val cd = stringResource(R.string.requests_profile_cd, name)
                Row(Modifier.testTag(RidingTags.person(uid)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PersonAvatar(initials(p))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            if (isHost) stringResource(R.string.riding_people_host, item.series.vehicle) else stringResource(R.string.riding_people_rider),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(
                        onClick = { actions.onOpenProfile(uid) },
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag(RidingTags.profile(uid)).semantics { contentDescription = cd },
                    ) { Text(stringResource(R.string.requests_profile), Modifier.clearAndSetSemantics {}) }
                }
            }
        }
    }
}

/** Every requested day with its status. Only a live day gets a button: Leave on an accepted day, Withdraw on a pending one. */
@Composable
private fun YourDays(days: List<Pair<SeriesWeekday, DayStatus>>, state: RidingUiState, actions: RidingActions) {
    val res = LocalContext.current.resources
    Text(stringResource(R.string.riding_your_days), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            days.forEach { (w, st) ->
                val name = stringResource(w.fullName)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    StatusPill(st, Modifier.testTag(RidingTags.dayStatus(w)))
                    when (st) {
                        DayStatus.Accepted -> OutlinedButton(
                            onClick = { actions.onAskLeave(w) }, enabled = !state.busy,
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag(RidingTags.leave(w)).semantics { contentDescription = res.getString(R.string.riding_leave_cd, name) },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error), border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                        ) { Text(stringResource(R.string.riding_leave), Modifier.clearAndSetSemantics {}) }
                        DayStatus.Pending -> OutlinedButton(
                            onClick = { actions.onAskWithdraw(w) }, enabled = !state.busy,
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag(RidingTags.withdraw(w)).semantics { contentDescription = res.getString(R.string.riding_withdraw_cd, name) },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error), border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                        ) { Text(stringResource(R.string.riding_withdraw), Modifier.clearAndSetSemantics {}) }
                        else -> {}
                    }
                }
            }
            Text(stringResource(R.string.riding_days_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The whole-request buttons, set apart from the per-day ones: their own heading, full width, a heavier border. */
@Composable
private fun BulkSection(r: io.github.ethanscottwalden.colpool.data.requests.IncomingRequest, state: RidingUiState, actions: RidingActions) {
    val leaveAll = RidingRules.showLeaveAll(r)
    val withdrawAll = RidingRules.showWithdrawAll(r)
    if (!leaveAll && !withdrawAll) return
    HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outline)
    Text(stringResource(R.string.riding_all_heading), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
    if (leaveAll) BulkButton(R.string.riding_leave_all, RidingTags.LeaveAll, !state.busy, actions.onAskLeaveAll)
    if (withdrawAll) BulkButton(R.string.riding_withdraw_all, RidingTags.WithdrawAll, !state.busy, actions.onAskWithdrawAll)
}

@Composable
private fun BulkButton(label: Int, tag: String, enabled: Boolean, onClick: () -> Unit) {
    // Filled tonal in errorContainer like "Cancel this series" (#46), so it can't be mistaken for a per-day red outline.
    FilledTonalButton(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(tag),
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer),
    ) { Text(stringResource(label), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
}

/** The leave or withdraw confirmation: a scrim and a panel at the bottom, in layout like the host's sheets so screenshots capture it. */
@Composable
private fun ConfirmSheet(c: RideConfirm, state: RidingUiState, actions: RidingActions) {
    val dayName = when (c) {
        is RideConfirm.Leave -> stringResource(c.weekday.fullName)
        is RideConfirm.Withdraw -> stringResource(c.weekday.fullName)
        else -> ""
    }
    val title = when (c) {
        is RideConfirm.Leave -> stringResource(R.string.riding_leave_title, dayName)
        is RideConfirm.Withdraw -> stringResource(R.string.riding_withdraw_title, dayName)
        RideConfirm.LeaveAll -> stringResource(R.string.riding_leave_all_title)
        RideConfirm.WithdrawAll -> stringResource(R.string.riding_withdraw_all_title)
    }
    val body = when (c) {
        is RideConfirm.Leave -> stringResource(R.string.riding_leave_body, dayName)
        is RideConfirm.Withdraw -> stringResource(R.string.riding_withdraw_body, dayName)
        RideConfirm.LeaveAll -> stringResource(R.string.riding_leave_all_body)
        RideConfirm.WithdrawAll -> stringResource(R.string.riding_withdraw_all_body)
    }
    val confirm = when (c) {
        is RideConfirm.Leave -> stringResource(R.string.riding_leave_confirm, dayName)
        is RideConfirm.Withdraw -> stringResource(R.string.riding_withdraw_confirm, dayName)
        RideConfirm.LeaveAll -> stringResource(R.string.riding_leave_all)
        RideConfirm.WithdrawAll -> stringResource(R.string.riding_withdraw_all)
    }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).clickable(enabled = !state.busy, onClickLabel = stringResource(R.string.details_cancel), onClick = actions.onDismissConfirm).testTag(RidingTags.Scrim).clearAndSetSemantics {})
        Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().testTag(RidingTags.Sheet).semantics { paneTitle = title },
            color = MaterialTheme.colorScheme.background, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Column(Modifier.navigationBarsPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                Text(body, style = MaterialTheme.typography.bodyLarge)
                if (state.busy) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.host_working), style = MaterialTheme.typography.bodyMedium)
                }
                Button(
                    onClick = actions.onConfirm, enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(RidingTags.SheetConfirm),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                ) { Text(confirm) }
                OutlinedButton(onClick = actions.onDismissConfirm, enabled = !state.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(RidingTags.SheetKeep), colors = Quiet.colors(), border = Quiet.border(!state.busy)) {
                    Text(stringResource(R.string.riding_keep), fontWeight = FontWeight.Normal)
                }
            }
        }
    }
}
