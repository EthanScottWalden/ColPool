package io.github.ethanscottwalden.colpool.ui.shell

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.ethanscottwalden.colpool.ui.theme.ColPoolTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The bottom navigation with icons, labels and unread badges (#202). Goldens: app/src/test/screenshots/shell_nav_*.png */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h640dp-xxhdpi", application = Application::class)
class ShellNavScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test fun navWithBadges() {
        composeRule.setContent {
            ColPoolTheme { StudentShell(searchTab = {}, profileTab = {}, hostingTab = {}, hostingBadge = 2, notificationsBadge = 3, initialTab = 0) }
        }
        listOf("Search", "Hosting", "Riding", "Notifications", "Profile").forEach { composeRule.onNodeWithText(it).assertIsDisplayed() }
        composeRule.onNodeWithTag(HOSTING_BADGE_TAG, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag(NOTIFICATIONS_BADGE_TAG, useUnmergedTree = true).assertExists()
        composeRule.onRoot().captureRoboImage("src/test/screenshots/shell_nav_badges.png")
    }

    @Test fun navRidingSelected() {
        composeRule.setContent { ColPoolTheme { StudentShell(searchTab = {}, profileTab = {}, hostingTab = {}, initialTab = 2) } }
        composeRule.onRoot().captureRoboImage("src/test/screenshots/shell_nav_riding_selected.png")
    }
}
