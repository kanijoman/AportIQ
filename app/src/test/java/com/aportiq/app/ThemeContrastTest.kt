package com.aportiq.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/** #301: every text/background pair of the theme meets WCAG AA (4.5:1 text, 3:1 for large text and components). */
class ThemeContrastTest {
    private fun ratio(a: Color, b: Color): Double {
        val hi = maxOf(a.luminance(), b.luminance()).toDouble()
        val lo = minOf(a.luminance(), b.luminance()).toDouble()
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun assertText(name: String, fg: Color, bg: Color, minimum: Double = 4.5) =
        assertTrue("$name: contrast ${"%.2f".format(ratio(fg, bg))} < $minimum", ratio(fg, bg) >= minimum)

    @Test fun lightSchemeTextMeetsAaOnItsSurfaces() = with(LightScheme) {
        assertText("onBackground/background", onBackground, background)
        assertText("onSurface/surface", onSurface, surface)
        assertText("onSurfaceVariant/surface", onSurfaceVariant, surface)
        assertText("onSurfaceVariant/surfaceVariant", onSurfaceVariant, surfaceVariant)
        assertText("onSurfaceVariant/background", onSurfaceVariant, background)
        assertText("onPrimary/primary", onPrimary, primary)
        assertText("onSecondary/secondary", onSecondary, secondary)
        assertText("onError/error", onError, error)
        assertText("secondary/background", secondary, background)
    }

    @Test fun darkSchemeTextMeetsAaOnItsSurfaces() = with(DarkScheme) {
        assertText("onBackground/background", onBackground, background)
        assertText("onSurface/surface", onSurface, surface)
        assertText("onSurfaceVariant/surface", onSurfaceVariant, surface)
        assertText("onSurfaceVariant/surfaceVariant", onSurfaceVariant, surfaceVariant)
        assertText("onPrimary/primary", onPrimary, primary)
        assertText("onSecondary/secondary", onSecondary, secondary)
        assertText("onError/error", onError, error)
        assertText("secondary/background", secondary, background)
    }

    @Test fun semanticColorsMeetAaOnEverySurfaceTheyAreDrawnOn() {
        listOf(LightScheme to LightSemantic, DarkScheme to DarkSemantic).forEach { (scheme, semantic) ->
            listOf(scheme.background, scheme.surface, scheme.surfaceVariant).forEach { surface ->
                assertText("gain", semantic.gain, surface)
                assertText("loss", semantic.loss, surface)
                assertText("warning", semantic.warning, surface)
                assertText("paper", semantic.paper, surface)
            }
        }
    }

    @Test fun outlinesAreVisibleAsComponentsOnBothThemes() {
        assertText("light outline", LightScheme.outline, LightScheme.surface, 3.0)
        assertText("dark outline", DarkScheme.outline, DarkScheme.surface, 3.0)
    }
}
