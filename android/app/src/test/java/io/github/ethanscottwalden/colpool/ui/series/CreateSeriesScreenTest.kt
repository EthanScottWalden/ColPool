package io.github.ethanscottwalden.colpool.ui.series

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import io.github.ethanscottwalden.colpool.ui.address.AddressSearchState
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertIsDisplayed
import io.github.ethanscottwalden.colpool.ui.series.SeriesTestData.TODAY
import io.github.ethanscottwalden.colpool.ui.theme.ColPoolTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** UI checks of the limits the screen enforces. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h2100dp-xxhdpi", application = Application::class)
class CreateSeriesScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun show(state: CreateSeriesUiState, actions: CreateSeriesActions = CreateSeriesActions()) =
        composeRule.setContent { ColPoolTheme { CreateSeriesContent(state, TODAY, actions) } }

    @Test fun eleventhStopCannotBeAdded() {
        val full = SeriesTestData.filled().let {
            val wed = it.day(SeriesWeekday.Wed)
            it.copy(days = it.days + (SeriesWeekday.Wed to wed.withLeg(Direction.ToCampus, wed.toCampus.copy(stops = List(SeriesLimits.MAX_STOPS_PER_DIRECTION) { SeriesTestData.stop() }))))
        }
        show(full)
        composeRule.onNodeWithTag(SeriesTags.addStop(Direction.ToCampus)).assertDoesNotExist()
        composeRule.onNodeWithTag(SeriesTags.addStop(Direction.FromCampus)).assertExists()
    }

    @Test fun ridersStepperStopsAtOneAndSix() {
        show(SeriesTestData.filled().copy(riders = 1))
        composeRule.onNodeWithTag(SeriesTags.RidersLess).assertIsNotEnabled()
        composeRule.onNodeWithTag(SeriesTags.RidersMore).assertIsEnabled()
    }

    @Test fun ridersMaxDisablesMore() {
        show(SeriesTestData.filled().copy(riders = 6))
        composeRule.onNodeWithTag(SeriesTags.RidersMore).assertIsNotEnabled()
    }

    @Test fun onlyMondayToFridayChipsExist() {
        show(SeriesTestData.filled())
        SeriesWeekday.entries.forEach { composeRule.onNodeWithTag(SeriesTags.weekday(it)).assertExists() }
        assertEquals(5, SeriesWeekday.entries.size)
    }

    @Test fun continueCallsTheAction() {
        var n = 0
        show(SeriesTestData.filled(), CreateSeriesActions(onContinue = { n++ }))
        composeRule.onNodeWithTag(SeriesTags.Continue).performScrollTo().performClick()
        assertEquals(1, n)
    }

    @Test fun wholeFormErrorsShowInTheBox() {
        show(SeriesTestData.filled().copy(errors = listOf(io.github.ethanscottwalden.colpool.data.series.SeriesError("unavailable", ""))))
        composeRule.onNodeWithTag(SeriesTags.ErrorBox).assertIsDisplayed()
    }

    @Test fun tappingEditOnAnAddedStopOpensItsSheet() {
        var opened: List<Any>? = null
        show(SeriesTestData.filled(), CreateSeriesActions(onEditStop = { w, d, i -> opened = listOf(w, d, i) }))
        composeRule.onNodeWithTag(SeriesTags.editStop(Direction.ToCampus, 0)).performScrollTo().performClick()
        assertEquals(listOf(SeriesWeekday.Wed, Direction.ToCampus, 0), opened)
    }

    private fun showSheet(draft: StopSheetDraft, editing: Boolean, onConfirm: () -> Unit = {}, onRemove: (() -> Unit)? = null, onCancel: () -> Unit = {}) =
        composeRule.setContent {
            ColPoolTheme {
                var d by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(draft) }
                StopSheetContent(editing, d, AddressSearchState(), {}, {}, { d = d.withMinutesText(it) }, onConfirm, onRemove, onCancel)
            }
        }

    @Test fun addButtonIsOffUntilAPlaceIsChosen() {
        showSheet(StopSheetDraft.forNew(), editing = false)
        composeRule.onNodeWithTag(SeriesTags.StopConfirm).assertIsNotEnabled()
    }

    @Test fun addButtonEnabledOnceAPlaceIsChosenAndTurnsOffWhenMinutesAreCleared() {
        showSheet(StopSheetDraft(SeriesTestData.STARBUCKS, "5"), editing = false)
        composeRule.onNodeWithTag(SeriesTags.StopConfirm).assertIsEnabled()
        composeRule.onNodeWithTag(SeriesTags.StopMinutes).performTextReplacement("")
        composeRule.onNodeWithTag(SeriesTags.StopConfirm).assertIsNotEnabled()
        composeRule.onNodeWithTag(SeriesTags.StopMinutes).performTextReplacement("120")
        composeRule.onNodeWithTag(SeriesTags.StopConfirm).assertIsEnabled()
    }

    @Test fun editSheetOffersSaveCancelAndRemove() {
        var confirmed = 0; var removed = 0; var cancelled = 0
        showSheet(StopSheetDraft.forStop(SeriesTestData.stop(minutes = 9)), editing = true, { confirmed++ }, { removed++ }, { cancelled++ })
        composeRule.onNodeWithTag(SeriesTags.StopMinutes).assertTextContains("9")
        composeRule.onNodeWithTag(SeriesTags.StopRemove).performScrollTo().performClick()
        composeRule.onNodeWithTag(SeriesTags.StopCancel).performScrollTo().performClick()
        composeRule.onNodeWithTag(SeriesTags.StopConfirm).performScrollTo().performClick()
        assertEquals(listOf(1, 1, 1), listOf(confirmed, removed, cancelled))
    }

    @Test fun addSheetHasNoRemoveButton() {
        showSheet(StopSheetDraft.forNew(), editing = false)
        composeRule.onNodeWithTag(SeriesTags.StopRemove).assertDoesNotExist()
    }

    @Test fun unselectedDayCannotBeEdited() {
        show(SeriesTestData.filled())
        composeRule.onNodeWithTag(SeriesTags.editDay(SeriesWeekday.Tue)).assertIsNotEnabled()
        composeRule.onNodeWithTag(SeriesTags.editDay(SeriesWeekday.Mon)).assertIsEnabled()
    }
}
