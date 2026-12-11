package io.github.ethanscottwalden.colpool.ui.export

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.ethanscottwalden.colpool.R
import io.github.ethanscottwalden.colpool.ui.theme.ColPoolTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xxhdpi", application = Application::class)
class ExportScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val today = LocalDate.of(2026, 10, 30)
    private val base = ExportUiState(from = LocalDate.of(2026, 10, 5), to = today, email = "staff.demo@calbaptist.edu")

    private fun show(state: ExportUiState, actions: ExportActions = ExportActions()) =
        composeRule.setContent { ColPoolTheme { ExportContent(state, today, actions) } }

    private fun shown(file: io.github.ethanscottwalden.colpool.data.export.ExportFile) = base.copy(result = ExportShown(base.from, base.to, file))

    @Test fun formShowsEmailDatesAndNothingElse() {
        show(base)
        composeRule.onNodeWithText("Signed in as staff.demo@calbaptist.edu. Choose a date range to export scheduled student carpool trips.").assertIsDisplayed()
        composeRule.onNodeWithText("10/05/2026").assertIsDisplayed()
        composeRule.onNodeWithText("10/30/2026").assertIsDisplayed()
        composeRule.onNodeWithTag(ExportTags.Generate).assertIsEnabled()
        composeRule.onNodeWithTag(ExportTags.Summary).assertDoesNotExist()
    }

    @Test fun summaryShowsOneDecimalMilesAndPluralCounts() {
        show(shown(ExportTestData.file(rows = 14, students = 9, riderTrips = 31, passenger = 212.4, vehicle = 164.0)))
        composeRule.onNodeWithText("Oct 5 – Oct 30").assertIsDisplayed()
        composeRule.onNodeWithText("Scheduled").assertIsDisplayed()
        composeRule.onNodeWithText("31").assertIsDisplayed()
        composeRule.onNodeWithText("212.4").assertIsDisplayed()
        composeRule.onNodeWithText("164.0").assertIsDisplayed()
        composeRule.onNodeWithText("14 rows, 9 students.").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Share CSV file colpool_export_2026-10-05_2026-10-30.csv").assertIsDisplayed()
        composeRule.onNodeWithText("colpool_export_2026-10-05_2026-10-30.csv").assertIsDisplayed()
    }

    @Test fun summaryUsesSingularForOne() {
        show(shown(ExportTestData.file(rows = 1, students = 1, riderTrips = 1, passenger = 5.5, vehicle = 0.0)))
        composeRule.onNodeWithText("1 row, 1 student.").assertIsDisplayed()
    }

    @Test fun emptyResultShowsANoteAndStillAllowsSharing() {
        show(shown(ExportTestData.file(rows = 0, students = 0, riderTrips = 0, passenger = 0.0, vehicle = 0.0)))
        composeRule.onNodeWithText("No scheduled trips in this range.").assertIsDisplayed()
        composeRule.onNodeWithText("0 rows, 0 students.").assertIsDisplayed()
        composeRule.onNodeWithTag(ExportTags.Share).assertIsEnabled()
    }

    @Test fun loadingDisablesGenerateAndDates() {
        show(base.copy(busy = true))
        composeRule.onNodeWithTag(ExportTags.Generate).assertIsNotEnabled()
        composeRule.onNodeWithTag(ExportTags.From).assertIsNotEnabled()
        composeRule.onNodeWithTag(ExportTags.To).assertIsNotEnabled()
        composeRule.onNodeWithText("Generating…").assertIsDisplayed()
    }

    @Test fun errorTextShowsAndButtonsCallBack() {
        var generated = 0
        var shared = 0
        show(shown(ExportTestData.file()).copy(errorText = R.string.export_error_network), ExportActions(onGenerate = { generated++ }, onShare = { shared++ }))
        composeRule.onNodeWithText("Couldn’t reach ColPool. Check your connection and try again.".replace('’', '\'')).assertIsDisplayed()
        composeRule.onNodeWithTag(ExportTags.Generate).performClick()
        composeRule.onNodeWithTag(ExportTags.Share).performClick()
        assertEquals(1 to 1, generated to shared)
    }

    @Test fun logOutButtonCallsBack() {
        var out = 0
        show(base, ExportActions(onLogOut = { out++ }))
        composeRule.onNodeWithText("Log out").performClick()
        assertEquals(1, out)
    }

    @Test fun dateButtonsAnnounceLabelAndDate() {
        show(base)
        fun cd(tag: String) = composeRule.onNodeWithTag(tag).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription]
        assertEquals(listOf("From date, 10/05/2026"), cd(ExportTags.From))
        assertEquals(listOf("To date, 10/30/2026"), cd(ExportTags.To))
    }

    @Test fun errorIsAPoliteLiveRegion() {
        show(base.copy(errorText = R.string.export_error_network))
        val node = composeRule.onNodeWithTag(ExportTags.Error).fetchSemanticsNode()
        assertEquals(androidx.compose.ui.semantics.LiveRegionMode.Polite, node.config[androidx.compose.ui.semantics.SemanticsProperties.LiveRegion])
    }

    @Test fun pickerOpensFromTheDateField() {
        show(base)
        composeRule.onNodeWithTag(ExportTags.From).performClick()
        composeRule.onNodeWithText("OK").assertIsDisplayed()
    }
}
