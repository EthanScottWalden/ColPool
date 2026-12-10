package io.github.ethanscottwalden.colpool.ui.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

/**
 * Colours and border for the secondary outlined buttons (Decline, Keep, Profile): a dark border and normal-weight text, so they read as
 * buttons rather than disabled ones (#203 P-04). Pass `border = Quiet.border(enabled)` and `colors = Quiet.colors()`.
 */
internal object Quiet {
    @Composable
    fun colors(): ButtonColors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)

    @Composable
    fun border(enabled: Boolean = true): BorderStroke =
        BorderStroke(1.dp, if (enabled) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
}
