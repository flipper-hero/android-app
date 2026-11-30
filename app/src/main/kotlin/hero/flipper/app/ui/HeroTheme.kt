package hero.flipper.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import hero.flipper.app.theme.ThemeColors

internal val HeroAccent = Color(ThemeColors.accent or 0xFF000000.toInt())
internal val HeroBackground = Color(ThemeColors.background or 0xFF000000.toInt())
internal val HeroCardBg = Color(ThemeColors.card or 0xFF000000.toInt())
internal val HeroCardElevated = Color(0xFF242426)
internal val HeroStroke = Color.White.copy(alpha = 0.09f)
internal val HeroOk = Color(ThemeColors.ok or 0xFF000000.toInt())
internal val HeroDanger = Color(ThemeColors.danger or 0xFF000000.toInt())
internal val HeroWarning = Color(0xFFFFD60A)
internal val HeroInk = Color(0xFFF5F5F7)
internal val HeroSecondaryInk = Color(0xFF9E9EA4)
internal val HeroTertiaryInk = Color(0xFF636366)

val HeroDarkColorScheme = darkColorScheme(
    primary = HeroAccent,
    onPrimary = Color.Black,
    secondaryContainer = Color(0xFF3B290F),
    onSecondaryContainer = Color(0xFFFFB866),
    background = HeroBackground,
    onBackground = HeroInk,
    surface = HeroCardBg,
    onSurface = HeroInk,
    surfaceContainer = HeroCardBg,
    surfaceContainerHigh = HeroCardElevated,
    error = HeroDanger,
    onError = Color.White,
)

@Composable
internal fun AmbientGlow(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0.0f to HeroAccent.copy(alpha = 0.14f),
                    0.45f to Color.Transparent,
                ),
            ),
    )
}
