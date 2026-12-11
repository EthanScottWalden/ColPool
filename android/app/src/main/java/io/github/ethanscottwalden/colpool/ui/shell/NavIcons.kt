package io.github.ethanscottwalden.colpool.ui.shell

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * The five tab icons, drawn as outlines to match the prototype (magnifier, car, paper plane, bell, person). They are small vector
 * paths in the app, so no icon library is needed. The stroke is black and is tinted by the tab's content color.
 */
internal object NavIcons {
    private fun icon(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).path(
            stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = block,
        ).build()

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcToRelative(r, r, 0f, true, true, 2 * r, 0f)
        arcToRelative(r, r, 0f, true, true, -2 * r, 0f)
        close()
    }

    val Search: ImageVector by lazy {
        icon("search") {
            circle(11f, 11f, 6.5f)
            moveTo(16f, 16f); lineTo(21f, 21f)
        }
    }

    val Hosting: ImageVector by lazy {
        icon("car") {
            // Body and roof.
            moveTo(3f, 17f); lineTo(3f, 12f); lineTo(5.5f, 6.5f); lineTo(18.5f, 6.5f); lineTo(21f, 12f); lineTo(21f, 17f); close()
            moveTo(3f, 12f); lineTo(21f, 12f)
            // Wheels.
            circle(7.5f, 17f, 2f)
            circle(16.5f, 17f, 2f)
        }
    }

    val Riding: ImageVector by lazy {
        icon("plane") {
            moveTo(21f, 3f); lineTo(3f, 10.5f); lineTo(10f, 13.5f); lineTo(13f, 21f); close()
            moveTo(10f, 13.5f); lineTo(21f, 3f)
        }
    }

    val Notifications: ImageVector by lazy {
        icon("bell") {
            moveTo(6f, 16f); lineTo(6f, 11f)
            arcToRelative(6f, 6f, 0f, false, true, 12f, 0f)
            lineTo(18f, 16f); lineTo(20f, 18f); lineTo(4f, 18f); close()
            moveTo(10f, 21f); lineTo(14f, 21f)
        }
    }

    /** The back arrow on the yellow header: a left arrow with a long shaft, drawn heavier than the tab icons. */
    val Back: ImageVector by lazy {
        ImageVector.Builder("back", 24.dp, 24.dp, 24f, 24f).path(
            stroke = SolidColor(Color.Black), strokeLineWidth = 2.5f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(19f, 12f); lineTo(5f, 12f)
            moveTo(11f, 5f); lineTo(4f, 12f); lineTo(11f, 19f)
        }.build()
    }

    val Profile: ImageVector by lazy {
        icon("person") {
            circle(12f, 8f, 4f)
            moveTo(4f, 21f)
            arcToRelative(8f, 8f, 0f, false, true, 16f, 0f)
        }
    }

    /** A funnel, for the "Host preferences" row. */
    val Filter: ImageVector by lazy {
        icon("filter") {
            moveTo(3f, 5f); lineTo(21f, 5f); lineTo(14f, 13f); lineTo(14f, 20f); lineTo(10f, 18f); lineTo(10f, 13f); close()
        }
    }

    /** A map pin, for address results. */
    val Pin: ImageVector by lazy {
        icon("pin") {
            moveTo(12f, 21f)
            curveTo(8f, 16.5f, 5f, 13f, 5f, 9.5f)
            arcToRelative(7f, 7f, 0f, false, true, 14f, 0f)
            curveTo(19f, 13f, 16f, 16.5f, 12f, 21f)
            close()
            circle(12f, 9.5f, 2.5f)
        }
    }

    /** A calendar page, for the date fields. */
    val Calendar: ImageVector by lazy {
        icon("calendar") {
            moveTo(5f, 5f); lineTo(19f, 5f); arcToRelative(2f, 2f, 0f, false, true, 2f, 2f); lineTo(21f, 19f)
            arcToRelative(2f, 2f, 0f, false, true, -2f, 2f); lineTo(5f, 21f); arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
            lineTo(3f, 7f); arcToRelative(2f, 2f, 0f, false, true, 2f, -2f); close()
            moveTo(3f, 10f); lineTo(21f, 10f)
            moveTo(8f, 3f); lineTo(8f, 7f)
            moveTo(16f, 3f); lineTo(16f, 7f)
        }
    }
}
