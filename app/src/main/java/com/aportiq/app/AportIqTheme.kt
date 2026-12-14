package com.aportiq.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Brand palette (docs/UI.md, same values as res/values/colors.xml). */
private object Brand {
    val Graphite = Color(0xFF1F2328)
    val Cream = Color(0xFFF2EFE9)
    val Amber = Color(0xFFF2A93B)
    val Grey = Color(0xFF8A9099)
}

/**
 * Semantic colors that Material 3 has no slot for. Each one must be shown together with a sign, an
 * icon or a label, never as the only cue (contrast measured in docs/UI.md).
 */
data class SemanticColors(val gain: Color, val loss: Color, val warning: Color, val paper: Color)

internal val LightSemantic = SemanticColors(
    gain = Color(0xFF1B6B43),
    loss = Color(0xFFB3261E),
    warning = Color(0xFF8A5A00),
    paper = Color(0xFF3F5D7A)
)

internal val DarkSemantic = SemanticColors(
    gain = Color(0xFF6FCF97),
    loss = Color(0xFFFF8A80),
    warning = Brand.Amber,
    paper = Color(0xFF9DB8D4)
)

internal val LightScheme: ColorScheme = lightColorScheme(
    primary = Brand.Graphite,
    onPrimary = Brand.Cream,
    secondary = Color(0xFF3F5D7A),
    onSecondary = Brand.Cream,
    background = Brand.Cream,
    onBackground = Brand.Graphite,
    surface = Color(0xFFFBFAF7),
    onSurface = Brand.Graphite,
    surfaceVariant = Color(0xFFE7E3DB),
    onSurfaceVariant = Color(0xFF5A6168),
    outline = Brand.Grey,
    error = Color(0xFFB3261E),
    onError = Color.White
)

internal val DarkScheme: ColorScheme = darkColorScheme(
    primary = Brand.Amber,
    onPrimary = Brand.Graphite,
    secondary = Color(0xFF9DB8D4),
    onSecondary = Brand.Graphite,
    background = Brand.Graphite,
    onBackground = Brand.Cream,
    surface = Color(0xFF272C32),
    onSurface = Brand.Cream,
    surfaceVariant = Color(0xFF343A41),
    onSurfaceVariant = Color(0xFFB4B9C0),
    outline = Brand.Grey,
    error = Color(0xFFFF8A80),
    onError = Brand.Graphite
)

private val BrandShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp)
)

private val LocalSemanticColors = staticCompositionLocalOf { LightSemantic }

object AportIqTheme {
    val semantic: SemanticColors
        @Composable @ReadOnlyComposable get() = LocalSemanticColors.current
}

/** App theme: brand colors (light/dark by system setting), brand shapes and the semantic colors. */
@Composable
fun AportIqTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSemanticColors provides if (darkTheme) DarkSemantic else LightSemantic) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkScheme else LightScheme,
            shapes = BrandShapes,
            content = content
        )
    }
}
