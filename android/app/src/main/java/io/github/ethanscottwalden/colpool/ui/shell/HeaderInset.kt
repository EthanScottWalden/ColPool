package io.github.ethanscottwalden.colpool.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * The measured height, in pixels, of the header on screen (status bar included), or 0 when none is shown. The shared `Header` reports it
 * and the notification banner reads it, so the banner sits below the header at any font scale.
 */
@Stable
class HeaderInset {
    var heightPx by mutableIntStateOf(0)
        internal set
}

val LocalHeaderInset = compositionLocalOf<HeaderInset?> { null }

/** Provides a [HeaderInset] to everything inside [content]. */
@Composable
fun ProvideHeaderInset(content: @Composable () -> Unit) {
    val inset = remember { HeaderInset() }
    CompositionLocalProvider(LocalHeaderInset provides inset, content = content)
}

/** Reports a header's height while it is composed; resets to 0 when it leaves. */
@Composable
internal fun HeaderInset?.ReportHeight(heightPx: Int) {
    val inset = this ?: return
    inset.heightPx = heightPx
    DisposableEffect(inset) { onDispose { inset.heightPx = 0 } }
}
