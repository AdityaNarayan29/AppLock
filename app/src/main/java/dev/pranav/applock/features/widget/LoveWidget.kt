package dev.pranav.applock.features.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.View
import android.widget.RemoteViews
import dev.pranav.applock.R
import dev.pranav.applock.features.lockscreen.love.LoveNotes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Widget settings. Discreet = the widget looks like a plain date card (no notes, no hearts). */
object WidgetPrefs {
    private const val PREFS = "love_widget"
    private const val KEY_DISCREET = "discreet"

    fun isDiscreet(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DISCREET, false)

    fun setDiscreet(context: Context, discreet: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_DISCREET, discreet).apply()
        LoveWidgetProvider.updateAll(context)
        TileService.requestListeningState(context, ComponentName(context, DiscreetTileService::class.java))
    }
}

/**
 * Home-screen widget: today's love note + "N days of us" (Starry Night colours after 9 PM).
 * Tap for another note. In Discreet mode it shows only the date and a neutral line.
 */
class LoveWidgetProvider : AppWidgetProvider() {

    companion object {
        private const val ACTION_NEXT = "dev.pranav.applock.widget.NEXT"

        private val neutralLines = listOf(
            "Make today count.", "One step at a time.", "Breathe. You've got this.",
            "Small progress is still progress.", "Stay curious.", "Keep it simple.",
            "Good things take time.", "Be kind to yourself today.", "Focus on what matters.",
            "Drink some water.", "Today is a fresh start.", "Do one thing well.",
        )

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, LoveWidgetProvider::class.java))
            if (ids.isNotEmpty()) render(context, manager, ids)
        }

        private fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val views = RemoteViews(context.packageName, R.layout.widget_love)

            if (WidgetPrefs.isDiscreet(context)) {
                views.setInt(R.id.widget_root, "setBackgroundResource", R.drawable.widget_bg_discreet)
                views.setTextViewText(R.id.widget_label, "TODAY")
                views.setTextColor(R.id.widget_label, 0xFF9AA0A6.toInt())
                views.setViewVisibility(R.id.widget_note, View.GONE)
                views.setViewVisibility(R.id.widget_plain, View.VISIBLE)
                views.setTextViewText(R.id.widget_plain, SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(Date()))
                views.setViewVisibility(R.id.widget_sub, View.VISIBLE)
                views.setTextViewText(R.id.widget_sub, neutralLines.random())
                views.setTextColor(R.id.widget_sub, 0xFFBDC1C6.toInt())
            } else {
                val config = LoveNotes.load(context)
                val night = config.isNight()
                val accent = if (night) 0xFFF2C14E.toInt() else 0xFFFF5C8A.toInt()
                views.setInt(
                    R.id.widget_root, "setBackgroundResource",
                    if (night) R.drawable.widget_bg_night else R.drawable.widget_bg_rose
                )
                views.setTextViewText(R.id.widget_label, if (night) "GOODNIGHT NOTE" else "TODAY'S NOTE")
                views.setTextColor(R.id.widget_label, if (night) 0xFF9AA3C2.toInt() else 0xFFA898A2.toInt())
                views.setViewVisibility(R.id.widget_plain, View.GONE)
                views.setViewVisibility(R.id.widget_note, View.VISIBLE)
                views.setTextViewText(R.id.widget_note, config.pickMessage())
                val days = config.daysLine()
                views.setViewVisibility(R.id.widget_sub, if (days != null) View.VISIBLE else View.GONE)
                views.setTextViewText(R.id.widget_sub, days ?: "")
                views.setTextColor(R.id.widget_sub, accent)
            }

            // Tap: show another note (or another neutral line in Discreet mode)
            val tap = PendingIntent.getBroadcast(
                context, 0,
                Intent(context, LoveWidgetProvider::class.java).setAction(ACTION_NEXT),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            views.setOnClickPendingIntent(R.id.widget_root, tap)
            manager.updateAppWidget(ids, views)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context, manager, ids)
        // Also fetch the latest love-notes.json (download only), then redraw if it changed
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (LoveNotes.refresh(context) != null) render(context, manager, ids)
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_NEXT) updateAll(context)
    }
}

/** Quick Settings tile: one tap switches the widget between normal and Discreet. */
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
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            tile.subtitle = if (discreet) "On" else "Off"
        }
        tile.updateTile()
    }
}
