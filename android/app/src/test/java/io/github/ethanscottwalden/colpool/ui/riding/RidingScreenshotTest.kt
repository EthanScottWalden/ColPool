package io.github.ethanscottwalden.colpool.ui.riding

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.ethanscottwalden.colpool.ui.series.SeriesWeekday
import io.github.ethanscottwalden.colpool.ui.shell.StudentShell
import io.github.ethanscottwalden.colpool.ui.theme.ColPoolTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Screenshot tests of the Riding tab and Request Details (made-up people only). Goldens: app/src/test/screenshots/riding_*.png, request_details_*.png */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xxhdpi", application = Application::class)
class RidingScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun shoot(name: String, content: @Composable () -> Unit) {
        composeRule.setContent { ColPoolTheme { content() } }
        composeRule.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    @Test fun list() = shoot("riding_list") {
        StudentShell(searchTab = {}, profileTab = {}, hostingTab = {}, initialTab = 2, ridingTab = { RidingListContent(RidingStates.list(), RidingActions(), it) })
    }

    @Test fun listMixed() = shoot("riding_list_partly_accepted") {
        StudentShell(searchTab = {}, profileTab = {}, hostingTab = {}, initialTab = 2, ridingTab = { RidingListContent(RidingStates.listMixed(), RidingActions(), it) })
    }

    @Test fun empty() = shoot("riding_empty") {
        StudentShell(searchTab = {}, profileTab = {}, hostingTab = {}, initialTab = 2, ridingTab = { RidingListContent(RidingStates.empty(), RidingActions(), it) })
    }

    @Config(sdk = [36], qualifiers = "w360dp-h2600dp-xxhdpi", application = Application::class)
    @Test fun details() = shoot("request_details") { RequestDetailsContent(RidingStates.details(), RidingActions()) }

    @Config(sdk = [36], qualifiers = "w360dp-h2600dp-xxhdpi", application = Application::class)
    @Test fun pendingDayNote() = shoot("request_details_pending_day") { RequestDetailsContent(RidingStates.details(active = SeriesWeekday.Tue), RidingActions()) }

    @Config(sdk = [36], qualifiers = "w360dp-h2600dp-xxhdpi", application = Application::class)
    @Test fun acceptedWithNextStep() = shoot("request_details_accepted") {
        RequestDetailsContent(RidingStates.details(request = RidingTestData.request("s1", 2_000, "mon" to "accepted", "wed" to "accepted", "fri" to "declined")), RidingActions())
    }

    @Test fun leaveSheet() = shoot("request_details_leave_sheet") { RequestDetailsContent(RidingStates.details(confirm = RideConfirm.Leave(SeriesWeekday.Mon)), RidingActions()) }

    @Test fun leaveAllSheet() = shoot("request_details_leave_all_sheet") { RequestDetailsContent(RidingStates.details(confirm = RideConfirm.LeaveAll), RidingActions()) }

    @Test fun withdrawAllSheet() = shoot("request_details_withdraw_all_sheet") { RequestDetailsContent(RidingStates.details(confirm = RideConfirm.WithdrawAll), RidingActions()) }
}
