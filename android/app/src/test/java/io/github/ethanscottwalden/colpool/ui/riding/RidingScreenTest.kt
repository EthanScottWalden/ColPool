package io.github.ethanscottwalden.colpool.ui.riding

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.ethanscottwalden.colpool.ui.riding.RidingTestData.request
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
class RidingScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun details(state: RidingUiState, actions: RidingActions = RidingActions()) = composeRule.setContent { ColPoolTheme { RequestDetailsContent(state, actions) } }

    @Test fun listShowsEachRequestAndOpensIt() {
        var opened: String? = null
        composeRule.setContent { ColPoolTheme { RidingListContent(RidingStates.list(), RidingActions(onOpen = { opened = it })) } }
        composeRule.onAllNodesWithText("Riverside Plaza, Target lot").assertCountEquals(2)
        composeRule.onNodeWithText("Accepted: Mon, Wed · Declined: Fri").assertIsDisplayed()
        composeRule.onAllNodesWithText("Priya Nair").assertCountEquals(2)
        composeRule.onNodeWithTag(RidingTags.row("s2_me")).performClick()
        assertEquals("s2_me", opened)
    }

    @Test fun nextStepShowsOnceAnyDayIsAcceptedAndHasNoPaymentWording() {
        details(RidingStates.details())
        composeRule.onNodeWithTag(RidingTags.NextStep).assertIsDisplayed()
        composeRule.onNodeWithText("You’re in! Meet Priya at the pickup spot.").assertIsDisplayed()
    }

    @Test fun nextStepIsHiddenWhileEverythingIsPending() {
        details(RidingStates.details(request = request("s3", 1_000, "thu" to "pending"), active = SeriesWeekday.Thu))
        composeRule.onNodeWithTag(RidingTags.NextStep).assertDoesNotExist()
    }

    @Test fun emptyState() {
        composeRule.setContent { ColPoolTheme { RidingListContent(RidingStates.empty(), RidingActions()) } }
        composeRule.onNodeWithTag(RidingTags.Empty).assertIsDisplayed()
    }

    @Test fun onlyLiveDaysGetButtons() {
        details(RidingStates.details())
        composeRule.onNodeWithTag(RidingTags.leave(SeriesWeekday.Mon)).assertIsDisplayed()
        composeRule.onNodeWithTag(RidingTags.withdraw(SeriesWeekday.Tue)).assertIsDisplayed()
        composeRule.onNodeWithTag(RidingTags.dayStatus(SeriesWeekday.Wed)).assertIsDisplayed()
        composeRule.onNodeWithTag(RidingTags.leave(SeriesWeekday.Wed)).assertDoesNotExist()
        composeRule.onNodeWithTag(RidingTags.withdraw(SeriesWeekday.Wed)).assertDoesNotExist()
    }

    @Test fun bothBulkButtonsShowWhenBothKindsAreLive() {
        details(RidingStates.details())
        composeRule.onNodeWithTag(RidingTags.LeaveAll).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(RidingTags.WithdrawAll).performScrollTo().assertIsDisplayed()
    }

    @Test fun bulkButtonsAreHiddenWhenTheirKindIsAbsent() {
        details(RidingStates.details(request("s1", 1, "mon" to "accepted", "tue" to "declined")))
        composeRule.onNodeWithTag(RidingTags.LeaveAll).assertExists()
        composeRule.onNodeWithTag(RidingTags.WithdrawAll).assertDoesNotExist()
    }

    @Test fun peopleShowTheHostAndOtherRidersButNotMe() {
        details(RidingStates.details())
        composeRule.onNodeWithText("People on Monday").assertExists()
        composeRule.onNodeWithTag(RidingTags.person("host1")).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(RidingTags.person("maya")).assertExists()
        composeRule.onNodeWithTag(RidingTags.person("me")).assertDoesNotExist()
    }

    @Test fun aPendingDayShowsANoteInsteadOfPeople() {
        details(RidingStates.details(active = SeriesWeekday.Tue))
        composeRule.onNodeWithTag(RidingTags.PeopleNote).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(RidingTags.person("host1")).assertDoesNotExist()
    }

    @Test fun anEndedDayShowsANote() {
        details(RidingStates.details(active = SeriesWeekday.Wed))
        composeRule.onNodeWithTag(RidingTags.PeopleNote).assertExists()
    }

    @Test fun profileButtonOpensThatPerson() {
        var uid: String? = null
        details(RidingStates.details(), RidingActions(onOpenProfile = { uid = it }))
        composeRule.onNodeWithTag(RidingTags.profile("maya")).performScrollTo().performClick()
        assertEquals("maya", uid)
    }

    @Test fun leaveSheetUsesThePrototypeText() {
        details(RidingStates.details(confirm = RideConfirm.Leave(SeriesWeekday.Mon)))
        composeRule.onNodeWithText("Leave Monday?").assertExists()
        composeRule.onNodeWithText("You’ll stop riding on Mondays, and the host will be notified. You can’t rejoin Monday later. Your other days stay as they are.").assertExists()
        composeRule.onNodeWithTag(RidingTags.SheetConfirm).assertIsEnabled()
        composeRule.onNodeWithText("Keep it").assertExists()
    }

    @Test fun bulkSheetsSayHostIsNotifiedAndNoRequestingAgain() {
        details(RidingStates.details(confirm = RideConfirm.WithdrawAll))
        composeRule.onNodeWithText("Withdraw all requests?").assertExists()
        composeRule.onNodeWithText("You’ll withdraw every day that’s still pending, and the host will be notified. You can’t request this series again.").assertExists()
    }

    @Test fun busyBlocksTheButtonsAndShowsProgress() {
        details(RidingStates.details(busy = true))
        composeRule.onNodeWithTag(RidingTags.Progress).assertExists()
        composeRule.onNodeWithTag(RidingTags.leave(SeriesWeekday.Mon)).assertIsNotEnabled()
        composeRule.onNodeWithTag(RidingTags.LeaveAll).performScrollTo().assertIsNotEnabled()
    }

    @Test fun errorBannerShowsTheMessage() {
        details(RidingStates.details(errorText = io.github.ethanscottwalden.colpool.R.string.host_error_not_active))
        composeRule.onNodeWithText("This series is no longer active.").assertIsDisplayed()
    }

    @Test fun chipAndButtonsFireActions() {
        val log = mutableListOf<String>()
        details(RidingStates.details(), RidingActions(onSelectDay = { log += "day:${it.id}" }, onAskLeave = { log += "leave:${it.id}" }, onAskWithdraw = { log += "withdraw:${it.id}" }, onAskLeaveAll = { log += "leaveAll" }, onAskWithdrawAll = { log += "withdrawAll" }))
        composeRule.onNodeWithTag(RidingTags.day(SeriesWeekday.Tue)).performScrollTo().performClick()
        composeRule.onNodeWithTag(RidingTags.leave(SeriesWeekday.Mon)).performScrollTo().performClick()
        composeRule.onNodeWithTag(RidingTags.withdraw(SeriesWeekday.Tue)).performScrollTo().performClick()
        composeRule.onNodeWithTag(RidingTags.LeaveAll).performScrollTo().performClick()
        composeRule.onNodeWithTag(RidingTags.WithdrawAll).performScrollTo().performClick()
        assertEquals(listOf("day:tue", "leave:mon", "withdraw:tue", "leaveAll", "withdrawAll"), log)
    }
}
