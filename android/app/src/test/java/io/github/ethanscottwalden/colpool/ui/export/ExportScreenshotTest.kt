package io.github.ethanscottwalden.colpool.ui.export

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.ethanscottwalden.colpool.R
import io.github.ethanscottwalden.colpool.ui.theme.ColPoolTheme
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshot tests of the staff Export Carpool Data screen. Made-up data only.
 * Goldens: app/src/test/screenshots/staff_export*.png
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xxhdpi", application = Application::class)
class ExportScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val today = LocalDate.of(2026, 10, 30)
    private val form = ExportUiState(from = LocalDate.of(2026, 10, 5), to = today, email = "staff.demo@calbaptist.edu")

    private fun shoot(name: String, state: ExportUiState) {
        composeRule.setContent { ColPoolTheme { Content(state) } }
        composeRule.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    @Composable private fun Content(state: ExportUiState) = ExportContent(state, today, ExportActions())

    private fun withResult(file: io.github.ethanscottwalden.colpool.data.export.ExportFile) = form.copy(result = ExportShown(form.from, form.to, file))

    @Test fun emptyForm() = shoot("staff_export", ExportUiState(from = LocalDate.of(2026, 10, 1), to = today, email = "staff.demo@calbaptist.edu"))

    @Test fun resultWithSummary() = shoot("staff_export_result", withResult(ExportTestData.file()))

    @Test fun emptyResult() = shoot("staff_export_result_empty", withResult(ExportTestData.file(rows = 0, students = 0, riderTrips = 0, passenger = 0.0, vehicle = 0.0)))

    @Test fun validationError() = shoot("staff_export_range_error", form.copy(from = LocalDate.of(2026, 10, 20), to = LocalDate.of(2026, 10, 5), errorText = R.string.export_error_range))

    @Test fun backendError() = shoot("staff_export_error", form.copy(errorText = R.string.export_error_network))

    /** Font scale 1.5: tile labels wrap instead of clipping. */
    @Test fun resultLargeFont() {
        composeRule.setContent {
            val d = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, fontScale = 1.5f)) {
                ColPoolTheme { Content(withResult(ExportTestData.file())) }
            }
        }
        composeRule.onRoot().captureRoboImage("src/test/screenshots/staff_export_result_large_font.png")
    }

    @Test fun loading() = shoot("staff_export_loading", form.copy(busy = true))
}
