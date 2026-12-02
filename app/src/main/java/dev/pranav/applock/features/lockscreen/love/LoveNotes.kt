package dev.pranav.applock.features.lockscreen.love

import android.content.Context
import android.util.Log
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import dev.pranav.applock.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.time.LocalDate
import java.time.Period
import java.time.temporal.ChronoUnit
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Love notes shown on the lock screen.
 *
 * The notes come from a small JSON file (see love-notes.json in the repo root) whose
 * address is set in strings.xml -> love_notes_url. The app only DOWNLOADS that file;
 * it never sends anything from the phone. If the URL is empty or the phone is offline,
 * the last downloaded notes (or the built-in defaults below) are used.
 */
data class LoveConfig(
    val messages: List<String>,
    val morning: List<String>,
    val night: List<String>,
    val special: Map<String, List<String>>, // "MM-dd" -> one or more messages for that day
    val hearts: Boolean,
    val color: Color,
    /** Day you got together; shows "N days of us" and fills {days} / {years}. */
    val since: LocalDate? = null,
    /** Starry Night look between 9 PM and 5 AM. */
    val nightMode: Boolean = true,
    val nightColor: Color = Color(0xFFF2C14E),
) {
    fun isNight(now: Date = Date()): Boolean {
        val hour = Calendar.getInstance().apply { time = now }.get(Calendar.HOUR_OF_DAY)
        return nightMode && (hour >= 21 || hour < 5)
    }

    fun daysTogether(today: LocalDate = LocalDate.now()): Long? =
        since?.let { ChronoUnit.DAYS.between(it, today) }?.takeIf { it >= 0 }

    /** "3,020 days of us", with a little celebration on round numbers. */
    fun daysLine(today: LocalDate = LocalDate.now()): String? {
        val d = daysTogether(today) ?: return null
        val n = String.format(Locale.US, "%,d", d)
        return if (d > 0 && d % 100 == 0L) "Day $n of us 🎉" else "$n days of us ❤"
    }

    fun pickMessage(now: Date = Date()): String {
        val today = SimpleDateFormat("MM-dd", Locale.US).format(now)
        special[today]?.takeIf { it.isNotEmpty() }?.let { return fill(it.random()) }

        val hour = Calendar.getInstance().apply { time = now }.get(Calendar.HOUR_OF_DAY)
        val pool = when {
            hour in 5..11 && morning.isNotEmpty() -> morning
            (hour >= 21 || hour < 5) && night.isNotEmpty() -> night
            else -> messages
        }
        return fill(pool.ifEmpty { DEFAULT.messages }.random())
    }

    /** Fills {days} and {years} in a message. */
    private fun fill(text: String): String {
        val today = LocalDate.now()
        val days = daysTogether(today)
        val years = since?.let { Period.between(it, today).years }
        return text
            .replace("{days}", days?.let { String.format(Locale.US, "%,d", it) } ?: "so many")
            .replace("{years}", years?.toString() ?: "")
    }

    companion object {
        val DEFAULT = LoveConfig(
            messages = listOf("Hi love ❤️", "Thinking of you 🌸", "You're my favourite person 💕"),
            morning = listOf("Good morning, beautiful ☀️"),
            night = listOf("Sleep well, I love you 🌙"),
            special = emptyMap(),
            hearts = true,
            color = Color(0xFFFF5C8A),
        )

        fun parse(json: String): LoveConfig {
            val o = JSONObject(json)
            fun list(key: String, fallback: List<String>): List<String> {
                val arr: JSONArray = o.optJSONArray(key) ?: return fallback
                return (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            }
            fun color(key: String, fallback: Color): Color = runCatching {
                Color(android.graphics.Color.parseColor(o.getString(key)))
            }.getOrDefault(fallback)

            // A special day can have one message or a list of them
            val special = mutableMapOf<String, List<String>>()
            o.optJSONObject("special")?.let { s ->
                s.keys().forEach { k ->
                    val arr = s.optJSONArray(k)
                    special[k] = if (arr != null) {
                        (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
                    } else {
                        listOf(s.optString(k)).filter { it.isNotBlank() }
                    }
                }
            }
            val since = o.optString("since", "").takeIf { it.isNotBlank() }
                ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

            return LoveConfig(
                messages = list("messages", DEFAULT.messages),
                morning = list("morning", emptyList()),
                night = list("night", emptyList()),
                special = special,
                hearts = o.optBoolean("hearts", true),
                color = color("color", DEFAULT.color),
                since = since,
                nightMode = o.optBoolean("nightMode", true),
                nightColor = color("nightColor", Color(0xFFF2C14E)),
            )
        }
    }
}

object LoveNotes {
    private const val TAG = "LoveNotes"
    private const val PREFS = "love_notes"
    private const val KEY_JSON = "json"
    private const val KEY_FETCHED_AT = "fetched_at"
    private const val REFRESH_INTERVAL_MS = 30 * 60 * 1000L // check for new notes at most every 30 min

    fun load(context: Context): LoveConfig {
        val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_JSON, null)
            ?: return LoveConfig.DEFAULT
        return runCatching { LoveConfig.parse(json) }.getOrDefault(LoveConfig.DEFAULT)
    }

    /** Downloads the notes file if it's time to. Returns the new config, or null if unchanged. */
    suspend fun refresh(context: Context): LoveConfig? = withContext(Dispatchers.IO) {
        val url = context.getString(R.string.love_notes_url).trim()
        if (url.isEmpty()) return@withContext null

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getLong(KEY_FETCHED_AT, 0L)
        if (System.currentTimeMillis() - last < REFRESH_INTERVAL_MS) return@withContext null

        try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
                useCaches = false
            }
            try {
                if (conn.responseCode != 200) return@withContext null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val config = LoveConfig.parse(body) // validate before saving
                prefs.edit()
                    .putString(KEY_JSON, body)
                    .putLong(KEY_FETCHED_AT, System.currentTimeMillis())
                    .apply()
                config
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not refresh love notes", e)
            null
        }
    }
}

/** Current love-notes config; refreshes from the internet in the background. */
@Composable
fun rememberLoveConfig(): LoveConfig {
    val context = LocalContext.current
    var config by remember { mutableStateOf(LoveNotes.load(context)) }
    LaunchedEffect(Unit) {
        LoveNotes.refresh(context)?.let { config = it }
    }
    return config
}

private data class Heart(
    val x: Float,       // 0..1 horizontal position
    val size: Float,    // px multiplier
    val speed: Float,   // loops per animation cycle
    val phase: Float,   // 0..1 start offset
    val sway: Float,    // horizontal wobble amount
)

/** Soft hearts floating up the screen. Purely decorative. */
@Composable
fun FloatingHearts(color: Color, modifier: Modifier = Modifier, count: Int = 14) {
    val hearts = remember(count) {
        val r = Random(42)
        List(count) {
            Heart(
                x = r.nextFloat(),
                size = 0.6f + r.nextFloat() * 0.9f,
                speed = if (r.nextBoolean()) 1f else 2f,
                phase = r.nextFloat(),
                sway = 0.5f + r.nextFloat(),
            )
        }
    }
    val transition = rememberInfiniteTransition(label = "hearts")
    val t by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 16000, easing = LinearEasing)),
        label = "heartsProgress",
    )

    Canvas(modifier = modifier) {
        val base = size.minDimension / 14f
        hearts.forEach { h ->
            val p = (t * h.speed + h.phase) % 1f // 0 = bottom, 1 = top
            val s = base * h.size
            val y = size.height + s - p * (size.height + 2 * s)
            val x = h.x * size.width + sin((p * 2 * PI * h.sway).toFloat()) * s
            // fade in at the bottom, fade out near the top
            val alpha = 0.35f * minOf(1f, p * 5f, (1f - p) * 3f)
            drawPath(heartPath(x, y, s), color = color.copy(alpha = alpha))
        }
    }
}

internal fun heartPath(cx: Float, cy: Float, s: Float) = Path().apply {
    moveTo(cx, cy + s * 0.35f)
    cubicTo(cx - s * 0.6f, cy - s * 0.05f, cx - s * 0.3f, cy - s * 0.6f, cx, cy - s * 0.2f)
    cubicTo(cx + s * 0.3f, cy - s * 0.6f, cx + s * 0.6f, cy - s * 0.05f, cx, cy + s * 0.35f)
    close()
}
