package io.github.ethanscottwalden.colpool.ui.search

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import io.github.ethanscottwalden.colpool.ui.theme.ColPoolColorsForTest
import org.junit.Assert.assertTrue
import org.junit.Test

/** WCAG AA (4.5:1) for the "Request sent" banner's Dismiss text (#202). */
class BannerContrastTest {
    private fun ratio(a: Color, b: Color): Double {
        val l1 = maxOf(a.luminance(), b.luminance()).toDouble()
        val l2 = minOf(a.luminance(), b.luminance()).toDouble()
        return (l1 + 0.05) / (l2 + 0.05)
    }

    @Test fun dismissTextMeetsAaOnTheBannerBackground() {
        val c = ColPoolColorsForTest
        // The banner is the primary color at 35% over the page background.
        val banner = c.primary.copy(alpha = 0.35f).compositeOver(c.background)
        assertTrue("dismiss text now (onSurface)", ratio(c.onSurface, banner) >= 4.5)
        // The old default text color (primary) did not.
        assertTrue("old color failed", ratio(c.primary, banner) < 4.5)
    }
}
