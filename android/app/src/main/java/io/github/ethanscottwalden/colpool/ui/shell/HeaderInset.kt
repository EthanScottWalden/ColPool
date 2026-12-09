package io.github.ethanscottwalden.colpool.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged

/**
 * The measured height, in pixels, of the header on screen (status bar included), or 0 when none is shown. The shared `Header` reports it
 * and the notification banner reads it, so the banner sits below the header at any font scale.
 */
@Stable
class HeaderInset {
    var heightPx by mutableIntStateOf(0)
        private set
    private var owner: Any? = null

    internal fun report(who: Any, px: Int) { owner = who; heightPx = px }

    /** Clears the height only if [who] is still the header that reported it (two headers can briefly coexist). */
    internal fun clear(who: Any) { if (owner === who) { owner = null; heightPx = 0 } }
}

val LocalHeaderInset = compositionLocalOf<HeaderInset?> { null }

/** Provides a [HeaderInset] to everything inside [content]. */
@Composable
fun ProvideHeaderInset(content: @Composable () -> Unit) {
    val inset = remember { HeaderInset() }
    CompositionLocalProvider(LocalHeaderInset provides inset, content = content)
}

/**
 * Reports this element's measured height (from layout, never during composition) as the header height while it is composed.
 * Put it before `statusBarsPadding()` so the status bar is included.
 */
@Composable
fun Modifier.reportsHeaderHeight(): Modifier {
    val inset = LocalHeaderInset.current ?: return this
    val who = remember { Any() }
    DisposableEffect(inset) { onDispose { inset.clear(who) } }
    return onSizeChanged { inset.report(who, it.height) }
}
