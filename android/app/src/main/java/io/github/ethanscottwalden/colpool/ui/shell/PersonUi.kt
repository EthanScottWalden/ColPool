package io.github.ethanscottwalden.colpool.ui.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ethanscottwalden.colpool.data.model.OptionItem

/** Pure text rules for showing a person: initials and the "Year · Major" subtitle. */
object PersonText {
    /** Up to two capitals from the first and last name; "?" when the name isn't known (an unreadable profile). */
    fun initials(firstName: String?, lastName: String?): String {
        val letters = listOf(firstName, lastName).mapNotNull { it?.trim()?.firstOrNull()?.uppercaseChar() }
        return if (letters.isEmpty()) "?" else letters.joinToString("")
    }

    /** "Junior · Computer Science", just one of them when only one is set, or null when neither is. */
    fun subtitle(year: String?, major: String?): String? =
        listOfNotNull(year?.trim()?.ifEmpty { null }, major?.trim()?.ifEmpty { null }).takeIf { it.isNotEmpty() }?.joinToString(" · ")

    /** The label for an option id, or null when it isn't in the list. */
    fun label(list: List<OptionItem>, id: String?): String? = id?.let { x -> list.firstOrNull { it.id == x }?.label }
}

/**
 * The round initials avatar shared by Hosting, Riding, Series Details and the profiles. Decorative: the person's name always sits
 * next to it, so TalkBack reads the name once and skips the letters.
 */
@Composable
fun PersonAvatar(initials: String, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    Surface(modifier.size(size).clearAndSetSemantics {}, shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                initials, color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold,
                style = if (size >= 56.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/** The shared empty state: an icon circle over a title and a line of body text. The icon is decorative (the title says it). */
@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, testTag: String, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 24.dp).testTag(testTag),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(Modifier.size(72.dp), shape = CircleShape, color = MaterialTheme.colorScheme.primary, border = BorderStroke(2.dp, MaterialTheme.colorScheme.onPrimary)) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onPrimary) }
        }
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}
