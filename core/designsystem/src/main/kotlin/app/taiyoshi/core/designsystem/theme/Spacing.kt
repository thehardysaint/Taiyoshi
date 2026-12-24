package app.taiyoshi.core.designsystem.theme

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Spacing scale. Screens must use these values instead of raw dp so
 * layout rhythm stays consistent across the app.
 */
data class TaiyoshiSpacing(
    val extraSmall: Dp = 4.dp,
    val small: Dp = 8.dp,
    val medium: Dp = 16.dp,
    val large: Dp = 24.dp,
    val extraLarge: Dp = 32.dp,
    val sectionGap: Dp = 40.dp,
    /** Standard horizontal screen padding. */
    val screenHorizontal: Dp = 16.dp,
    /** Standard vertical screen padding. */
    val screenVertical: Dp = 12.dp,
    /** Minimum touch target per accessibility guidance. */
    val touchTarget: Dp = 48.dp,
)

val LocalTaiyoshiSpacing = compositionLocalOf { TaiyoshiSpacing() }
