package io.github.ethanscottwalden.colpool.ui.hosting

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.ui.layout.onSizeChanged
import io.github.ethanscottwalden.colpool.ui.shell.LocalHeaderInset
import io.github.ethanscottwalden.colpool.ui.shell.NavIcons
import io.github.ethanscottwalden.colpool.ui.shell.ReportHeight
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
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
import io.github.ethanscottwalden.colpool.data.requests.HostProfile
import io.github.ethanscottwalden.colpool.data.requests.IncomingRequest
import io.github.ethanscottwalden.colpool.data.series.DraftLeg
import io.github.ethanscottwalden.colpool.data.series.HostedSeries
import io.github.ethanscottwalden.colpool.ui.series.Direction
import io.github.ethanscottwalden.colpool.ui.series.DayChip
import io.github.ethanscottwalden.colpool.ui.series.VehicleLine
import io.github.ethanscottwalden.colpool.ui.series.DirectionCard
import io.github.ethanscottwalden.colpool.ui.series.Fact
import io.github.ethanscottwalden.colpool.ui.series.ReviewCards
import io.github.ethanscottwalden.colpool.ui.series.ReviewFormat
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday

object HostingTags {
    const val HostButton = "hosting_host_button"
    const val Empty = "hosting_empty"
    const val Retry = "hosting_retry"
    const val Back = "hosting_details_back"
    fun noRiders(w: SeriesWeekday) = "hosting_riders_none_${w.id}"
    const val Error = "hosting_action_error"
    const val ErrorDismiss = "hosting_action_error_dismiss"
    const val Progress = "hosting_action_progress"
    const val Scrim = "hosting_sheet_scrim"
    const val Sheet = "hosting_sheet"
    const val CancelSeries = "hosting_cancel_series"
    const val SheetConfirm = "hosting_sheet_confirm"
    const val SheetKeep = "hosting_sheet_keep"
    const val BulkResult = "hosting_bulk_result"
    const val BulkResultDismiss = "hosting_bulk_result_dismiss"
    fun bulkAccept(requestId: String) = "hosting_bulk_accept_$requestId"
    fun bulkDecline(requestId: String) = "hosting_bulk_decline_$requestId"
    fun accept(requestId: String, w: SeriesWeekday) = "hosting_accept_${requestId}_${w.id}"
    fun decline(requestId: String, w: SeriesWeekday) = "hosting_decline_${requestId}_${w.id}"
    fun remove(riderId: String, w: SeriesWeekday) = "hosting_remove_${riderId}_${w.id}"
    fun riderProfile(riderId: String, w: SeriesWeekday) = "hosting_rider_profile_${riderId}_${w.id}"
    const val Requests = "hosting_requests_none"
    const val RequestsFailed = "hosting_requests_failed"
    const val RequestsRetry = "hosting_requests_retry"
    const val RequestsHeading = "hosting_requests_heading"
    fun request(id: String) = "hosting_request_$id"
    fun badge(w: SeriesWeekday) = "hosting_seats_badge_${w.id}"
    const val PendingBadge = "hosting_row_pending"
    fun row(id: String) = "hosting_row_$id"
    fun day(w: SeriesWeekday) = "hosting_day_${w.id}"
}

class HostingActions(
    val onHostSeries: () -> Unit = {},
    val onOpen: (String) -> Unit = {},
    val onBack: () -> Unit = {},
    val onSelectDay: (SeriesWeekday) -> Unit = {},
    val onRetry: () -> Unit = {},
    /** Opens the requester's profile; the argument is the rider id (never shown). */
    val onOpenRequest: (String) -> Unit = {},
    val onRetryRequests: () -> Unit = {},
    val onAccept: (requestId: String, weekday: SeriesWeekday) -> Unit = { _, _ -> },
    val onAskDecline: (requestId: String, riderId: String, weekday: SeriesWeekday) -> Unit = { _, _, _ -> },
    val onAskRemove: (requestId: String, riderId: String, weekday: SeriesWeekday) -> Unit = { _, _, _ -> },
    val onConfirm: () -> Unit = {},
    val onDismissConfirm: () -> Unit = {},
    val onDismissError: () -> Unit = {},
    val onAskCancelSeries: (seriesId: String) -> Unit = {},
    val onAskBulk: (requestId: String, accept: Boolean) -> Unit = { _, _ -> },
    val onDismissBulkResult: () -> Unit = {},
)

/** Stateful Hosting tab. */
@Composable
fun HostingTab(viewModel: HostingViewModel, onHostSeries: () -> Unit, modifier: Modifier = Modifier, pendingBySeries: Map<String, Int> = emptyMap()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    HostingListContent(state, HostingActions(onHostSeries = onHostSeries, onOpen = viewModel::open, onRetry = viewModel::retry), modifier, pendingBySeries)
}

/** Stateful details screen. */
@Composable
fun HostedSeriesDetailsScreen(viewModel: HostingViewModel, requests: HostRequestsViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val requestsState by requests.state.collectAsStateWithLifecycle()
    BackHandler { viewModel.close() }
    HostedSeriesDetailsContent(
        state, HostingActions(onBack = viewModel::close, onSelectDay = viewModel::selectDay, onOpenRequest = requests::openProfile, onRetryRequests = requests::retrySeries,
            onAccept = requests::accept, onAskDecline = requests::askDecline, onAskRemove = requests::askRemove,
            onConfirm = {
                if (requestsState.bulkConfirm != null) requests.confirmBulk()
                else if (requestsState.confirmCancel != null) requests.confirmCancelSeries(onCancelled = viewModel::close)
                else requests.confirm()
            },
            onDismissConfirm = requests::dismissConfirm, onDismissError = requests::dismissError, onAskCancelSeries = requests::askCancelSeries,
            onAskBulk = requests::askBulk, onDismissBulkResult = requests::dismissBulkResult,
        ), modifier, requestsState,
    )
}

/**
 * The compact header every screen shares: a small "COLPOOL" eyebrow over the title, with an optional back button.
 * It pads for the status bar itself, so hosts must not pass the status-bar inset down as well.
 */
@Composable
internal fun Header(title: String, onBack: (() -> Unit)? = null, backTag: String = HostingTags.Back) {
    val backCd = stringResource(R.string.series_back)
    var heightPx by remember { mutableIntStateOf(0) }
    LocalHeaderInset.current.ReportHeight(heightPx)
    Row(
        Modifier.fillMaxWidth().onSizeChanged { heightPx = it.height }.background(MaterialTheme.colorScheme.primary).statusBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (onBack != null) OutlinedButton(
            onClick = onBack,
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag(backTag).semantics { contentDescription = backCd },
            contentPadding = PaddingValues(0.dp),
            border = BorderStroke(2.dp, MaterialTheme.colorScheme.onPrimary),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onPrimary),
        ) { Icon(NavIcons.Back, contentDescription = null, modifier = Modifier.size(24.dp)) }
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Text(stringResource(R.string.header_eyebrow), Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f))
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.semantics { heading() })
        }
    }
}

@Composable
fun HostingListContent(state: HostingUiState, actions: HostingActions, modifier: Modifier = Modifier, pendingBySeries: Map<String, Int> = emptyMap()) {
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Header(stringResource(R.string.hosting_title))
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(onClick = actions.onHostSeries, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(HostingTags.HostButton)) {
                    Text(stringResource(R.string.series_host_button))
                }
                Text(stringResource(R.string.hosting_heading), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                when {
                    state.load == HostingLoad.Loading -> Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.hosting_loading), style = MaterialTheme.typography.bodyMedium)
                    }
                    state.load == HostingLoad.Failed -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.hosting_load_failed), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyLarge)
                        Button(onClick = actions.onRetry, modifier = Modifier.sizeIn(minHeight = 48.dp).testTag(HostingTags.Retry)) { Text(stringResource(R.string.hosting_retry)) }
                    }
                    state.series.isEmpty() -> EmptyState()
                    else -> state.series.forEach { SeriesRow(it, state.currentYear, pendingBySeries[it.id] ?: 0, actions.onOpen) }
                }
            }
        }
    }
}

@Composable
private fun EmptyState() {
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp).testTag(HostingTags.Empty), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.hosting_empty_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(stringResource(R.string.hosting_empty_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun SeriesRow(s: HostedSeries, year: Int, pending: Int, onOpen: (String) -> Unit) {
    val res = LocalContext.current.resources
    val days = HostingText.weekdays(res, s.weekdayIds)
    val datesPrice = stringResource(R.string.hosting_dates_price, HostingText.dateRange(s.startDate, s.endDate, year), HostingText.price(res, s.priceDollars))
    val seats = HostingText.seatsLine(res, s)
    Surface(
        onClick = { onOpen(s.id) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(HostingTags.row(s.id)),
        color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(days, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (pending > 0) PendingBadge(pending)
            Text(s.pickupName, style = MaterialTheme.typography.bodyLarge)
            // The dates tell same-weekday series apart, so they read at full strength, not as secondary text.
            Text(datesPrice, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
            Text(seats, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "2 requests waiting" on a series row; the row itself is the tap target. */
@Composable
private fun PendingBadge(count: Int) {
    val text = pluralStringResource(R.plurals.hosting_row_pending, count, count)
    Surface(
        color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary, shape = RoundedCornerShape(50),
        modifier = Modifier.testTag(HostingTags.PendingBadge).semantics { contentDescription = text },
    ) {
        Text(text, Modifier.padding(horizontal = 10.dp, vertical = 4.dp).clearAndSetSemantics {}, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun HostedSeriesDetailsContent(state: HostingUiState, actions: HostingActions, modifier: Modifier = Modifier, requests: HostRequestsUiState = HostRequestsUiState()) {
    val s = state.selected
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            // The sheet hides what is behind it from accessibility.
            Column(Modifier.fillMaxSize().then(if (requests.confirm != null || requests.confirmCancel != null || requests.bulkConfirm != null) Modifier.clearAndSetSemantics {} else Modifier)) {
                val res = LocalContext.current.resources
                Header(if (s == null) "" else stringResource(R.string.hosting_details_title, HostingText.weekdays(res, s.weekdayIds)), actions.onBack)
                ActionStatus(requests, actions.onDismissError)
                BulkResultCard(requests, actions.onDismissBulkResult)
                if (s != null) Details(state, s, actions, requests)
            }
            requests.confirm?.let { ConfirmSheet(it, requests, actions) }
            requests.bulkConfirm?.let { BulkSheet(it, requests, actions) }
            if (requests.confirmCancel != null) CancelSheet(requests, actions)
        }
    }
}

@Composable
private fun Details(state: HostingUiState, s: HostedSeries, actions: HostingActions, requests: HostRequestsUiState) {
    val res = LocalContext.current.resources
    val active = state.activeDay ?: SeriesWeekday.fromId(s.weekdayIds.first())!!
    val day = s.days[active.id]
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.series_pickup_label).uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(s.pickupName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Fact(R.string.review_price, stringResource(R.string.review_price_value, s.priceDollars), stringResource(R.string.review_price_sub), Modifier.weight(1f))
                    Fact(R.string.review_dates, HostingText.dateRange(s.startDate, s.endDate, state.currentYear), null, Modifier.weight(1.3f))
                    Fact(R.string.review_riders, stringResource(R.string.review_riders_value, s.maxRiders), stringResource(R.string.review_riders_sub), Modifier.weight(1f))
                }
                VehicleLine(s.vehicle)
            }
        }
        Text(stringResource(R.string.hosting_by_day), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SeriesWeekday.entries.forEach { w ->
                val used = w.id in s.weekdayIds
                val name = stringResource(w.fullName)
                val unusedCd = stringResource(R.string.review_day_unused, name)
                val openText = if (used) stringResource(R.string.hosting_day_open, s.openSeats[w.id] ?: 0) else null
                DayChip(
                    selected = used && w == active, enabled = used, onClick = { actions.onSelectDay(w) },
                    title = stringResource(w.shortName), sub = openText ?: "—",
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(HostingTags.day(w)).semantics {
                        contentDescription = if (used) "$name, $openText" else unusedCd
                    },
                    role = Role.Tab,
                )
            }
        }
        SeriesWeekday.entries.filter { it.id in s.weekdayIds }.forEach { w -> DayRidersCard(w, s, requests, actions) }
        if (day != null) {
            val campusFallback = stringResource(R.string.review_campus_fallback)
            fun campus(l: DraftLeg) = state.campusNames[l.campusPointId] ?: campusFallback
            val to = ReviewCards.build(day.toCampus, s.pickupName, campus(day.toCampus))
            val from = ReviewCards.build(day.fromCampus, campus(day.fromCampus), s.pickupName)
            DirectionCard(Direction.ToCampus, to)
            DirectionCard(Direction.FromCampus, from)
            Text(
                stringResource(R.string.review_footnote, stringResource(active.fullName), ReviewFormat.tenths(to.totalMilesTenths + from.totalMilesTenths)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            if (requests.seriesFailed && requests.forSeries.isEmpty()) stringResource(R.string.hosting_requests_heading_plain) else stringResource(R.string.hosting_requests_heading, requests.forSeries.size), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag(HostingTags.RequestsHeading).semantics { heading() },
        )
        if (requests.seriesFailed) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.requests_load_failed), Modifier.testTag(HostingTags.RequestsFailed).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyLarge)
                Button(onClick = actions.onRetryRequests, modifier = Modifier.sizeIn(minHeight = 48.dp).testTag(HostingTags.RequestsRetry)) { Text(stringResource(R.string.hosting_retry)) }
            }
        }
        if (requests.forSeries.isEmpty()) {
            if (!requests.seriesFailed) Text(stringResource(R.string.hosting_requests_none), Modifier.testTag(HostingTags.Requests), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            requests.forSeries.forEach { r -> RequestRow(r, s, requests, actions) }
        }
        Spacer(Modifier.height(24.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        Text(stringResource(R.string.host_cancel_heading), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.host_cancel_helper), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FilledTonalButton(
            onClick = { actions.onAskCancelSeries(s.id) }, enabled = !requests.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(HostingTags.CancelSeries),
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer),
        ) { Text(stringResource(R.string.host_cancel_series)) }
        Spacer(Modifier.height(32.dp))
    }
}

/** Progress while a call runs, or the reason the last one was refused. Pinned under the header so a scrolled host still sees it. */
@Composable
private fun ActionStatus(requests: HostRequestsUiState, onDismiss: () -> Unit) {
    if (requests.busy) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag(HostingTags.Progress), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.host_working), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
        }
    }
    requests.errorText?.let { msg ->
        Surface(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag(HostingTags.Error),
            color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
        ) {
            Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(msg), Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                TextButton(onClick = onDismiss, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer), modifier = Modifier.sizeIn(minHeight = 48.dp).testTag(HostingTags.ErrorDismiss)) { Text(stringResource(R.string.host_dismiss)) }
            }
        }
    }
}

private fun firstName(p: HostProfile?, unknown: String): String = p?.firstName ?: unknown

/** One weekday: the open-seats badge and each accepted rider from that weekday's roster (US-08). */
@Composable
private fun DayRidersCard(w: SeriesWeekday, s: HostedSeries, requests: HostRequestsUiState, actions: HostingActions) {
    val res = LocalContext.current.resources
    val riders = HostActionRules.riders(w.id, requests.rosters[w.id].orEmpty(), requests.seriesRequests, requests.names)
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(w.fullName), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), shape = RoundedCornerShape(50), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
                    Text(HostingText.seatsOpen(res, s.openSeats[w.id] ?: 0, s.maxRiders), Modifier.padding(horizontal = 12.dp, vertical = 6.dp).testTag(HostingTags.badge(w)), style = MaterialTheme.typography.labelLarge)
                }
            }
            if (riders.isEmpty()) Text(stringResource(R.string.hosting_riders_none), Modifier.testTag(HostingTags.noRiders(w)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            riders.forEach { r -> RiderRow(r, w, requests, actions) }
        }
    }
}

@Composable
private fun RiderRow(r: RosterRider, w: SeriesWeekday, requests: HostRequestsUiState, actions: HostingActions) {
    val res = LocalContext.current.resources
    val profile = requests.names[r.riderId]
    val name = HostActionRules.displayName(profile) ?: stringResource(R.string.requests_unknown_rider)
    val initials = if (profile == null) "?" else name.split(" ").filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }
    val dayShort = stringResource(w.shortName)
    val removeCd = stringResource(R.string.host_remove_cd, name, stringResource(w.fullName))
    val profileCd = stringResource(R.string.requests_profile_cd, name)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(Modifier.size(40.dp).clearAndSetSemantics {}, shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
                Box(contentAlignment = Alignment.Center) { Text(initials, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(HostActionRules.ridesText(res, r.ridesDays), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(
                onClick = { actions.onOpenRequest(r.riderId) },
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag(HostingTags.riderProfile(r.riderId, w)).semantics { contentDescription = profileCd },
            ) { Text(stringResource(R.string.requests_profile), Modifier.clearAndSetSemantics {}) }
        }
        val requestId = r.requestId
        if (requestId != null) OutlinedButton(
            onClick = { actions.onAskRemove(requestId, r.riderId, w) }, enabled = !requests.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(HostingTags.remove(r.riderId, w)).semantics { contentDescription = removeCd },
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error), border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
        ) { Text(stringResource(R.string.host_remove_from, dayShort), Modifier.clearAndSetSemantics {}) }
    }
}

@Composable
private fun RequestRow(r: IncomingRequest, s: HostedSeries, requests: HostRequestsUiState, actions: HostingActions) {
    val res = LocalContext.current.resources
    val names = requests.names
    val name = names[r.riderId]?.let { "${it.firstName} ${it.lastName}" } ?: stringResource(R.string.requests_unknown_rider)
    val days = HostRequestRules.rowDays(res, r)
    val cd = stringResource(R.string.requests_profile_cd, name)
    // An unreadable profile has no real name: show a neutral glyph, not initials of "A rider".
    val initials = if (names[r.riderId] == null) "?" else name.split(" ").filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }
    // The card is not a tap target: the Profile button is the one action, so TalkBack finds it once.
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(Modifier.size(40.dp).clearAndSetSemantics {}, shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
                    Box(contentAlignment = Alignment.Center) { Text(initials, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary) }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(days, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(
                    onClick = { actions.onOpenRequest(r.riderId) },
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag(HostingTags.request(r.id)).semantics { contentDescription = cd },
                ) { Text(stringResource(R.string.requests_profile), Modifier.clearAndSetSemantics {}) }
            }
            HostRequestRules.pendingDays(r).forEach { w ->
                val full = HostActionRules.isFull(s.openSeats[w.id])
                val day = stringResource(w.fullName)
                val acceptCd = stringResource(if (full) R.string.host_accept_full_cd else R.string.host_accept_cd, name, day)
                val declineCd = stringResource(R.string.host_decline_cd, name, day)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(day, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    Button(
                        onClick = { actions.onAccept(r.id, w) }, enabled = !full && !requests.busy,
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag(HostingTags.accept(r.id, w)).semantics { contentDescription = acceptCd },
                    ) { Text(stringResource(if (full) R.string.host_full else R.string.host_accept)) }
                    OutlinedButton(
                        onClick = { actions.onAskDecline(r.id, r.riderId, w) }, enabled = !requests.busy,
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag(HostingTags.decline(r.id, w)).semantics { contentDescription = declineCd },
                    ) { Text(stringResource(R.string.host_decline), Modifier.clearAndSetSemantics {}) }
                }
            }
            if (HostBulkRules.canBulk(r)) BulkControls(r, name, requests, actions)
        }
    }
}

/** Accept all / Decline all for a request with two or more pending days. A tinted panel with its own heading, set apart from the per-day buttons. */
@Composable
private fun BulkControls(r: IncomingRequest, name: String, requests: HostRequestsUiState, actions: HostingActions) {
    val n = HostRequestRules.pendingDays(r).size
    Spacer(Modifier.height(4.dp))
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.host_bulk_heading, n), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val acceptCd = stringResource(R.string.host_bulk_accept_cd, n, name)
                val declineCd = stringResource(R.string.host_bulk_decline_cd, n, name)
                FilledTonalButton(
                    onClick = { actions.onAskBulk(r.id, true) }, enabled = !requests.busy,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(HostingTags.bulkAccept(r.id)).semantics { contentDescription = acceptCd },
                ) { Text(stringResource(R.string.host_bulk_accept_all, n), Modifier.clearAndSetSemantics {}, textAlign = TextAlign.Center) }
                OutlinedButton(
                    onClick = { actions.onAskBulk(r.id, false) }, enabled = !requests.busy,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(HostingTags.bulkDecline(r.id)).semantics { contentDescription = declineCd },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.host_bulk_decline_all, n), Modifier.clearAndSetSemantics {}, textAlign = TextAlign.Center) }
            }
        }
    }
}

/** What the last bulk action did for each day, including a partial result. Pinned under the header. */
@Composable
private fun BulkResultCard(requests: HostRequestsUiState, onDismiss: () -> Unit) {
    val result = requests.bulkResult ?: return
    val res = LocalContext.current.resources
    val name = firstName(requests.names[result.riderId], stringResource(R.string.requests_unknown_rider))
    val text = HostBulkRules.summary(res, name, result)
    val ok = HostBulkRules.allDone(result)
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag(HostingTags.BulkResult),
        color = if (ok) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (ok) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.error),
    ) {
        val content = if (ok) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onErrorContainer
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium, color = content)
            TextButton(onClick = onDismiss, colors = ButtonDefaults.textButtonColors(contentColor = content), modifier = Modifier.sizeIn(minHeight = 48.dp).testTag(HostingTags.BulkResultDismiss)) { Text(stringResource(R.string.host_dismiss)) }
        }
    }
}

/** The accept-all or decline-all confirmation (#201): same in-layout sheet as [ConfirmSheet], naming the rider and the days. */
@Composable
private fun BulkSheet(c: BulkConfirm, requests: HostRequestsUiState, actions: HostingActions) {
    val res = LocalContext.current.resources
    val first = firstName(requests.names[c.riderId], stringResource(R.string.requests_unknown_rider))
    val days = HostBulkRules.dayList(res, c.days)
    val n = c.days.size
    val title = stringResource(if (c.accept) R.string.host_bulk_accept_title else R.string.host_bulk_decline_title, first, n)
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).clickable(enabled = !requests.busy, onClickLabel = stringResource(R.string.details_cancel), onClick = actions.onDismissConfirm).testTag(HostingTags.Scrim).clearAndSetSemantics {})
        Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().testTag(HostingTags.Sheet).semantics { paneTitle = title },
            color = MaterialTheme.colorScheme.background, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Column(Modifier.navigationBarsPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                Text(stringResource(if (c.accept) R.string.host_bulk_accept_body else R.string.host_bulk_decline_body, first, days, first), style = MaterialTheme.typography.bodyLarge)
                if (requests.busy) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.host_working), style = MaterialTheme.typography.bodyMedium)
                }
                Button(
                    onClick = actions.onConfirm, enabled = !requests.busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(HostingTags.SheetConfirm),
                    colors = if (c.accept) ButtonDefaults.buttonColors() else ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                ) { Text(stringResource(if (c.accept) R.string.host_bulk_accept_confirm else R.string.host_bulk_decline_confirm, n)) }
                OutlinedButton(onClick = actions.onDismissConfirm, enabled = !requests.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(HostingTags.SheetKeep)) {
                    Text(stringResource(R.string.host_bulk_keep))
                }
            }
        }
    }
}

/** The decline or remove confirmation: a scrim and a panel at the bottom (in layout, like Details', so screenshots capture it). */
@Composable
private fun ConfirmSheet(c: HostConfirm, requests: HostRequestsUiState, actions: HostingActions) {
    val unknown = stringResource(R.string.requests_unknown_rider)
    val first = firstName(requests.names[c.riderId], unknown)
    val day = stringResource(c.weekday.fullName)
    val decline = c is HostConfirm.Decline
    val title = stringResource(if (decline) R.string.host_decline_title else R.string.host_remove_title, first, day)
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).clickable(enabled = !requests.busy, onClickLabel = stringResource(R.string.details_cancel), onClick = actions.onDismissConfirm).testTag(HostingTags.Scrim).clearAndSetSemantics {})
        Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().testTag(HostingTags.Sheet).semantics { paneTitle = title },
            color = MaterialTheme.colorScheme.background, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Column(Modifier.navigationBarsPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                Text(
                    if (decline) stringResource(R.string.host_decline_body, day) else stringResource(R.string.host_remove_body, first, day),
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (requests.busy) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.host_working), style = MaterialTheme.typography.bodyMedium)
                }
                Button(
                    onClick = actions.onConfirm, enabled = !requests.busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(HostingTags.SheetConfirm),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                ) { Text(if (decline) stringResource(R.string.host_decline_confirm, day) else stringResource(R.string.host_remove_from, day)) }
                OutlinedButton(onClick = actions.onDismissConfirm, enabled = !requests.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(HostingTags.SheetKeep)) {
                    Text(if (decline) stringResource(R.string.host_decline_keep) else stringResource(R.string.host_remove_keep, first))
                }
            }
        }
    }
}

/** The cancel-series confirmation (US-06): same in-layout sheet as [ConfirmSheet]. The prototype's text, screen 15. */
@Composable
private fun CancelSheet(requests: HostRequestsUiState, actions: HostingActions) {
    val title = stringResource(R.string.host_cancel_title)
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).clickable(enabled = !requests.busy, onClickLabel = stringResource(R.string.details_cancel), onClick = actions.onDismissConfirm).testTag(HostingTags.Scrim).clearAndSetSemantics {})
        Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().testTag(HostingTags.Sheet).semantics { paneTitle = title },
            color = MaterialTheme.colorScheme.background, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Column(Modifier.navigationBarsPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                Text(stringResource(R.string.host_cancel_body), style = MaterialTheme.typography.bodyLarge)
                requests.errorText?.let {
                    Text(stringResource(it), Modifier.testTag(HostingTags.Error).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
                if (requests.busy) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.host_working), style = MaterialTheme.typography.bodyMedium)
                }
                Button(
                    onClick = actions.onConfirm, enabled = !requests.busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(HostingTags.SheetConfirm),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                ) { Text(stringResource(R.string.host_cancel_confirm)) }
                OutlinedButton(onClick = actions.onDismissConfirm, enabled = !requests.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(HostingTags.SheetKeep)) {
                    Text(stringResource(R.string.host_cancel_keep))
                }
            }
        }
    }
}
