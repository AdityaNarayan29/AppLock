package dev.pranav.applock.features.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import dev.pranav.applock.R
import dev.pranav.applock.ui.theme.AccentChoice
import dev.pranav.applock.ui.theme.AppAccent
import dev.pranav.applock.features.lockscreen.love.LoveConfig
import dev.pranav.applock.features.lockscreen.love.LoveNotes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Widget settings. Discreet = the widgets look like a plain calendar card (no notes, no hearts). */
object WidgetPrefs {
    private const val PREFS = "love_widget"
    private const val KEY_DISCREET = "discreet"

    fun isDiscreet(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DISCREET, false)

    fun setDiscreet(context: Context, discreet: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_DISCREET, discreet).apply()
        LoveWidgets.updateAll(context)
        TileService.requestListeningState(context, ComponentName(context, DiscreetTileService::class.java))
    }
}

/**
 * Builds both widgets. The layout follows the widget's size, so it fits however it's resized:
 * wide & short -> one-line bar, small/narrow -> day counter, normal -> note card, tall -> bigger note.
 */
object LoveWidgets {
    const val ACTION_NEXT = "dev.pranav.applock.widget.NEXT"

    private val neutralLines = listOf(
        "Make today count.", "One step at a time.", "Breathe. You've got this.",
        "Small progress is still progress.", "Stay curious.", "Keep it simple.",
        "Good things take time.", "Be kind to yourself today.", "Focus on what matters.",
        "Drink some water.", "Today is a fresh start.", "Do one thing well.",
    )

    private enum class Style { SLIM, COUNTER, CARD, TALL }

    fun updateAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        listOf(LoveWidgetProvider::class.java, LoveCounterWidgetProvider::class.java).forEach { cls ->
            manager.getAppWidgetIds(ComponentName(context, cls)).forEach { id ->
                update(context, manager, id, counterFirst = cls == LoveCounterWidgetProvider::class.java)
            }
        }
    }

    fun update(context: Context, manager: AppWidgetManager, id: Int, counterFirst: Boolean) {
        val config = LoveNotes.load(context)
        val message = config.pickMessage() // same note in every size of this widget
        val line = neutralLines.random()
        fun forSize(widthDp: Float, heightDp: Float) =
            build(context, config, message, line, styleFor(widthDp, heightDp, counterFirst), compact = widthDp < 200, minSideDp = minOf(widthDp, heightDp))

        val views = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Android 12+: the home screen picks the best layout for the current size and orientation
            RemoteViews(
                mapOf(
                    SizeF(40f, 40f) to forSize(40f, 40f),
                    SizeF(180f, 40f) to forSize(180f, 40f),
                    SizeF(100f, 100f) to forSize(100f, 100f),
                    SizeF(150f, 150f) to forSize(150f, 150f),
                    SizeF(200f, 100f) to forSize(200f, 100f),
                    SizeF(200f, 220f) to forSize(200f, 220f),
                    SizeF(250f, 180f) to forSize(250f, 180f),
                )
            )
        } else {
            // Older Android: use the size the home screen reports (portrait)
            val o: Bundle = manager.getAppWidgetOptions(id)
            val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250).toFloat()
            val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 110).toFloat()
            forSize(w, h)
        }
        manager.updateAppWidget(id, views)
    }

    private fun styleFor(w: Float, h: Float, counterFirst: Boolean): Style = when {
        h < 100 && w >= 180 -> Style.SLIM
        counterFirst || w < 200 || h < 100 -> Style.COUNTER
        h >= 220 -> Style.TALL
        else -> Style.CARD
    }

    private fun build(
        context: Context, config: LoveConfig, message: String, neutral: String, style: Style, compact: Boolean,
        minSideDp: Float,
    ): RemoteViews {
        val pkg = context.packageName
        val views = if (WidgetPrefs.isDiscreet(context)) {
            RemoteViews(pkg, R.layout.widget_discreet).apply {
                val now = Date()
                setTextViewText(R.id.widget_month, SimpleDateFormat("MMM", Locale.getDefault()).format(now).uppercase())
                setTextViewText(R.id.widget_day, SimpleDateFormat("d", Locale.getDefault()).format(now))
                setTextViewText(R.id.widget_weekday, SimpleDateFormat("EEEE", Locale.getDefault()).format(now))
                setTextViewText(R.id.widget_line, neutral)
                // Very small: just the date tile
                setViewVisibility(R.id.widget_text_col, if (compact && style == Style.COUNTER) View.GONE else View.VISIBLE)
            }
        } else {
            val night = config.isNight()
            // Colour choice from Settings > Appearance
            val choice = AppAccent.current(context)
            val dayAccent = AppAccent.accent(context, choice)
            val (dayBg, dayPill) = when (choice) {
                AccentChoice.ROSE -> R.drawable.widget_bg_rose to R.drawable.widget_pill_rose
                AccentChoice.OCEAN -> R.drawable.widget_bg_ocean to R.drawable.widget_pill_ocean
                AccentChoice.MINT -> R.drawable.widget_bg_mint to R.drawable.widget_pill_mint
                AccentChoice.LAVENDER -> R.drawable.widget_bg_lavender to R.drawable.widget_pill_lavender
                AccentChoice.SUNSET -> R.drawable.widget_bg_sunset to R.drawable.widget_pill_sunset
                AccentChoice.MATCH_PHONE -> R.drawable.widget_bg_neutral to R.drawable.widget_pill_neutral
            }
            val accent = if (night) 0xFFF2C14E.toInt() else dayAccent.toArgb()
            val bg = if (night) R.drawable.widget_bg_night else dayBg
            val pillBg = if (night) R.drawable.widget_pill_gold else dayPill
            val pillText = if (night) 0xFFF2C14E.toInt() else lerp(dayAccent, Color.White, 0.35f).toArgb()
            val days = config.daysLine()

            when (style) {
                Style.SLIM -> RemoteViews(pkg, R.layout.widget_love_slim).apply {
                    setInt(R.id.widget_root, "setBackgroundResource", bg)
                    setInt(R.id.widget_heart, "setColorFilter", accent)
                    setTextViewText(R.id.widget_note, message)
                    setPill(this, days?.substringBefore(" of us"), pillBg, pillText)
                }

                Style.COUNTER -> RemoteViews(pkg, R.layout.widget_love_counter).apply {
                    setInt(R.id.widget_root, "setBackgroundResource", bg)
                    setInt(R.id.widget_heart, "setColorFilter", accent)
                    val n = config.daysTogether()
                    // Number size follows the widget size so it stays centred and never clips
                    setTextViewTextSize(
                        R.id.widget_number, TypedValue.COMPLEX_UNIT_SP,
                        (minSideDp * 0.26f).coerceIn(18f, 48f)
                    )
                    setViewVisibility(R.id.widget_heart, if (minSideDp < 80) View.GONE else View.VISIBLE)
                    if (n != null) {
                        setTextViewText(R.id.widget_number, String.format(Locale.US, "%,d", n))
                        setTextViewText(R.id.widget_caption, "days of us")
                    } else {
                        setTextViewText(R.id.widget_number, "♥")
                        setTextViewText(R.id.widget_caption, message)
                    }
                }

                Style.CARD, Style.TALL -> RemoteViews(pkg, R.layout.widget_love_large).apply {
                    setInt(R.id.widget_root, "setBackgroundResource", bg)
                    setInt(R.id.widget_heart, "setColorFilter", accent)
                    setViewVisibility(R.id.widget_moon, if (night) View.VISIBLE else View.GONE)
                    setTextViewText(R.id.widget_label, if (night) "GOODNIGHT NOTE" else "TODAY'S NOTE")
                    setTextViewText(R.id.widget_note, message)
                    val tall = style == Style.TALL
                    setInt(R.id.widget_note, "setMaxLines", if (tall) 7 else 3)
                    setTextViewTextSize(R.id.widget_note, TypedValue.COMPLEX_UNIT_SP, if (tall) 24f else 20f)
                    setPill(this, days?.removeSuffix(" ❤")?.removeSuffix(" 🎉"), pillBg, pillText)
                }
            }
        }

        // Tap: another note (or another neutral line in Discreet mode)
        val tap = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, LoveWidgetProvider::class.java).setAction(ACTION_NEXT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        views.setOnClickPendingIntent(R.id.widget_root, tap)
        return views
    }

    private fun setPill(views: RemoteViews, text: String?, bg: Int, color: Int) {
        if (text.isNullOrBlank()) {
            views.setViewVisibility(R.id.widget_pill, View.GONE)
        } else {
            views.setViewVisibility(R.id.widget_pill, View.VISIBLE)
            views.setTextViewText(R.id.widget_pill, text)
            views.setInt(R.id.widget_pill, "setBackgroundResource", bg)
            views.setTextColor(R.id.widget_pill, color)
        }
    }

    /** Fetch the latest love-notes.json (download only) in the background, then redraw. */
    fun refreshInBackground(context: Context, pending: android.content.BroadcastReceiver.PendingResult) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (LoveNotes.refresh(context) != null) updateAll(context)
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }
    }
}

/** Large widget: "Love note" (adapts to any size). */
class LoveWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { LoveWidgets.update(context, manager, it, counterFirst = false) }
        LoveWidgets.refreshInBackground(context, goAsync())
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) {
        LoveWidgets.update(context, manager, id, counterFirst = false)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == LoveWidgets.ACTION_NEXT) LoveWidgets.updateAll(context)
    }
}

/** Small widget: "Days of us" counter (adapts to any size). */
class LoveCounterWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { LoveWidgets.update(context, manager, it, counterFirst = true) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) {
        LoveWidgets.update(context, manager, id, counterFirst = true)
    }
}

/** Quick Settings tile: one tap switches the widgets between normal and Discreet. */
class DiscreetTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        WidgetPrefs.setDiscreet(this, !WidgetPrefs.isDiscreet(this))
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val discreet = WidgetPrefs.isDiscreet(this)
        tile.state = if (discreet) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Discreet"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (discreet) "On" else "Off"
        }
        tile.updateTile()
    }
}
