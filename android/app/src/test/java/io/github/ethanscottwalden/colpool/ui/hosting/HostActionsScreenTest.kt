package io.github.ethanscottwalden.colpool.ui.hosting

import android.app.Application
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday
import io.github.ethanscottwalden.colpool.ui.theme.ColPoolTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h2400dp-xxhdpi", application = Application::class)
class HostActionsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun show(requests: HostRequestsUiState, actions: HostingActions = HostingActions()) = composeRule.setContent {
        ColPoolTheme { HostedSeriesDetailsContent(HostingTestData.state(listOf(HostActionsTestData.SERIES), selectedId = "s1", activeDay = SeriesWeekday.Tue), actions, requests = requests) }
    }

    @Test fun acceptAndDeclineAreReported() {
        val calls = mutableListOf<String>()
        show(
            HostActionsTestData.pending(),
            HostingActions(onAccept = { id, w -> calls += "accept $id ${w.id}" }, onAskDecline = { id, rider, w -> calls += "decline $id $rider ${w.id}" }),
        )
        composeRule.onNodeWithTag(HostingTags.accept("s1_maya", SeriesWeekday.Tue)).performScrollTo().performClick()
        composeRule.onNodeWithTag(HostingTags.decline("s1_maya", SeriesWeekday.Tue)).performScrollTo().performClick()
        assertEquals(listOf("accept s1_maya tue", "decline s1_maya maya tue"), calls)
    }

    @Test fun aFullDayDisablesAcceptButKeepsDecline() {
        // Thursday has no open seat in the sample series.
        show(HostActionsTestData.pending(), HostingActions())
        composeRule.onNodeWithTag(HostingTags.accept("s1_jordan", SeriesWeekday.Thu)).performScrollTo().assertIsNotEnabled().assertTextEquals("Full")
        composeRule.onNodeWithTag(HostingTags.decline("s1_jordan", SeriesWeekday.Thu)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(HostingTags.accept("s1_jordan", SeriesWeekday.Thu)).assertContentDescriptionEquals("Accept Jordan Reyes for Thursday (full)")
        composeRule.onNodeWithTag(HostingTags.accept("s1_jordan", SeriesWeekday.Tue)).assertTextEquals("Accept")
    }

    @Test fun ridersShowNameRidesProfileAndRemoveWithoutContactDetails() {
        var removed: String? = null
        show(HostActionsTestData.withRiders(), HostingActions(onAskRemove = { id, rider, w -> removed = "$id $rider ${w.id}" }))
        composeRule.onAllNodesWithText("Grace Wu")[0].performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("Rides Tue, Thu")[0].assertExists()
        composeRule.onNodeWithTag(HostingTags.riderProfile("grace", SeriesWeekday.Tue)).assertExists()
        composeRule.onNodeWithTag(HostingTags.remove("grace", SeriesWeekday.Tue)).performScrollTo().performClick()
        assertEquals("s1_grace grace tue", removed)
    }

    @Test fun theRemoveSheetUsesThePrototypeText() {
        show(HostActionsTestData.withRiders().copy(confirm = HostConfirm.Remove("s1_grace", "grace", SeriesWeekday.Tue)))
        composeRule.onNodeWithText("Remove Grace from Tuesday?").assertExists()
        composeRule.onNodeWithText("Grace will stop riding with you on Tuesdays and will be notified. That seat opens up, and Grace can’t rejoin Tuesday. Their other days stay as they are.").assertExists()
        composeRule.onNodeWithTag(HostingTags.SheetConfirm).assertTextEquals("Remove from Tuesday")
        composeRule.onNodeWithTag(HostingTags.SheetKeep).assertTextEquals("Keep Grace")
    }

    @Test fun theCancelButtonAsksAndTheSheetUsesThePrototypeText() {
        var asked: String? = null
        show(HostActionsTestData.pending(), HostingActions(onAskCancelSeries = { asked = it }))
        composeRule.onNodeWithTag(HostingTags.CancelSeries).performScrollTo().assertTextEquals("Cancel this series").performClick()
        assertEquals("s1", asked)
    }

    @Test fun theCancelSheetShowsItsText() {
        var confirmed = 0
        show(HostActionsTestData.pending().copy(confirmCancel = "s1"), HostingActions(onConfirm = { confirmed++ }))
        composeRule.onNodeWithText("Cancel this series?").assertExists()
        composeRule.onNodeWithText("Every remaining trip ends, it disappears from search, and everyone with a pending or accepted request is notified. This can’t be undone.").assertExists()
        composeRule.onNodeWithTag(HostingTags.SheetKeep).assertTextEquals("Keep series")
        composeRule.onNodeWithTag(HostingTags.SheetConfirm).assertTextEquals("Cancel series").performClick()
        assertEquals(1, confirmed)
    }

    @Test fun aFailedCancelShowsItsErrorInsideTheSheet() {
        show(HostActionsTestData.pending().copy(confirmCancel = "s1", errorText = io.github.ethanscottwalden.colpool.R.string.host_error_not_active))
        composeRule.onNodeWithTag(HostingTags.Error).assertTextEquals("This series is no longer active.")
    }

    @Test fun theDeclineSheetAsksFirst() {
        show(HostActionsTestData.pending().copy(confirm = HostConfirm.Decline("s1_maya", "maya", SeriesWeekday.Tue)))
        composeRule.onNodeWithText("Decline Maya for Tuesday?").assertExists()
        composeRule.onNodeWithText("They can’t request Tuesday again.").assertExists()
        composeRule.onNodeWithTag(HostingTags.SheetConfirm).assertTextEquals("Decline Tuesday")
        composeRule.onNodeWithTag(HostingTags.SheetKeep).assertTextEquals("Keep request")
    }

    @Test fun busyDisablesEveryAction() {
        show(HostActionsTestData.pending().copy(busy = true))
        composeRule.onNodeWithTag(HostingTags.accept("s1_maya", SeriesWeekday.Tue)).performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag(HostingTags.decline("s1_maya", SeriesWeekday.Tue)).assertIsNotEnabled()
        composeRule.onNodeWithTag(HostingTags.Progress).assertExists()
    }

    @Test fun anErrorShowsItsTextAndCanBeDismissed() {
        var dismissed = 0
        show(HostActionsTestData.pending().copy(errorText = io.github.ethanscottwalden.colpool.R.string.host_error_conflict), HostingActions(onDismissError = { dismissed++ }))
        composeRule.onNodeWithText("This rider already has a trip that day.").assertExists()
        composeRule.onNodeWithTag(HostingTags.ErrorDismiss).performClick()
        assertEquals(1, dismissed)
    }

    // ---- accept all / decline all (#201) ----

    @Test fun bulkControlsAppearOnlyForTwoOrMorePendingDays() {
        // Jordan has two pending days; Maya has one pending and one accepted.
        show(HostActionsTestData.pending())
        composeRule.onNodeWithTag(HostingTags.bulkAccept("s1_jordan")).performScrollTo().assertIsDisplayed().assertContentDescriptionEquals("Accept all 2 pending days for Jordan Reyes")
        composeRule.onNodeWithTag(HostingTags.bulkDecline("s1_jordan")).assertIsDisplayed()
        composeRule.onAllNodesWithTag(HostingTags.bulkAccept("s1_maya")).assertCountEquals(0)
        composeRule.onAllNodesWithTag(HostingTags.bulkDecline("s1_maya")).assertCountEquals(0)
    }

    @Test fun bulkControlsAskForConfirmationFirst() {
        val calls = mutableListOf<String>()
        show(HostActionsTestData.pending(), HostingActions(onAskBulk = { id, accept -> calls += "$id $accept" }, onAccept = { _, _ -> calls += "accept" }))
        composeRule.onNodeWithTag(HostingTags.bulkAccept("s1_jordan")).performScrollTo().performClick()
        composeRule.onNodeWithTag(HostingTags.bulkDecline("s1_jordan")).performClick()
        assertEquals(listOf("s1_jordan true", "s1_jordan false"), calls)
    }

    @Test fun bulkControlsAreDisabledWhileBusy() {
        show(HostActionsTestData.pending().copy(busy = true))
        composeRule.onNodeWithTag(HostingTags.bulkAccept("s1_jordan")).performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag(HostingTags.bulkDecline("s1_jordan")).assertIsNotEnabled()
    }

    @Test fun theBulkSheetNamesTheRiderAndTheDays() {
        var confirmed = 0
        val c = BulkConfirm("s1_jordan", "jordan", true, listOf(SeriesWeekday.Tue, SeriesWeekday.Thu))
        show(HostActionsTestData.pending().copy(bulkConfirm = c), HostingActions(onConfirm = { confirmed++ }))
        composeRule.onNodeWithText("Accept Jordan for all 2 days?").assertExists()
        composeRule.onNodeWithText("Jordan will be accepted for Tuesday and Thursday", substring = true).assertExists()
        composeRule.onNodeWithTag(HostingTags.SheetConfirm).assertTextEquals("Accept all 2 days")
        composeRule.onNodeWithTag(HostingTags.SheetKeep).assertTextEquals("Keep requests")
        composeRule.onNodeWithTag(HostingTags.SheetConfirm).performClick()
        assertEquals(1, confirmed)
    }

    @Test fun aPartialResultNamesEachDay() {
        val r = BulkResult("jordan", true, listOf(SeriesWeekday.Tue to DayOutcome.Done, SeriesWeekday.Thu to DayOutcome.Refused("full")))
        var dismissed = 0
        show(HostActionsTestData.pending().copy(bulkResult = r), HostingActions(onDismissBulkResult = { dismissed++ }))
        composeRule.onNodeWithText("Accepted Jordan for Tuesday. Thursday is full, so it wasn’t accepted.").assertExists()
        composeRule.onNodeWithTag(HostingTags.BulkResultDismiss).performClick()
        assertEquals(1, dismissed)
    }
}
