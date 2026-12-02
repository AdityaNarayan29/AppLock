package dev.pranav.applock.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.expressiveLightColorScheme
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val RoseAccent = Color(0xFFFF5C8A)
val RoseNight = Color(0xFF120E16)

private val RoseGlassColors = darkColorScheme(
    primary = RoseAccent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF4A1A2C),
    onPrimaryContainer = Color(0xFFFFD9E2),
    inversePrimary = Color(0xFFB4234D),
    secondary = Color(0xFFE7B8C6),
    onSecondary = Color(0xFF2B1620),
    secondaryContainer = Color(0xFF33222B),
    onSecondaryContainer = Color(0xFFF6DCE5),
    tertiary = Color(0xFFC9A2FF),
    onTertiary = Color(0xFF2A1748),
    tertiaryContainer = Color(0xFF3A2A55),
    onTertiaryContainer = Color(0xFFEBDCFF),
    background = RoseNight,
    onBackground = Color(0xFFF6EEF2),
    surface = RoseNight,
    onSurface = Color(0xFFF6EEF2),
    surfaceVariant = Color(0xFF2A2128),
    onSurfaceVariant = Color(0xFFCFC3CA),
    surfaceTint = RoseAccent,
    inverseSurface = Color(0xFFF6EEF2),
    inverseOnSurface = Color(0xFF231B21),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF3B0A0A),
    errorContainer = Color(0xFF5C1A1A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF5A4B54),
    outlineVariant = Color(0xFF3A2F37),
    scrim = Color.Black,
    surfaceBright = Color(0xFF2E242B),
    surfaceDim = RoseNight,
    surfaceContainerLowest = Color(0xFF0D0A10),
    surfaceContainerLow = Color(0xFF17121B),
    surfaceContainer = Color(0xFF1C161F),
    surfaceContainerHigh = Color(0xFF241D27),
    surfaceContainerHighest = Color(0xFF2C242F),
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppLockTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Dynamic color is available on Android 12+
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    // "Rose Glass": one fixed dark theme for the whole app, matching the Midnight Rose lock screen.
    // (Ignores light mode and wallpaper colours on purpose.)
    val context = LocalContext.current
    // Chosen colour (Rose, Ocean, Mint, Lavender, Sunset or Match phone); recolours instantly
    val choice = AppAccent.current(context)
    val colorScheme = remember(choice) {
        AppAccent.scheme(AppAccent.accent(context, choice), AppAccent.background(context, choice))
    }
    val shapes = Shapes(largeIncreased = RoundedCornerShape(36.0.dp))

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = shapes,
        content = content,
        motionScheme = MotionScheme.expressive()
    )
}

/** Slow 0.8..1.2 "breathing" value for the rose glow. Read it inside draw code only. */
@Composable
fun rememberRoseBreath(): () -> Float {
    val t = rememberInfiniteTransition(label = "roseBreath")
    val v by t.animateFloat(
        initialValue = 0.8f, targetValue = 1.2f,
        animationSpec = infiniteRepeatable(tween(4200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "roseBreathValue"
    )
    return { v }
}

/** Rose Glass page background: deep night colour with a soft (optionally breathing) rose glow at the top. */
fun Modifier.roseGlowBackground(
    breath: () -> Float = { 1f },
    accent: Color = RoseAccent,
    background: Color = RoseNight,
): Modifier = drawBehind {
    drawRect(background)
    val b = breath()
    val center = Offset(size.width * 0.15f, -size.width * 0.1f)
    val radius = size.width * 1.05f * (0.9f + 0.1f * b)
    drawCircle(
        brush = Brush.radialGradient(
            listOf(accent.copy(alpha = 0.26f * b), Color.Transparent),
            center = center,
            radius = radius
        ),
        radius = radius,
        center = center
    )
}
