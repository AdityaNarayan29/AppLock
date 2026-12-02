package dev.pranav.applock.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb

/**
 * App colour choice (Settings > Appearance > Colour). Only the accent and the faint background
 * tint change; layout, glow and animations stay the same. MATCH_PHONE follows the phone's
 * wallpaper colours (Android 12+).
 */
enum class AccentChoice(val label: String, val accent: Long, val background: Long) {
    ROSE("Rose", 0xFFFF5C8A, 0xFF120E16),
    OCEAN("Ocean", 0xFF4DA3FF, 0xFF0D1218),
    MINT("Mint", 0xFF34D399, 0xFF0C1311),
    LAVENDER("Lavender", 0xFFA78BFA, 0xFF110E18),
    SUNSET("Sunset", 0xFFFF9F43, 0xFF140F0C),
    MATCH_PHONE("Match phone", 0xFFFF5C8A, 0xFF111214);

    val available: Boolean get() = this != MATCH_PHONE || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
}

object AppAccent {
    private const val PREFS = "appearance"
    private const val KEY = "accent"

    /** Observable, so the whole UI recolours as soon as it changes. */
    var choice by mutableStateOf<AccentChoice?>(null)
        private set

    fun current(context: Context): AccentChoice {
        choice?.let { return it }
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        val c = AccentChoice.entries.firstOrNull { it.name == saved && it.available } ?: AccentChoice.ROSE
        choice = c
        return c
    }

    fun set(context: Context, c: AccentChoice) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, c.name).apply()
        choice = c
    }

    /** The accent colour, read from the phone's wallpaper colours for MATCH_PHONE. */
    fun accent(context: Context, c: AccentChoice = current(context)): Color =
        if (c == AccentChoice.MATCH_PHONE && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            dynamicDarkColorScheme(context).primary
        } else Color(c.accent)

    fun background(context: Context, c: AccentChoice = current(context)): Color =
        if (c == AccentChoice.MATCH_PHONE && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Very dark, with just a hint of the phone's colour
            lerp(Color(0xFF0E0F12), dynamicDarkColorScheme(context).primary, 0.05f)
        } else Color(c.background)

    fun accentArgb(context: Context): Int = accent(context).toArgb()

    /** Full dark colour scheme for the app, built around the accent. */
    fun scheme(accent: Color, bg: Color): ColorScheme {
        val white = Color(0xFFF6EEF2)
        fun up(k: Float) = lerp(bg, Color.White, k)
        return darkColorScheme(
            primary = accent,
            onPrimary = Color.White,
            primaryContainer = lerp(bg, accent, 0.32f),
            onPrimaryContainer = lerp(Color.White, accent, 0.12f),
            inversePrimary = lerp(accent, Color.Black, 0.3f),
            secondary = lerp(accent, Color.White, 0.55f),
            onSecondary = lerp(bg, Color.Black, 0.3f),
            secondaryContainer = lerp(bg, accent, 0.14f),
            onSecondaryContainer = lerp(Color.White, accent, 0.1f),
            tertiary = lerp(accent, Color(0xFFC9A2FF), 0.5f),
            onTertiary = Color(0xFF2A1748),
            tertiaryContainer = lerp(bg, accent, 0.2f),
            onTertiaryContainer = Color(0xFFEBDCFF),
            background = bg,
            onBackground = white,
            surface = bg,
            onSurface = white,
            surfaceVariant = up(0.10f),
            onSurfaceVariant = Color(0xFFCFC3CA),
            surfaceTint = accent,
            inverseSurface = white,
            inverseOnSurface = up(0.08f),
            error = Color(0xFFFF8A80),
            onError = Color(0xFF3B0A0A),
            errorContainer = Color(0xFF5C1A1A),
            onErrorContainer = Color(0xFFFFDAD6),
            outline = up(0.28f),
            outlineVariant = up(0.16f),
            scrim = Color.Black,
            surfaceBright = up(0.12f),
            surfaceDim = bg,
            surfaceContainerLowest = lerp(bg, Color.Black, 0.3f),
            surfaceContainerLow = up(0.03f),
            surfaceContainer = up(0.05f),
            surfaceContainerHigh = up(0.08f),
            surfaceContainerHighest = up(0.11f),
        )
    }
}
