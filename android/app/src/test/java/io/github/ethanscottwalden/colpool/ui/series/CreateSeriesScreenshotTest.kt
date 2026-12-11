package io.github.ethanscottwalden.colpool.ui.series

import android.app.Application
import androidx.compose.material3.Surface
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.ethanscottwalden.colpool.data.places.AddressSuggestion
import io.github.ethanscottwalden.colpool.data.series.SeriesError
import io.github.ethanscottwalden.colpool.ui.address.AddressSearchState
import io.github.ethanscottwalden.colpool.ui.profile.OptionsStatus
import io.github.ethanscottwalden.colpool.ui.series.SeriesTestData.TODAY
import io.github.ethanscottwalden.colpool.ui.theme.ColPoolTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Screenshot tests of Create Series. Made-up data only. Goldens: app/src/test/screenshots/create_series_*.png */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h2100dp-xxhdpi", application = Application::class)
class CreateSeriesScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun shoot(name: String, state: CreateSeriesUiState) {
        composeRule.setContent { ColPoolTheme { CreateSeriesContent(state, TODAY, CreateSeriesActions()) } }
        composeRule.onRoot().captureRoboImage("src/test/screenshots/create_series_$name.png")
    }

    private val empty = CreateSeriesUiState(campusStatus = OptionsStatus.Loaded, campusPoints = SeriesTestData.CAMPUS_POINTS)

    @Config(sdk = [36], qualifiers = "w360dp-h900dp-xxhdpi", application = Application::class)
    @Test fun empty() = shoot("empty", empty)

    @Test fun filled() = shoot("filled", SeriesTestData.filled())

    @Test fun errors() {
        val s = SeriesTestData.filled().let {
            it.copy(
                vehicle = "",
                price = "150",
                endDate = "2026-11-27",
                days = it.days + (SeriesWeekday.Wed to it.day(SeriesWeekday.Wed).let { d -> d.withLeg(Direction.FromCampus, d.fromCampus.copy(departMinutes = null)) }),
                errors = listOf(
                    SeriesError("hostingLimitReached", "", mapOf("limit" to 5)),
                    SeriesError("noDateOnWeekdays", ""),
                    SeriesError("required", "vehicle"),
                    SeriesError("outOfRange", "priceDollars", mapOf("min" to 1, "max" to 99)),
                    SeriesError("endBeforeStart", "endDate"),
                    SeriesError("hostingWeekdayOverlap", "days.wed", mapOf("weekday" to "wed")),
                    SeriesError("routeNotFound", "days.wed.toCampus.stops.0.address"),
                    SeriesError("required", "days.wed.fromCampus.departTime"),
                ),
            )
        }
        shoot("errors", s)
    }

    private val stopSuggestions = AddressSearchState(
        query = "Starbucks",
        suggestions = listOf(
            AddressSuggestion("p1", "Starbucks", "3750 University Ave, Riverside, CA"),
            AddressSuggestion("p2", "Starbucks", "Magnolia Ave, Riverside, CA"),
        ),
    )

    private fun shootStopSheet(name: String, editing: Boolean, draft: StopSheetDraft, search: AddressSearchState) {
        composeRule.setContent {
            ColPoolTheme {
                Surface { StopSheetContent(editing, draft, search, {}, {}, {}, {}, if (editing) ({}) else null, {}) }
            }
        }
        composeRule.onRoot().captureRoboImage("src/test/screenshots/create_series_$name.png")
    }

    /** The empty add-stop sheet: no place yet, so "Add stop" is disabled. */
    @Config(sdk = [36], qualifiers = "w360dp-h1100dp-xxhdpi", application = Application::class)
    @Test fun addStopSheet() = shootStopSheet("add_stop_sheet", false, StopSheetDraft.forNew(), stopSuggestions)

    /** A place has been picked and the minutes are valid: "Add stop" is enabled. */
    @Config(sdk = [36], qualifiers = "w360dp-h1100dp-xxhdpi", application = Application::class)
    @Test fun addStopSheetFilled() =
        shootStopSheet("add_stop_sheet_filled", false, StopSheetDraft(SeriesTestData.STARBUCKS, "5"), AddressSearchState(query = SeriesTestData.STARBUCKS.text, selected = SeriesTestData.STARBUCKS))

    /** Editing an added stop: pre-filled, with Save, Cancel and "Remove this stop". */
    @Config(sdk = [36], qualifiers = "w360dp-h1100dp-xxhdpi", application = Application::class)
    @Test fun editStopSheet() = shootStopSheet("edit_stop_sheet", true, StopSheetDraft.forStop(SeriesTestData.stop(minutes = 8)), AddressSearchState())

    /** Day selection chips and the separate "Edit a day's plan" buttons, Tuesday is turned off but keeps its setup (hidden). */
    @Config(sdk = [36], qualifiers = "w360dp-h1500dp-xxhdpi", application = Application::class)
    @Test fun daySelectionAndEditing() {
        val s = SeriesTestData.filled().let { it.copy(weekdays = it.weekdays + SeriesWeekday.Fri, days = it.days + (SeriesWeekday.Fri to DayForm()) + (SeriesWeekday.Tue to it.day(SeriesWeekday.Mon)), activeDay = SeriesWeekday.Mon) }
        shoot("day_selection", s)
    }

    /** Monday filled in (with a stop), Wednesday and Friday driven; the "copy this day" action sits under the schedule. */
    @Config(sdk = [36], qualifiers = "w360dp-h2000dp-xxhdpi", application = Application::class)
    @Test fun copyAction() = shoot("copy_action", copyState())

    /** Just after a copy: the message under the copy button (also announced by TalkBack). */
    @Config(sdk = [36], qualifiers = "w360dp-h2000dp-xxhdpi", application = Application::class)
    @Test fun copyDone() = shoot("copy_done", copyState().copy(copyNote = CopyNote(SeriesWeekday.Wed, listOf(SeriesWeekday.Mon, SeriesWeekday.Fri))))

    private fun copyState() = SeriesTestData.filled().let {
        it.copy(weekdays = it.weekdays + SeriesWeekday.Fri, days = it.days + (SeriesWeekday.Fri to DayForm()), activeDay = SeriesWeekday.Wed)
    }

    /** The day picker: Wednesday is being copied; Monday already has a plan (not ticked), Friday is empty and ticked. */
    @Test fun copyDayPicker() {
        composeRule.setContent {
            ColPoolTheme {
                Surface {
                    CopyDaysSheetContent(
                        source = SeriesWeekday.Wed,
                        targets = listOf(SeriesWeekday.Mon to true, SeriesWeekday.Fri to false),
                        onCopy = {}, onCancel = {}, initialSelected = setOf(SeriesWeekday.Fri),
                    )
                }
            }
        }
        composeRule.onRoot().captureRoboImage("src/test/screenshots/create_series_copy_day_picker.png")
    }

    /** Monday already has its own plan, so the host is asked before it is replaced. */
    @Test fun copyReplaceConfirmation() =
        shoot("copy_replace_confirm", copyState().copy(pendingCopy = PendingCopy(SeriesWeekday.Wed, listOf(SeriesWeekday.Mon, SeriesWeekday.Fri), listOf(SeriesWeekday.Mon))))
}
