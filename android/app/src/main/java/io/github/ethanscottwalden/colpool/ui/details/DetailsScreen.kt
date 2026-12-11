package io.github.ethanscottwalden.colpool.ui.details

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.ui.text.TextStyle
import io.github.ethanscottwalden.colpool.ui.shell.PersonAvatar
import io.github.ethanscottwalden.colpool.ui.shell.PersonText
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ethanscottwalden.colpool.R
import io.github.ethanscottwalden.colpool.data.requests.DayFailureReason
import io.github.ethanscottwalden.colpool.data.series.DraftLeg
import io.github.ethanscottwalden.colpool.data.series.HostedSeries
import io.github.ethanscottwalden.colpool.ui.hosting.Header
import io.github.ethanscottwalden.colpool.ui.hosting.HostingText
import io.github.ethanscottwalden.colpool.ui.search.DayState
import io.github.ethanscottwalden.colpool.ui.search.SearchText
import io.github.ethanscottwalden.colpool.ui.series.DayChip
import io.github.ethanscottwalden.colpool.ui.series.VehicleLine
import io.github.ethanscottwalden.colpool.ui.series.Direction
import io.github.ethanscottwalden.colpool.ui.series.DirectionCard
import io.github.ethanscottwalden.colpool.ui.series.Fact
import io.github.ethanscottwalden.colpool.ui.series.ReviewCards
import io.github.ethanscottwalden.colpool.ui.series.ReviewFormat
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday

object DetailsTags {
    const val Summary = "details_summary"
    const val HostCard = "details_host_card"
    const val Safety = "details_safety"
    const val Picker = "details_picker"
    const val Request = "details_request"
    const val PickAll = "details_pick_all"
    const val Warning = "details_warning"
    const val Error = "details_error"
    const val Already = "details_already"
    const val Sheet = "details_sheet"
    const val SheetSend = "details_sheet_send"
    const val SheetCancel = "details_sheet_cancel"
    const val Scrim = "details_scrim"
    fun tab(w: SeriesWeekday) = "details_tab_${w.id}"
    fun pick(w: SeriesWeekday) = "details_pick_${w.id}"
}

class DetailsActions(
    val onBack: () -> Unit = {},
    val onSelectDay: (SeriesWeekday) -> Unit = {},
    val onTogglePick: (SeriesWeekday) -> Unit = {},
    val onRequest: () -> Unit = {},
    val onSend: () -> Unit = {},
    val onDismissConfirm: () -> Unit = {},
    val onPickAll: () -> Unit = {},
)

/** Stateful Series Details. [onSent] runs once when the request was sent. */
@Composable
fun SeriesDetailsScreen(viewModel: DetailsViewModel, onBack: () -> Unit, onSent: () -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.sent) { if (state.sent) { viewModel.consumeSent(); onSent() } }
    BackHandler { if (state.confirming) viewModel.dismissConfirm() else onBack() }
    DetailsContent(
        state,
        DetailsActions(onBack, viewModel::selectDay, viewModel::togglePick, viewModel::openConfirm, viewModel::send, viewModel::dismissConfirm, viewModel::pickAll),
        modifier,
    )
}

@Composable
fun DetailsContent(state: DetailsUiState, actions: DetailsActions, modifier: Modifier = Modifier) {
    val s = state.series
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            // The sheet hides what is behind it from accessibility.
            Column(Modifier.fillMaxSize().then(if (state.confirming) Modifier.clearAndSetSemantics {} else Modifier)) {
                Header(stringResource(R.string.details_title), actions.onBack)
                if (s != null) Body(state, s, actions)
            }
            if (state.confirming && s != null) ConfirmSheet(state, s, actions)
        }
    }
}

@Composable
private fun Body(state: DetailsUiState, s: HostedSeries, actions: DetailsActions) {
    val active = state.activeDay ?: SeriesWeekday.fromId(s.weekdayIds.first())!!
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Summary(state, s)
        Text(stringResource(R.string.details_schedule), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
        DayTabs(state, s, active, actions.onSelectDay)
        s.days[active.id]?.let { day ->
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
        Text(stringResource(R.string.details_your_host), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
        HostCard(state)
        when (state.standing) {
            Standing.Requestable -> Picker(state, s, actions)
            else -> StandingCard(state)
        }
        Surface(
            Modifier.fillMaxWidth().testTag(DetailsTags.Safety),
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f), shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) { Text(stringResource(R.string.details_safety), Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun Summary(state: DetailsUiState, s: HostedSeries) {
    val res = LocalContext.current.resources
    val name = state.profile?.let { "${it.firstName} ${it.lastName}" } ?: state.firstNameHint ?: stringResource(if (state.profileLoaded) R.string.details_host_unknown else R.string.details_host_loading)
    Surface(Modifier.fillMaxWidth().testTag(DetailsTags.Summary), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            state.distanceTenths?.let {
                Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), shape = RoundedCornerShape(50), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
                    Text(SearchText.distance(res, it), Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge)
                }
            }
            Text(stringResource(R.string.series_pickup_label).uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(s.pickupName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(SearchText.cash(res, s.priceDollars), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Fact(R.string.review_dates, HostingText.dateRange(s.startDate, s.endDate, state.currentYear), null, Modifier.weight(1.3f))
                Fact(R.string.review_riders, stringResource(R.string.review_riders_value, s.maxRiders), stringResource(R.string.review_riders_sub), Modifier.weight(1f))
            }
            VehicleLine(s.vehicle)
        }
    }
}

@Composable
private fun DayTabs(state: DetailsUiState, s: HostedSeries, active: SeriesWeekday, onSelect: (SeriesWeekday) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SeriesWeekday.entries.forEach { w ->
            val used = w.id in s.weekdayIds
            val name = stringResource(w.fullName)
            val sub = if (used) dayText(state.dayStates[w] ?: DayState.Full, s.openSeats[w.id] ?: 0) else "—"
            val offCd = stringResource(R.string.details_day_off_cd, name)
            val cd = stringResource(R.string.details_day_cd, name, sub)
            DayChip(
                selected = used && w == active, enabled = used, onClick = { onSelect(w) },
                title = stringResource(w.shortName), sub = sub, subMaxLines = 2,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(DetailsTags.tab(w)).semantics { contentDescription = if (used) cd else offCd },
                role = Role.Tab, markAvailability = true,
            )
        }
    }
}

@Composable
private fun dayText(st: DayState, open: Int): String = when (st) {
    DayState.Open -> stringResource(R.string.details_day_open, open)
    DayState.Full -> stringResource(R.string.details_day_full)
    DayState.Conflict -> stringResource(R.string.details_chip_conflict)
    else -> stringResource(R.string.details_day_no_trips)
}

@Composable
private fun HostCard(state: DetailsUiState) {
    val p = state.profile
    val fields = p?.let { DetailsRules.hostFields(it, state.options, state.prefs) }.orEmpty()
    val name = p?.let { "${it.firstName} ${it.lastName}" } ?: state.firstNameHint ?: stringResource(if (state.profileLoaded) R.string.details_host_unknown else R.string.details_host_loading)
    val initials = if (p != null) PersonText.initials(p.firstName, p.lastName) else PersonText.initials(state.firstNameHint, null)
    ProfileCard(name, fields, Modifier.testTag(DetailsTags.HostCard), initials = initials, subtitle = p?.let { DetailsRules.subtitle(it, state.options) })
}

/**
 * A person's card: the avatar, name and "Year · Major" line, then only the optional fields that are filled in (short ones as tiles, two to a row).
 * Shared by the host card and the requester profile.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileCard(name: String, fields: List<HostField>, modifier: Modifier = Modifier, initials: String = PersonText.initials(name, null), subtitle: String? = null) {
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PersonHeader(name, initials, subtitle)
            val tiles = fields.filterIsInstance<HostField.Text>().filter { it.label != R.string.profile_about_me }
            DetailTiles(tiles)
            fields.forEach { f ->
                when (f) {
                    is HostField.Text -> if (f.label == R.string.profile_about_me) Column {
                        Text(stringResource(f.label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(f.value, style = MaterialTheme.typography.bodyLarge)
                    }
                    is HostField.Chips -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(f.label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            f.values.forEach {
                                if (it in f.matched) MatchedValue(it) else Surface(shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), color = Color.Transparent) {
                                    Text(it, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The avatar beside a name with an optional "Year · Major" line. The avatar is decorative. */
@Composable
fun PersonHeader(name: String, initials: String, subtitle: String?, nameStyle: TextStyle = MaterialTheme.typography.headlineSmall, nameModifier: Modifier = Modifier) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PersonAvatar(initials, size = 56.dp)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, nameModifier, style = nameStyle, fontWeight = FontWeight.Bold)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Short fields (year, major, gender, age) as tiles, two to a row. A matched value is filled, ticked and announced (not by color alone). */
@Composable
fun DetailTiles(fields: List<HostField.Text>) {
    if (fields.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        fields.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { DetailTile(it, Modifier.weight(1f).fillMaxHeight()) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun DetailTile(f: HostField.Text, modifier: Modifier = Modifier) {
    val cd = stringResource(R.string.match_highlight_cd)
    Surface(
        modifier = if (f.matched) modifier.semantics(mergeDescendants = true) { stateDescription = cd } else modifier,
        shape = RoundedCornerShape(12.dp),
        border = if (f.matched) BorderStroke(2.dp, MaterialTheme.colorScheme.outline) else null,
        color = if (f.matched) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(stringResource(f.label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (f.matched) "\u2713 ${f.value}" else f.value, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** A host value the rider asked for: filled, bold and ticked, and announced as a match (not by color alone). */
@Composable
private fun MatchedValue(text: String) {
    val cd = stringResource(R.string.match_highlight_cd)
    Surface(
        modifier = Modifier.semantics(mergeDescendants = true) { stateDescription = cd },
        shape = RoundedCornerShape(8.dp), border = BorderStroke(2.dp, MaterialTheme.colorScheme.outline), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
    ) {
        Text("\u2713 $text", Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun StandingCard(state: DetailsUiState) {
    val (text, tag) = when (state.standing) {
        Standing.Own -> R.string.details_err_own to DetailsTags.Error
        Standing.Gone -> R.string.details_err_gone to DetailsTags.Error
        else -> R.string.details_err_already to DetailsTags.Already
    }
    Surface(Modifier.fillMaxWidth().testTag(tag), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Text(stringResource(text), Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Picker(state: DetailsUiState, s: HostedSeries, actions: DetailsActions) {
    Surface(Modifier.fillMaxWidth().testTag(DetailsTags.Picker), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.details_picker_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.details_picker_help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SeriesWeekday.entries.forEach { w ->
                    val used = w.id in s.weekdayIds
                    val name = stringResource(w.fullName)
                    val reason = state.refused[w]
                    val sub = when {
                        !used -> "—"
                        reason == DayFailureReason.Conflict -> stringResource(R.string.details_chip_conflict)
                        reason != null -> stringResource(DetailsRules.failureText(reason))
                        else -> when (state.dayStates[w]) {
                            DayState.Open -> stringResource(R.string.details_picker_open, s.openSeats[w.id] ?: 0)
                            DayState.NoTripsLeft -> stringResource(R.string.details_picker_no_trips)
                            DayState.Conflict -> stringResource(R.string.details_chip_conflict)
                            else -> stringResource(R.string.details_picker_full)
                        }
                    }
                    val cd = if (used) stringResource(R.string.details_day_cd, name, reason?.let { stringResource(DetailsRules.failureText(it)) } ?: if (state.dayStates[w] == DayState.Conflict) stringResource(R.string.details_reason_conflict) else sub) else stringResource(R.string.details_day_off_cd, name)
                    DayChip(
                        selected = w in state.picked, enabled = w in state.selectable && !state.sending, onClick = { actions.onTogglePick(w) },
                        title = stringResource(w.shortName), sub = sub, subMaxLines = 2,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(DetailsTags.pick(w)).semantics { contentDescription = cd },
                        role = Role.Checkbox, markAvailability = true,
                    )
                }
            }
            val canPickAll = state.standing == Standing.Requestable && !state.sending && state.selectable.isNotEmpty() && state.picked != state.selectable
            OutlinedButton(onClick = actions.onPickAll, enabled = canPickAll, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(DetailsTags.PickAll)) {
                Text(stringResource(R.string.details_pick_all))
            }
            RefusedLines(state)
            state.error?.let { ErrorBox(it) }
            Text(stringResource(R.string.details_one_request), Modifier.testTag(DetailsTags.Warning), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            Button(onClick = actions.onRequest, enabled = state.canSend, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(DetailsTags.Request)) {
                Text(stringResource(R.string.details_request_button))
            }
        }
    }
}

/** The long conflict reason does not fit in a chip, so each refused or conflicting day also gets a full line. */
@Composable
private fun RefusedLines(state: DetailsUiState) {
    val known = state.dayStates.filter { (w, st) -> st == DayState.Conflict && w !in state.refused }.keys
    if (state.refused.isEmpty() && known.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        known.sortedBy { it.ordinal }.forEach { w ->
            Text(stringResource(R.string.details_refused_line, stringResource(w.fullName), stringResource(R.string.details_reason_conflict)), style = MaterialTheme.typography.bodyMedium)
        }
        state.refused.entries.sortedBy { it.key.ordinal }.forEach { (w, r) ->
            Text(stringResource(R.string.details_refused_line, stringResource(w.fullName), stringResource(DetailsRules.failureText(r))), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ErrorBox(e: SendError) {
    val text = when (e) {
        SendError.Invalid -> R.string.details_err_invalid
        SendError.Retry -> R.string.details_err_retry
        SendError.OwnSeries -> R.string.details_err_own
        SendError.AlreadyRequested -> R.string.details_err_already
        SendError.Gone -> R.string.details_err_gone
        SendError.SomeDays -> R.string.details_err_days
    }
    Surface(
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.testTag(DetailsTags.Error),
        color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
    ) { Text(stringResource(text), Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer) }
}

/** The confirmation sheet: a scrim and a panel at the bottom (in layout, like Review's, so screenshots capture it). */
@Composable
private fun ConfirmSheet(state: DetailsUiState, s: HostedSeries, actions: DetailsActions) {
    val res = LocalContext.current.resources
    val title = stringResource(R.string.details_confirm_title)
    val days = SeriesWeekday.entries.filter { it in state.picked }.joinToString(", ") { res.getString(it.fullName) }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).clickable(enabled = !state.sending, onClickLabel = stringResource(R.string.details_cancel), onClick = actions.onDismissConfirm).testTag(DetailsTags.Scrim).clearAndSetSemantics {})
        Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().testTag(DetailsTags.Sheet).semantics { paneTitle = title },
            color = MaterialTheme.colorScheme.background, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Column(Modifier.navigationBarsPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                Text(stringResource(R.string.details_confirm_days, days), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                Text(SearchText.cash(res, s.priceDollars), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.details_confirm_decides), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.details_one_request), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                Button(onClick = actions.onSend, enabled = !state.sending, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(DetailsTags.SheetSend)) {
                    Text(stringResource(if (state.sending) R.string.details_sending else R.string.details_send))
                }
                OutlinedButton(onClick = actions.onDismissConfirm, enabled = !state.sending, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(DetailsTags.SheetCancel)) {
                    Text(stringResource(R.string.details_cancel))
                }
            }
        }
    }
}
