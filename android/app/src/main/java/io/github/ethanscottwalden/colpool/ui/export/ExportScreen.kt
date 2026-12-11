package io.github.ethanscottwalden.colpool.ui.export

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ethanscottwalden.colpool.R
import io.github.ethanscottwalden.colpool.ui.shell.NavIcons
import io.github.ethanscottwalden.colpool.ui.shell.Quiet
import io.github.ethanscottwalden.colpool.data.export.ExportSummary
import io.github.ethanscottwalden.colpool.ui.series.SeriesDates
import java.time.LocalDate

object ExportTags {
    const val From = "export_from"
    const val To = "export_to"
    const val Generate = "export_generate"
    const val Share = "export_share"
    const val FileName = "export_file_name"
    const val Summary = "export_summary"
    const val Error = "export_error"
}

/** Prototype green for the staff header (26-export-carpool-data.png); dark text on it has strong contrast. */
private val StaffGreen = Color(0xFFCDE5C4)

class ExportActions(
    val onFrom: (LocalDate) -> Unit = {},
    val onTo: (LocalDate) -> Unit = {},
    val onGenerate: () -> Unit = {},
    val onShare: () -> Unit = {},
    val onLogOut: () -> Unit = {},
)

/** University staff's only screen: Export Carpool Data. No tabs and no footer. */
@Composable
fun ExportScreen(vm: ExportViewModel, onLogOut: () -> Unit, modifier: Modifier = Modifier) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Opens the Android share sheet for the saved file, once.
    LaunchedEffect(state.shareUri) {
        state.shareUri?.let { uri ->
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/csv"
                putExtra(Intent.EXTRA_STREAM, Uri.parse(uri))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(send, null))
            vm.shareHandled()
        }
    }
    ExportContent(
        state, vm.today(),
        ExportActions(vm::setFrom, vm::setTo, vm::generate, vm::share, onLogOut),
        modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportContent(state: ExportUiState, today: LocalDate, actions: ExportActions, modifier: Modifier = Modifier) {
    var picking by rememberSaveable { mutableStateOf<Boolean?>(null) } // true = From, false = To
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column {
            Row(
                Modifier.fillMaxWidth().background(StaffGreen).statusBarsPadding().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.staff_kicker), style = MaterialTheme.typography.labelMedium)
                    Text(stringResource(R.string.staff_title), style = MaterialTheme.typography.headlineSmall)
                }
                OutlinedButton(
                    onClick = actions.onLogOut,
                    modifier = Modifier.heightIn(min = 48.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.onBackground),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onBackground),
                ) { Text(stringResource(R.string.log_out)) }
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    state.email?.let { stringResource(R.string.export_signed_in, it) } ?: stringResource(R.string.export_choose_range),
                    style = MaterialTheme.typography.bodyMedium,
                )
                // Large text: the two fields stack so a date never breaks across lines.
                val stacked = LocalDensity.current.fontScale > 1.3f
                val fields = @Composable { m: Modifier ->
                    DateField(R.string.export_from, state.from, !state.busy, ExportTags.From, m) { picking = true }
                    DateField(R.string.export_to, state.to, !state.busy, ExportTags.To, m) { picking = false }
                }
                if (stacked) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { fields(Modifier.fillMaxWidth()) }
                else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { fields(Modifier.weight(1f)) }
                state.errorText?.let {
                    Text(stringResource(it), Modifier.testTag(ExportTags.Error).semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                Button(onClick = actions.onGenerate, enabled = !state.busy, modifier = Modifier.fillMaxWidth().testTag(ExportTags.Generate)) {
                    Text(stringResource(if (state.busy && state.result == null) R.string.export_generating else R.string.export_generate))
                }
                state.result?.let { shown ->
                    SummaryCard(ExportRules.rangeTitle(shown.from, shown.to, today), shown.file.summary)
                    val shareCd = stringResource(R.string.export_share_cd, shown.file.fileName)
                    Button(onClick = actions.onShare, enabled = !state.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(ExportTags.Share).semantics { contentDescription = shareCd }) {
                        Text(stringResource(R.string.export_share), Modifier.clearAndSetSemantics {})
                    }
                    Text(shown.file.fileName, Modifier.fillMaxWidth().testTag(ExportTags.FileName), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
        }
    }

    picking?.let { isFrom ->
        val current = if (isFrom) state.from else state.to
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = SeriesDates.toPickerMillis(current.toString()),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = ExportRules.selectable(LocalDate.parse(SeriesDates.fromPickerMillis(utcTimeMillis)), today)
                override fun isSelectableYear(year: Int): Boolean = year <= today.year
            },
        )
        DatePickerDialog(
            onDismissRequest = { picking = null },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { ms ->
                        val d = LocalDate.parse(SeriesDates.fromPickerMillis(ms))
                        if (isFrom) actions.onFrom(d) else actions.onTo(d)
                    }
                    picking = null
                }) { Text(stringResource(R.string.export_date_ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.export_date_cancel)) } },
        ) { DatePicker(pickerState) }
    }
}

@Composable
private fun DateField(label: Int, date: LocalDate, enabled: Boolean, tag: String, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier) {
        val name = stringResource(label)
        val cd = stringResource(R.string.export_date_cd, name, ExportRules.dateText(date))
        // The button announces its own label ("From date, 10/05/2026"); the visible label is not read twice.
        Text(name, Modifier.padding(bottom = 4.dp).clearAndSetSemantics {}, style = MaterialTheme.typography.labelLarge)
        OutlinedButton(
            onClick = onClick, enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag).semantics { contentDescription = cd },
            border = Quiet.border(enabled),
            colors = Quiet.colors(),
        ) {
            Text(ExportRules.dateText(date), Modifier.weight(1f), textAlign = TextAlign.Start, fontWeight = FontWeight.Normal)
            Icon(NavIcons.Calendar, contentDescription = null, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun SummaryCard(title: String, s: ExportSummary) {
    Card(
        Modifier.fillMaxWidth().testTag(ExportTags.Summary),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(
                    stringResource(R.string.export_scheduled),
                    Modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tile(R.string.export_tile_rider_trips, s.riderTrips.toString(), Modifier.weight(1f))
                Tile(R.string.export_tile_passenger_miles, ExportRules.milesText(s.passengerMiles), Modifier.weight(1f))
                Tile(R.string.export_tile_vehicle_miles, ExportRules.milesText(s.vehicleMiles), Modifier.weight(1f))
            }
            Text(
                stringResource(R.string.export_counts, pluralStringResource(R.plurals.export_rows, s.rows, s.rows), pluralStringResource(R.plurals.export_students, s.students, s.students)),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (s.rows == 0) Text(stringResource(R.string.export_empty), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.export_note), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Tile(label: Int, value: String, modifier: Modifier) {
    Column(
        modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)).padding(horizontal = 4.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, fontSize = 11.sp, letterSpacing = 0.sp, textAlign = TextAlign.Center)
    }
}
