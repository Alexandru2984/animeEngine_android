package eu.animaengine.android.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Both themes against WCAG 2.2 AA, as the desktop's themes are tested
 * (docs/accessibility.md): text at 4.5:1 on whatever it is drawn on, and
 * the edges of controls (fields' outlines, switches, sliders) at 3:1.
 */
class ThemeContrastTest {
    @Test
    fun textReadsAtLeastFourAndAHalfToOne() {
        val failures = both { scheme ->
            val pairs = listOf(
                "onPrimary on primary" to (scheme.onPrimary to scheme.primary),
                "onPrimaryContainer on primaryContainer" to (scheme.onPrimaryContainer to scheme.primaryContainer),
                "onSecondary on secondary" to (scheme.onSecondary to scheme.secondary),
                "onError on error" to (scheme.onError to scheme.error),
            ) + onSurfaces(scheme, "onSurface" to scheme.onSurface) +
                onSurfaces(scheme, "onSurfaceVariant" to scheme.onSurfaceVariant) +
                onSurfaces(scheme, "primary" to scheme.primary) +
                onSurfaces(scheme, "error" to scheme.error)
            below(pairs, TEXT)
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun controlsStandOutAtLeastThreeToOne() {
        val failures = both { scheme ->
            below(onSurfaces(scheme, "outline" to scheme.outline) + onSurfaces(scheme, "primary" to scheme.primary), EDGE)
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun both(check: (ColorScheme) -> List<String>): List<String> =
        listOf(false, true).flatMap { dark -> check(animaColors(dark)).map { "${if (dark) "dark" else "light"}: $it" } }

    /** [colour] on each surface the app draws on. */
    private fun onSurfaces(scheme: ColorScheme, colour: Pair<String, Color>): List<Pair<String, Pair<Color, Color>>> =
        listOf(
            "background" to scheme.background,
            "surface" to scheme.surface,
            "surfaceVariant" to scheme.surfaceVariant,
            "surfaceContainer" to scheme.surfaceContainer,
            "surfaceContainerHigh" to scheme.surfaceContainerHigh,
        ).map { (name, surface) -> "${colour.first} on $name" to (colour.second to surface) }

    private fun below(pairs: List<Pair<String, Pair<Color, Color>>>, least: Double): List<String> =
        pairs.mapNotNull { (name, colours) ->
            val ratio = contrast(colours.first, colours.second)
            if (ratio < least) "$name: %.2f:1, under %.1f:1".format(ratio, least) else null
        }

    private companion object {
        const val TEXT = 4.5
        const val EDGE = 3.0

        /** WCAG's contrast ratio, from the colours' relative luminance. */
        fun contrast(a: Color, b: Color): Double {
            val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
            return (light + 0.05) / (dark + 0.05)
        }
    }
}
