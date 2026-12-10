package io.github.ethanscottwalden.colpool.ui.series

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ethanscottwalden.colpool.R
import io.github.ethanscottwalden.colpool.data.places.SelectedAddress
import io.github.ethanscottwalden.colpool.ui.address.AddressSearchContent
import io.github.ethanscottwalden.colpool.ui.address.AddressSearchState
import io.github.ethanscottwalden.colpool.ui.address.AddressSearchViewModel
import io.github.ethanscottwalden.colpool.ui.shell.Quiet

const val DEFAULT_STOP_MINUTES = 5

/**
 * What the add/edit stop sheet holds before the person confirms (#247). Nothing reaches the form until
 * [toStop] is passed to the ViewModel, so dismissing the sheet leaves the stops untouched.
 */
data class StopSheetDraft(val place: SelectedAddress?, val minutesText: String) {
    /** The minutes, or null while the field is blank or out of range. */
    val minutes: Int? get() = minutesText.toIntOrNull()?.takeIf { it in SeriesLimits.STOP_MINUTES_MIN..SeriesLimits.STOP_MINUTES_MAX }
    val canConfirm: Boolean get() = place != null && minutes != null

    fun withPlace(p: SelectedAddress) = copy(place = p)

    /** Keeps digits only; a value above 120 is refused as typed (RC-30), so the previous text stays. */
    fun withMinutesText(raw: String): StopSheetDraft {
        val digits = raw.filter { it in '0'..'9' }.take(3)
        return if (digits.isEmpty() || digits.toInt() <= SeriesLimits.STOP_MINUTES_MAX) copy(minutesText = digits) else this
    }

    fun toStop(): StopForm? = place?.let { p -> minutes?.let { StopForm(p, it) } }

    companion object {
        /** Survives rotation: place text, id and coordinates plus the typed minutes. */
        val Saver: androidx.compose.runtime.saveable.Saver<StopSheetDraft, Any> = listSaver(
            save = { d ->
                listOf(d.minutesText, d.place?.text, d.place?.placeId, d.place?.lat, d.place?.lng)
            },
            restore = { l ->
                val place = (l[1] as String?)?.let { SelectedAddress(it, l[2] as String, l[3] as Double, l[4] as Double) }
                StopSheetDraft(place, l[0] as String)
            },
        )
        fun forNew() = StopSheetDraft(null, DEFAULT_STOP_MINUTES.toString())
        fun forStop(stop: StopForm) = StopSheetDraft(stop.address, stop.minutes.toString())
    }
}

/**
 * The one bottom sheet for adding a stop ([existing] null) or editing one. Picking a place only fills the sheet;
 * the confirm button adds or saves. [onRemove] is shown only when editing. Dismissing calls [onDismiss] and changes nothing.
 * Call [AddressSearchViewModel.startNewEntry] before showing it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StopSheet(
    existing: StopForm?,
    viewModel: AddressSearchViewModel,
    onConfirm: (StopForm) -> Unit,
    onRemove: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val search by viewModel.state.collectAsStateWithLifecycle()
    var draft by rememberSaveable(stateSaver = StopSheetDraft.Saver) { mutableStateOf(existing?.let(StopSheetDraft::forStop) ?: StopSheetDraft.forNew()) }
    // A resolved suggestion fills the place; the stop is not added until the button is tapped.
    LaunchedEffect(search.selected) { search.selected?.let { draft = draft.withPlace(it) } }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        StopSheetContent(
            editing = existing != null,
            draft = draft,
            search = search,
            onQueryChange = viewModel::onQueryChange,
            onSuggestionClick = viewModel::onSuggestionChosen,
            onMinutesChange = { draft = draft.withMinutesText(it) },
            onConfirm = { draft.toStop()?.let(onConfirm) },
            onRemove = onRemove,
            onCancel = onDismiss,
        )
    }
}

/** Stateless content of the stop sheet. */
@Composable
fun StopSheetContent(
    editing: Boolean,
    draft: StopSheetDraft,
    search: AddressSearchState,
    onQueryChange: (String) -> Unit,
    onSuggestionClick: (io.github.ethanscottwalden.colpool.data.places.AddressSuggestion) -> Unit,
    onMinutesChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onRemove: (() -> Unit)?,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    progressForTest: Float? = null,
) {
    AddressSearchContent(
        title = stringResource(if (editing) R.string.series_edit_stop_title else R.string.series_add_stop_title),
        // Once the choice is shown above, the suggestion list is hidden so the minutes and buttons stay in reach.
        state = if (search.selected != null) search.copy(suggestions = emptyList()) else search,
        onQueryChange = onQueryChange,
        onSuggestionClick = onSuggestionClick,
        onClose = onCancel,
        modifier = modifier,
        notice = {
            AddStopNotice()
            Column(Modifier.padding(top = 12.dp)) {
                Text(stringResource(R.string.series_stop_place_label), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    draft.place?.text ?: stringResource(R.string.series_stop_place_none),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (draft.place != null) FontWeight.Bold else FontWeight.Normal,
                    color = if (draft.place != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(SeriesTags.StopPlace),
                )
            }
        },
        progressForTest = progressForTest,
        footer = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 16.dp, bottom = 16.dp)) {
                Text(stringResource(R.string.series_stop_minutes), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = draft.minutesText,
                    onValueChange = onMinutesChange,
                    singleLine = true,
                    isError = draft.minutes == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(160.dp).testTag(SeriesTags.StopMinutes),
                )
                Text(
                    stringResource(if (draft.minutes == null) R.string.series_stop_minutes_invalid else R.string.series_stop_minutes_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (draft.minutes == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Button(
                    onClick = onConfirm,
                    enabled = draft.canConfirm,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(SeriesTags.StopConfirm),
                ) { Text(stringResource(if (editing) R.string.series_stop_save else R.string.series_stop_add_confirm)) }
                OutlinedButton(
                    onClick = onCancel, colors = Quiet.colors(), border = Quiet.border(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(SeriesTags.StopCancel),
                ) { Text(stringResource(R.string.series_cancel)) }
                if (onRemove != null) {
                    // Destructive: error colours, and set apart from Save/Cancel (#192 rule).
                    HorizontalDivider(Modifier.padding(top = 16.dp, bottom = 8.dp))
                    OutlinedButton(
                        onClick = onRemove,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(SeriesTags.StopRemove),
                    ) { Text(stringResource(R.string.series_stop_remove)) }
                }
            }
        },
    )
}
