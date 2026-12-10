package io.github.ethanscottwalden.colpool.ui.series

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ethanscottwalden.colpool.ui.hosting.Header
import io.github.ethanscottwalden.colpool.R
import io.github.ethanscottwalden.colpool.data.places.SelectedAddress
import io.github.ethanscottwalden.colpool.data.series.CampusPoint
import io.github.ethanscottwalden.colpool.data.series.SeriesError
import io.github.ethanscottwalden.colpool.ui.address.AddressSearchSheet
import io.github.ethanscottwalden.colpool.ui.address.AddressSearchViewModel
import io.github.ethanscottwalden.colpool.ui.profile.FormErrorText
import io.github.ethanscottwalden.colpool.ui.profile.FormLabel
import io.github.ethanscottwalden.colpool.ui.profile.OptionsStatus
import java.time.LocalDate

object SeriesTags {
    const val Pickup = "series_pickup"
    const val StartDate = "series_start_date"
    const val EndDate = "series_end_date"
    const val Price = "series_price"
    const val RidersLess = "series_riders_less"
    const val RidersMore = "series_riders_more"
    const val Vehicle = "series_vehicle"
    const val Continue = "series_continue"
    const val ErrorBox = "series_error_box"
    const val Back = "series_back"
    fun weekday(w: SeriesWeekday) = "series_weekday_${w.id}"
    fun addStop(d: Direction) = "series_add_stop_${d.id}"
    fun depart(d: Direction) = "series_depart_${d.id}"
    fun editDay(w: SeriesWeekday) = "series_edit_day_${w.id}"
    fun changeStopTime(d: Direction, index: Int) = "series_change_stop_time_${d.id}_$index"
    const val StopMinutes = "series_stop_minutes"
    const val StopTimeConfirm = "series_stop_time_confirm"
    fun campusPoint(d: Direction, id: String) = "series_campus_${d.id}_$id"
    const val CopyButton = "series_copy_button"
    const val CopyConfirm = "series_copy_confirm"
    const val CopyReplaceConfirm = "series_copy_replace_confirm"
    const val CopyReplaceCancel = "series_copy_replace_cancel"
    const val CopyDone = "series_copy_done"
    const val CopyCancel = "series_copy_cancel"
    fun copyDay(w: SeriesWeekday) = "series_copy_day_${w.id}"
}

class CreateSeriesActions(
    val onBack: () -> Unit = {},
    val onChoosePickup: () -> Unit = {},
    val onStartDate: (String) -> Unit = {},
    val onEndDate: (String) -> Unit = {},
    val onPrice: (String) -> Unit = {},
    val onRiders: (Int) -> Unit = {},
    val onVehicle: (String) -> Unit = {},
    val onToggleWeekday: (SeriesWeekday) -> Unit = {},
    val onSelectDay: (SeriesWeekday) -> Unit = {},
    val onDepartTime: (SeriesWeekday, Direction, Int) -> Unit = { _, _, _ -> },
    val onCampusPoint: (SeriesWeekday, Direction, String) -> Unit = { _, _, _ -> },
    val onAddStop: (SeriesWeekday, Direction) -> Unit = { _, _ -> },
    val onRemoveStop: (SeriesWeekday, Direction, Int) -> Unit = { _, _, _ -> },
    val onStopMinutes: (SeriesWeekday, Direction, Int, Int) -> Unit = { _, _, _, _ -> },
    val onCopyDay: (SeriesWeekday, Set<SeriesWeekday>) -> Unit = { _, _ -> },
    val onConfirmCopy: () -> Unit = {},
    val onCancelCopy: () -> Unit = {},
    val onRetryCampusPoints: () -> Unit = {},
    val onContinue: () -> Unit = {},
)

/** Which address the open search sheet is for. */
private sealed interface SheetTarget {
    data object Pickup : SheetTarget
    data class Stop(val day: SeriesWeekday, val dir: Direction) : SheetTarget
}

/**
 * Stateful wrapper: owns the address sheets. [onReview] opens Review with the new draft id (#31 builds that screen).
 * A fresh address entry starts each time a sheet opens.
 */
@Composable
fun CreateSeriesScreen(
    viewModel: CreateSeriesViewModel,
    addressSearch: AddressSearchViewModel,
    onReview: (draftId: String) -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var sheetPickup by rememberSaveable { mutableStateOf(false) }
    var stopDay by rememberSaveable { mutableStateOf<String?>(null) }
    var stopDir by rememberSaveable { mutableStateOf<String?>(null) }
    // The place chosen in the sheet; its minutes are set next, then the stop is added (#192).
    var pendingStop by remember { mutableStateOf<SelectedAddress?>(null) }
    val stopTarget = SeriesWeekday.fromId(stopDay)?.let { d -> Direction.fromId(stopDir)?.let { SheetTarget.Stop(d, it) } }

    LaunchedEffect(Unit) { if (state.campusStatus != OptionsStatus.Loaded) viewModel.loadCampusPoints() }
    LaunchedEffect(state.reviewDraftId) {
        state.reviewDraftId?.let { viewModel.consumeReview(); onReview(it) }
    }
    BackHandler(onBack = onBack)

    CreateSeriesContent(
        state = state,
        today = viewModel.today(),
        actions = CreateSeriesActions(
            onBack = onBack,
            onChoosePickup = { addressSearch.startNewEntry(); sheetPickup = true },
            onStartDate = viewModel::setStartDate,
            onEndDate = viewModel::setEndDate,
            onPrice = viewModel::setPrice,
            onRiders = viewModel::setRiders,
            onVehicle = viewModel::setVehicle,
            onToggleWeekday = viewModel::toggleWeekday,
            onSelectDay = viewModel::selectDay,
            onDepartTime = viewModel::setDepartTime,
            onCampusPoint = viewModel::setCampusPoint,
            onAddStop = { w, d -> addressSearch.startNewEntry(); pendingStop = null; stopDay = w.id; stopDir = d.id },
            onRemoveStop = viewModel::removeStop,
            onStopMinutes = viewModel::setStopMinutes,
            onCopyDay = { w, t -> viewModel.copyDay(w, t) },
            onConfirmCopy = viewModel::confirmCopy,
            onCancelCopy = viewModel::cancelCopy,
            onRetryCampusPoints = viewModel::loadCampusPoints,
            onContinue = viewModel::submit,
        ),
    )
    if (sheetPickup) {
        AddressSearchSheet(
            title = stringResource(R.string.series_pickup_sheet_title),
            viewModel = addressSearch,
            onConfirm = { viewModel.setPickup(it); sheetPickup = false },
            onDismiss = { sheetPickup = false },
            notice = { PublicPlaceNote(stringResource(R.string.series_pickup_hint)) },
        )
    }
    if (stopTarget != null && pendingStop == null) {
        AddressSearchSheet(
            title = stringResource(R.string.series_add_stop_title),
            viewModel = addressSearch,
            onConfirm = { pendingStop = it },
            onDismiss = { stopDay = null; stopDir = null },
            notice = { AddStopNotice() },
        )
    }
    val place = pendingStop
    if (stopTarget != null && place != null) {
        StopTimeDialog(
            place = place.text, initialMinutes = DEFAULT_STOP_MINUTES, confirmLabel = R.string.series_stop_add_confirm,
            onConfirm = { viewModel.addStop(stopTarget.day, stopTarget.dir, StopForm(place, it)); pendingStop = null; stopDay = null; stopDir = null },
            onDismiss = { pendingStop = null; stopDay = null; stopDir = null },
        )
    }
}

private const val DEFAULT_STOP_MINUTES = 5

/** Blank counts as 0 minutes; digits beyond 120 are refused as typed, so the result is always 0..120. */
fun parseStopMinutes(text: String): Int = (text.trim().toIntOrNull() ?: 0).coerceIn(SeriesLimits.STOP_MINUTES_MIN, SeriesLimits.STOP_MINUTES_MAX)

/** The stops note, shown above the address search in the Add a stop sheet. Minutes are set after the place is chosen. */
@Composable
fun AddStopNotice() {
    PublicPlaceNote(stringResource(R.string.series_stop_note))
}

/**
 * Sets the minutes at a stop: after a place is chosen (before the stop is added) and on an added stop (without deleting it).
 * Blank counts as 0; values above 120 are refused as typed (RC-30).
 */
@Composable
fun StopTimeDialog(place: String, initialMinutes: Int, @StringRes confirmLabel: Int, onConfirm: (Int) -> Unit, onDismiss: () -> Unit) {
    var minutes by remember { mutableStateOf(initialMinutes.toString()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.series_stop_time_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(place, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.series_stop_minutes), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = minutes,
                    onValueChange = { v ->
                        val digits = v.filter { it in '0'..'9' }.take(3)
                        if (digits.isEmpty() || digits.toInt() <= SeriesLimits.STOP_MINUTES_MAX) minutes = digits
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(160.dp).testTag(SeriesTags.StopMinutes),
                )
                Text(stringResource(R.string.series_stop_minutes_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(parseStopMinutes(minutes)) }, modifier = Modifier.heightIn(min = 48.dp).testTag(SeriesTags.StopTimeConfirm)) { Text(stringResource(confirmLabel)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.series_cancel)) } },
    )
}

@Composable
private fun PublicPlaceNote(text: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp)) {
        Text(text, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CreateSeriesContent(state: CreateSeriesUiState, today: LocalDate, actions: CreateSeriesActions, modifier: Modifier = Modifier) {
    var datePicker by remember { mutableStateOf<Boolean?>(null) } // true = start, false = end
    var timePicker by remember { mutableStateOf<Pair<SeriesWeekday, Direction>?>(null) }
    var editingStop by remember { mutableStateOf<Triple<SeriesWeekday, Direction, Int>?>(null) }
    var copySheet by remember { mutableStateOf(false) }
    val lessCd = stringResource(R.string.series_riders_less)
    val moreCd = stringResource(R.string.series_riders_more)
    val boxErrors = state.errors.filter { it.path.isEmpty() || !SeriesErrorText.hasInlineSpot(it.path) }
    val scroll = rememberScrollState()
    // The summary box is at the top: bring it into view when it appears.
    LaunchedEffect(boxErrors) { if (boxErrors.isNotEmpty()) scroll.animateScrollTo(0) }

    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.imePadding()) {
            Header(stringResource(R.string.series_title), actions.onBack, SeriesTags.Back)
            Column(Modifier.weight(1f).verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (boxErrors.isNotEmpty()) ErrorBox(boxErrors)

                FormLabel(R.string.series_pickup_label)
                PickerButton(
                    text = state.pickup?.text, placeholder = stringResource(R.string.series_pickup_placeholder),
                    isError = state.errorsAt("pickupSpot").isNotEmpty(), onClick = actions.onChoosePickup, tag = SeriesTags.Pickup,
                )
                ErrorsAt(state, "pickupSpot")
                Text(stringResource(R.string.series_pickup_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        FormLabel(R.string.series_start_date)
                        PickerButton(state.startDate?.let(SeriesDates::display), stringResource(R.string.series_date_placeholder), state.errorsAt("startDate").isNotEmpty(), { datePicker = true }, SeriesTags.StartDate)
                        ErrorsAt(state, "startDate")
                    }
                    Column(Modifier.weight(1f)) {
                        FormLabel(R.string.series_end_date)
                        PickerButton(state.endDate?.let(SeriesDates::display), stringResource(R.string.series_date_placeholder), state.errorsAt("endDate").isNotEmpty(), { datePicker = false }, SeriesTags.EndDate)
                        ErrorsAt(state, "endDate")
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        FormLabel(R.string.series_price)
                        OutlinedTextField(
                            value = state.price, onValueChange = actions.onPrice, singleLine = true,
                            prefix = { Text(stringResource(R.string.series_price_prefix)) },
                            isError = state.errorsAt("priceDollars").isNotEmpty(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth().testTag(SeriesTags.Price),
                        )
                        ErrorsAt(state, "priceDollars")
                    }
                    Column(Modifier.weight(1f)) {
                        FormLabel(R.string.series_riders)
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Button(onClick = { actions.onRiders(state.riders - 1) }, enabled = state.riders > SeriesLimits.RIDERS_MIN, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag(SeriesTags.RidersLess).semantics { contentDescription = lessCd }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("−") }
                            Text(state.riders.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Button(onClick = { actions.onRiders(state.riders + 1) }, enabled = state.riders < SeriesLimits.RIDERS_MAX, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag(SeriesTags.RidersMore).semantics { contentDescription = moreCd }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("+") }
                        }
                        ErrorsAt(state, "maxRiders")
                    }
                }

                FormLabel(R.string.series_vehicle)
                OutlinedTextField(
                    value = state.vehicle, onValueChange = actions.onVehicle, singleLine = true,
                    placeholder = { Text(stringResource(R.string.series_vehicle_placeholder)) },
                    isError = state.errorsAt("vehicle").isNotEmpty(),
                    supportingText = { Text(stringResource(R.string.series_vehicle_count, state.vehicle.length, SeriesLimits.VEHICLE_MAX), Modifier.fillMaxWidth(), textAlign = TextAlign.End) },
                    modifier = Modifier.fillMaxWidth().testTag(SeriesTags.Vehicle),
                )
                ErrorsAt(state, "vehicle")

                FormLabel(R.string.series_weekdays)
                Text(stringResource(R.string.series_weekdays_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SeriesWeekday.entries.forEach { w ->
                        DayChip(
                            selected = w in state.weekdays, enabled = true, onClick = { actions.onToggleWeekday(w) },
                            title = stringResource(w.shortName),
                            sub = if (w in state.weekdays) stringResource(R.string.series_day_driving) else null,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(SeriesTags.weekday(w)),
                            role = Role.Checkbox,
                        )
                    }
                }
                ErrorsAt(state, "weekdays")

                val active = state.activeDay?.takeIf { it in state.weekdays }
                if (active != null) {
                    ScheduleCard(state, active, actions, onPickTime = { w, d -> timePicker = w to d }, onEditStop = { w, d, i -> editingStop = Triple(w, d, i) }, onCopy = { copySheet = true })
                }

                Button(
                    onClick = actions.onContinue,
                    enabled = !state.submitting,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag(SeriesTags.Continue),
                ) { Text(stringResource(if (state.submitting) R.string.series_checking else R.string.series_continue)) }
            }
        }
    }

    datePicker?.let { isStart ->
        val initial = (if (isStart) state.startDate else state.endDate)?.let(SeriesDates::toPickerMillis)
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = initial,
            selectableDates = object : SelectableDates {
                // Past dates are disabled (the server stays authoritative). The end date can't precede the start date.
                override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                    val d = LocalDate.parse(SeriesDates.fromPickerMillis(utcTimeMillis))
                    val floor = if (!isStart) state.startDate?.let { LocalDate.parse(it) }?.takeIf { it.isAfter(today) } ?: today else today
                    return !d.isBefore(floor)
                }
            },
        )
        DatePickerDialog(
            onDismissRequest = { datePicker = null },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { ms -> SeriesDates.fromPickerMillis(ms).let { if (isStart) actions.onStartDate(it) else actions.onEndDate(it) } }
                    datePicker = null
                }) { Text(stringResource(R.string.series_date_ok)) }
            },
            dismissButton = { TextButton(onClick = { datePicker = null }) { Text(stringResource(R.string.series_cancel)) } },
        ) { DatePicker(pickerState) }
    }

    val copySource = state.activeDay?.takeIf { it in state.weekdays }
    if (copySheet && copySource != null) {
        ModalBottomSheet(onDismissRequest = { copySheet = false }) {
            CopyDaysSheetContent(
                source = copySource,
                targets = state.orderedWeekdays.filter { it != copySource }.map { it to state.day(it).isSetUp },
                onCopy = { chosen -> copySheet = false; actions.onCopyDay(copySource, chosen) },
                onCancel = { copySheet = false },
            )
        }
    }
    state.pendingCopy?.let { p ->
        val names = dayList(p.overwrites)
        val sourceName = stringResource(p.source.fullName)
        AlertDialog(
            onDismissRequest = actions.onCancelCopy,
            title = { Text(stringResource(R.string.series_copy_replace_title)) },
            text = { Text(stringResource(R.string.series_copy_replace_body, names, sourceName)) },
            confirmButton = {
                TextButton(onClick = actions.onConfirmCopy, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface), modifier = Modifier.heightIn(min = 48.dp).testTag(SeriesTags.CopyReplaceConfirm)) { Text(stringResource(R.string.series_copy_replace_confirm), fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = actions.onCancelCopy, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface), modifier = Modifier.heightIn(min = 48.dp).testTag(SeriesTags.CopyReplaceCancel)) { Text(stringResource(R.string.series_cancel)) }
            },
        )
    }

    editingStop?.let { (w, d, i) ->
        val stop = state.day(w).leg(d).stops.getOrNull(i)
        if (stop == null) editingStop = null else StopTimeDialog(
            place = stop.address.text, initialMinutes = stop.minutes, confirmLabel = R.string.series_stop_save,
            onConfirm = { actions.onStopMinutes(w, d, i, it); editingStop = null },
            onDismiss = { editingStop = null },
        )
    }

    timePicker?.let { (w, d) ->
        val current = state.day(w).leg(d).departMinutes
        val pickerState = rememberTimePickerState(initialHour = (current ?: 7 * 60 + 30) / 60, initialMinute = (current ?: 7 * 60 + 30) % 60, is24Hour = false)
        AlertDialog(
            onDismissRequest = { timePicker = null },
            confirmButton = {
                TextButton(onClick = { actions.onDepartTime(w, d, SeriesTime.fromPicker(pickerState.hour, pickerState.minute)); timePicker = null }) { Text(stringResource(R.string.series_time_ok)) }
            },
            dismissButton = { TextButton(onClick = { timePicker = null }) { Text(stringResource(R.string.series_cancel)) } },
            text = { TimePicker(pickerState) },
        )
    }
}

@Composable
private fun ErrorBox(errors: List<SeriesError>) {
    Surface(
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.testTag(SeriesTags.ErrorBox),
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.series_errors_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
            errors.forEach { Text(resolve(SeriesErrorText.of(it)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer) }
        }
    }
}

@Composable
internal fun resolve(t: UiText): String {
    val args = t.args.map { if (it is StringRef) stringResource(it.id) else it }
    return stringResource(t.res, *args.toTypedArray())
}

/** Inline errors for exactly [path]. */
@Composable
private fun ErrorsAt(state: CreateSeriesUiState, path: String) {
    state.errorsAt(path).forEach { FormErrorText(resolve(SeriesErrorText.of(it))) }
}

@Composable
private fun PickerButton(text: String?, placeholder: String, isError: Boolean, onClick: () -> Unit, tag: String) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag),
        border = BorderStroke(if (isError) 2.dp else 1.dp, if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline),
    ) {
        Text(
            text ?: placeholder, Modifier.fillMaxWidth(), textAlign = TextAlign.Start, maxLines = 2,
            color = if (text == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleCard(state: CreateSeriesUiState, active: SeriesWeekday, actions: CreateSeriesActions, onPickTime: (SeriesWeekday, Direction) -> Unit, onEditStop: (SeriesWeekday, Direction, Int) -> Unit, onCopy: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(top = 8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.series_schedule_title, stringResource(active.fullName)), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            HorizontalDivider()
            Text(stringResource(R.string.series_edit_days_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SeriesWeekday.entries.forEach { w ->
                    EditDayButton(
                        day = w, active = w == active, enabled = w in state.weekdays,
                        status = if (w in state.weekdays) stringResource(if (state.day(w).complete) R.string.series_day_done else R.string.series_day_todo) else null,
                        onClick = { actions.onSelectDay(w) }, modifier = Modifier.weight(1f),
                    )
                }
            }
            HorizontalDivider()
            ErrorsAt(state, "days.${active.id}")
            Direction.entries.forEach { dir -> LegSection(state, active, dir, actions, onPickTime, onEditStop) }
            if (state.weekdays.size > 1) {
                HorizontalDivider()
                val canCopy = state.day(active).isSetUp
                OutlinedButton(onClick = onCopy, enabled = canCopy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(SeriesTags.CopyButton)) {
                    Text(stringResource(R.string.series_copy_button))
                }
                state.copyNote?.let { n ->
                    Text(
                        stringResource(R.string.series_copy_done, stringResource(n.source.fullName), dayList(n.targets)),
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag(SeriesTags.CopyDone).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (!canCopy) Text(stringResource(R.string.series_copy_need_plan), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** "Monday", "Monday and Friday", "Monday, Wednesday and Friday" (same style as the bulk-request names). */
@Composable
internal fun dayList(days: List<SeriesWeekday>): String {
    val names = days.map { stringResource(it.fullName) }
    return if (names.size <= 1) names.joinToString("") else stringResource(R.string.host_bulk_list_and, names.dropLast(1).joinToString(", "), names.last())
}

/**
 * Day checkboxes for "copy this day" (#200): the other days the host drives. A day that already has a plan says so; the
 * host is asked again before it is replaced. Nothing is chosen at first, so Copy stays off until a day is ticked.
 */
@Composable
fun CopyDaysSheetContent(
    source: SeriesWeekday,
    targets: List<Pair<SeriesWeekday, Boolean>>,
    onCopy: (Set<SeriesWeekday>) -> Unit,
    onCancel: () -> Unit,
    initialSelected: Set<SeriesWeekday> = emptySet(),
) {
    var chosen by remember { mutableStateOf(initialSelected) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.series_copy_title, stringResource(source.fullName)), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.series_copy_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        targets.forEach { (w, hasPlan) ->
            val on = w in chosen
            val cd = stringResource(R.string.series_copy_day_cd, stringResource(w.fullName))
            val planText = stringResource(R.string.series_copy_has_plan)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(value = on, role = Role.Checkbox, onValueChange = { chosen = if (it) chosen + w else chosen - w })
                    .semantics { contentDescription = if (hasPlan) "$cd, $planText" else cd }
                    .testTag(SeriesTags.copyDay(w)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = on, onCheckedChange = null)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(stringResource(w.fullName), style = MaterialTheme.typography.bodyLarge)
                    if (hasPlan) Text(planText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextButton(onClick = onCancel, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface), modifier = Modifier.heightIn(min = 48.dp).testTag(SeriesTags.CopyCancel)) { Text(stringResource(R.string.series_cancel)) }
            Button(onClick = { onCopy(chosen) }, enabled = chosen.isNotEmpty(), modifier = Modifier.heightIn(min = 48.dp).testTag(SeriesTags.CopyConfirm)) {
                Text(stringResource(R.string.series_copy_confirm))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LegSection(state: CreateSeriesUiState, w: SeriesWeekday, dir: Direction, actions: CreateSeriesActions, onPickTime: (SeriesWeekday, Direction) -> Unit, onEditStop: (SeriesWeekday, Direction, Int) -> Unit) {
    val leg = state.day(w).leg(dir)
    val base = "days.${w.id}.${dir.id}"
    val toCampus = dir == Direction.ToCampus
    val removeCd = stringResource(R.string.series_stop_remove)
    @Composable fun timeField() {
        FormLabel(if (toCampus) R.string.series_leave_pickup else R.string.series_leave_campus)
        PickerButton(leg.departMinutes?.let(SeriesTime::format12), stringResource(R.string.series_time_placeholder), state.errorsAt("$base.departTime").isNotEmpty(), { onPickTime(w, dir) }, SeriesTags.depart(dir))
        ErrorsAt(state, "$base.departTime")
    }
    @Composable fun campusChips() {
        FormLabel(if (toCampus) R.string.series_dropoff_point else R.string.series_pickup_point)
        when (state.campusStatus) {
            OptionsStatus.Loading -> Text(stringResource(R.string.series_checking), style = MaterialTheme.typography.bodySmall)
            OptionsStatus.Failed -> {
                FormErrorText(stringResource(R.string.series_campus_failed))
                OutlinedButton(onClick = actions.onRetryCampusPoints) { Text(stringResource(R.string.session_retry)) }
            }
            OptionsStatus.Loaded -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.campusPoints.forEach { p: CampusPoint ->
                    FilterChip(selected = leg.campusPointId == p.id, onClick = { actions.onCampusPoint(w, dir, p.id) }, label = { Text(p.name) }, modifier = Modifier.testTag(SeriesTags.campusPoint(dir, p.id)))
                }
            }
        }
        ErrorsAt(state, "$base.campusPointId")
    }
    @Composable fun stops() {
        leg.stops.forEachIndexed { i, stop ->
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp)) {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(stop.address.text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.series_stop_summary, stop.minutes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { onEditStop(w, dir, i) }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface), modifier = Modifier.heightIn(min = 48.dp).testTag(SeriesTags.changeStopTime(dir, i))) { Text(stringResource(R.string.series_stop_change_time)) }
                    IconButton(onClick = { actions.onRemoveStop(w, dir, i) }, modifier = Modifier.semantics { contentDescription = removeCd }) { Text("✕") }
                }
            }
            ErrorsAt(state, "$base.stops.$i.address")
            ErrorsAt(state, "$base.stops.$i.minutes")
        }
        ErrorsAt(state, "$base.stops")
        if (leg.stops.size >= SeriesLimits.MAX_STOPS_PER_DIRECTION) {
            Text(stringResource(R.string.series_stops_full, SeriesLimits.MAX_STOPS_PER_DIRECTION), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            OutlinedButton(onClick = { actions.onAddStop(w, dir) }, modifier = Modifier.fillMaxWidth().testTag(SeriesTags.addStop(dir))) { Text("+  " + stringResource(R.string.series_add_stop)) }
        }
    }

    Surface(color = MaterialTheme.colorScheme.background, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(if (toCampus) R.string.series_to_campus else R.string.series_from_campus).uppercase(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ErrorsAt(state, base)
            if (toCampus) { timeField(); stops(); campusChips() } else { campusChips(); timeField(); stops() }
        }
    }
}

/** A weekday chip with an optional second line ("driving", "done"). Own padding so the labels fit five across a phone. */
@Composable
internal fun DayChip(
    selected: Boolean, enabled: Boolean, onClick: () -> Unit, title: String, sub: String?, modifier: Modifier = Modifier,
    /** [Role.Tab] where the chips switch the day shown (selected is announced); [Role.Checkbox] where they toggle days. Null keeps the default. */
    role: Role? = null,
    /** Lines allowed for [sub]; more than one lets a longer word such as "no trips left" wrap. */
    subMaxLines: Int = 1,
    /** Details screens: a day that can't be picked gets a dashed border, an open one a solid dark border, so state isn't colour alone (P-03). */
    markAvailability: Boolean = false,
) {
    val outline = MaterialTheme.colorScheme.outline
    val dashed = markAvailability && !enabled && !selected
    val dashedMod = if (dashed) Modifier.drawWithContent {
        drawContent()
        val w = 1.5.dp.toPx()
        drawRoundRect(
            color = outline, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), cornerRadius = CornerRadius(8.dp.toPx()),
            style = Stroke(width = w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))),
        )
    } else Modifier
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.then(dashedMod).semantics {
            if (role != null) this.role = role
            if (role == Role.Tab) this.selected = selected
            if (role == Role.Checkbox) toggleableState = if (selected) ToggleableState.On else ToggleableState.Off
        },
        shape = RoundedCornerShape(8.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        contentColor = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        border = if (dashed) null else BorderStroke(if (markAvailability && enabled && !selected) 1.5.dp else 1.dp, if (selected || (markAvailability && enabled)) outline else MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelLarge)
            if (sub != null && subMaxLines > 1) Text(sub, maxLines = subMaxLines, textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.sp, lineHeight = 12.sp))
            else if (sub != null) Text(sub, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.sp))
        }
    }
}


/**
 * Opens one day's plan (under the "Edit a day's plan" heading, so the buttons don't repeat "Edit"). Deliberately unlike [DayChip]: a pill outline button, never filled with the
 * primary colour that marks a chosen day. Unselected days are disabled (their setup is kept but hidden). 48dp minimum.
 */
@Composable
private fun EditDayButton(day: SeriesWeekday, active: Boolean, enabled: Boolean, status: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(day.shortName), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            if (status != null) Text(status, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.sp), maxLines = 1, softWrap = false)
        }
    }
    val m = modifier.heightIn(min = 56.dp).testTag(SeriesTags.editDay(day))
    val pad = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp, vertical = 4.dp)
    val a11y = stringResource(R.string.series_edit_day_cd, stringResource(day.fullName))
    if (active) {
        FilledTonalButton(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(50), contentPadding = pad, modifier = m.semantics { contentDescription = a11y; selected = true }, content = content)
    } else {
        OutlinedButton(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(50), contentPadding = pad, modifier = m.semantics { contentDescription = a11y; selected = false }, content = content)
    }
}
