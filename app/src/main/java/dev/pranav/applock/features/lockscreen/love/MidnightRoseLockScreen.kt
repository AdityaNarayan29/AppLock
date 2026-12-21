package dev.pranav.applock.features.lockscreen.love

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import dev.pranav.applock.ui.icons.Backspace
import dev.pranav.applock.ui.icons.Fingerprint
import kotlinx.coroutines.launch

private val Night = Color(0xFF120E16)
private val StarryNavy = Color(0xFF0A0F24)
private var lastAutoBiometric = 0L
private val Muted = Color(0xFFA898A2)
private val Soft = Color(0xFFCFC3CA)

/**
 * "Midnight Rose" PIN lock screen: dark background with a breathing rose glow, floating hearts,
 * the love note from love-notes.json, bouncing heart PIN dots and glowing glass keys.
 */
@Composable
fun MidnightRoseLockScreen(
    appName: String?,
    packageName: String?,
    showBiometricButton: Boolean,
    autoUnlock: Boolean,
    onBiometricAuth: () -> Unit,
    onPinAttempt: (String) -> Boolean,
    onClose: () -> Unit,
    showClose: Boolean = true,
    autoBiometric: Boolean = false,
    /** PIN length if known (0 = unknown): limits typing and unlocks at the last digit. */
    pinLength: Int = 0,
    /** Face unlock status shown instead of "ENTER YOUR PIN" (null = normal PIN text). */
    statusText: String? = null,
    /** Tapping the status line (e.g. "try face again"); null = not tappable. */
    onStatusClick: (() -> Unit)? = null,
) {
    // Fingerprint first: open the prompt right away (at most once every few seconds,
    // so cancelling it to use the PIN doesn't immediately reopen it)
    LaunchedEffect(Unit) {
        val now = System.currentTimeMillis()
        if (autoBiometric && showBiometricButton && now - lastAutoBiometric > 5000) {
            lastAutoBiometric = now
            onBiometricAuth()
        }
    }

    val config = rememberLoveConfig()
    // Starry Night between 9 PM and 5 AM: deep navy, gold accent, twinkling stars and a moon
    val night = remember(config) { config.isNight() }
    val ctx = LocalContext.current
    // Colour choice from Settings > Appearance (Rose keeps the love-notes colour)
    val choice = dev.pranav.applock.ui.theme.AppAccent.current(ctx)
    val dayAccent = if (choice == dev.pranav.applock.ui.theme.AccentChoice.ROSE) config.color
        else dev.pranav.applock.ui.theme.AppAccent.accent(ctx, choice)
    val accent = if (night) config.nightColor else dayAccent
    val background = if (night) StarryNavy else dev.pranav.applock.ui.theme.AppAccent.background(ctx, choice)
    val message = remember(config) { config.pickMessage() }
    val daysLine = remember(config) { config.daysLine() }
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val shake = remember { Animatable(0f) }

    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }

    val icon = remember(packageName) {
        packageName?.let {
            runCatching { context.packageManager.getApplicationIcon(it).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        }
    }

    // ---- Motion ----
    // Slow "breathing" of the rose glow
    val breath = rememberInfiniteTransition(label = "breath")
    val glow by breath.animateFloat(
        initialValue = 0.75f, targetValue = 1.15f,
        animationSpec = infiniteRepeatable(tween(3600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "glow"
    )
    // Entrance: top content and keypad fade + slide up, keypad slightly later
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }
    val topIn by animateFloatAsState(if (appeared) 1f else 0f, tween(550, easing = FastOutSlowInEasing), label = "topIn")
    val padIn by animateFloatAsState(if (appeared) 1f else 0f, tween(650, delayMillis = 120, easing = FastOutSlowInEasing), label = "padIn")
    val statusColor by animateColorAsState(if (error) accent else Muted, tween(250), label = "status")

    fun wrongPin() {
        error = true
        pin = ""
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        scope.launch {
            for (x in listOf(20f, -16f, 12f, -8f, 4f, 0f)) shake.animateTo(x, tween(42))
        }
    }

    fun press(digit: String) {
        val maxLen = if (pinLength > 0) pinLength else 16
        if (pin.length >= maxLen) return
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        error = false
        pin += digit
        when {
            // Known length: try as soon as the last digit is in
            pinLength > 0 && pin.length == pinLength -> {
                if (!onPinAttempt(pin)) wrongPin()
            }
            autoUnlock && pin.length >= 4 -> onPinAttempt(pin)
        }
    }

    fun submit() {
        if (pin.length >= 4 && !onPinAttempt(pin)) wrongPin()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(background)
    ) {
        // Breathing rose glow (top) and a faint counter-glow behind the keypad
        Box(
            Modifier
                .size(560.dp)
                .offset(x = (-90).dp, y = (-240).dp)
                .graphicsLayer {
                    scaleX = glow; scaleY = glow
                    alpha = 0.7f + (glow - 0.75f) * 0.75f
                }
                .background(Brush.radialGradient(listOf(accent.copy(alpha = 0.34f), Color.Transparent)))
        )
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .size(460.dp)
                .offset(y = 230.dp)
                .graphicsLayer { alpha = 1.9f - glow }
                .background(Brush.radialGradient(listOf(accent.copy(alpha = 0.12f), Color.Transparent)))
        )
        if (night) {
            TwinklingStars(Modifier.fillMaxSize())
            Moon(accent, background, Modifier.align(Alignment.TopEnd).systemBarsPadding().padding(top = 24.dp, end = 28.dp))
        }
        if (config.hearts) {
            FloatingHearts(color = accent, modifier = Modifier.fillMaxSize(), count = if (night) 6 else 10)
        }

        if (showClose) {
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .systemBarsPadding()
                    .padding(8.dp)
            ) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = Soft)
            }
        }

        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(start = 32.dp, end = 32.dp, top = 56.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                Modifier.graphicsLayer {
                    alpha = topIn
                    translationY = with(density) { (1f - topIn) * 24.dp.toPx() }
                },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // "Continue to <app>" chip with a soft breathing rose rim
                if (!appName.isNullOrBlank()) Row(
                    Modifier
                        .drawBehind {
                            drawRoundRect(
                                brush = Brush.radialGradient(
                                    listOf(accent.copy(alpha = 0.22f * glow), Color.Transparent),
                                    center = Offset(size.width / 2, size.height / 2),
                                    radius = size.width * 0.75f
                                ),
                                topLeft = Offset(-size.width * 0.15f, -size.height * 0.6f),
                                size = androidx.compose.ui.geometry.Size(size.width * 1.3f, size.height * 2.2f)
                            )
                        }
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(1.dp, accent.copy(alpha = 0.10f + 0.14f * (glow - 0.75f) / 0.4f), RoundedCornerShape(999.dp))
                        .padding(start = 8.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (icon != null) {
                        Image(
                            bitmap = icon,
                            contentDescription = null,
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(8.dp))
                        )
                    }
                    Text(
                        text = "Continue to $appName",
                        color = Soft,
                        fontSize = 14.sp
                    )
                }

                Spacer(Modifier.height(40.dp))
                Text(
                    text = message,
                    color = Color.White,
                    fontFamily = FontFamily.Serif,
                    fontStyle = FontStyle.Italic,
                    fontSize = 32.sp,
                    lineHeight = 39.sp,
                    textAlign = TextAlign.Center
                )
                if (daysLine != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(daysLine, color = accent.copy(alpha = 0.9f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(12.dp))
                val statusTap = if (!error) onStatusClick else null
                Text(
                    text = if (error) "Wrong PIN, try again" else statusText ?: "ENTER YOUR PIN",
                    color = if (statusTap != null) accent else statusColor,
                    fontSize = 13.sp,
                    letterSpacing = 1.sp,
                    textAlign = TextAlign.Center,
                    modifier = if (statusTap != null) Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button, onClick = statusTap)
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                    else Modifier
                )

                Spacer(Modifier.height(28.dp))
                Row(
                    Modifier.graphicsLayer { translationX = shake.value },
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    repeat(maxOf(if (pinLength > 0) pinLength else 4, pin.length)) { i -> HeartDot(filled = i < pin.length, accent = accent) }
                }

                AnimatedVisibility(
                    visible = pinLength == 0 && !autoUnlock && pin.length >= 4,
                    enter = fadeIn(tween(200)) + scaleIn(spring(dampingRatio = 0.55f), initialScale = 0.8f),
                    exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.9f)
                ) {
                    Box(Modifier.padding(top = 22.dp)) {
                        Box(
                            Modifier
                                .drawBehind {
                                    drawCircle(
                                        Brush.radialGradient(
                                            listOf(accent.copy(alpha = 0.45f), Color.Transparent),
                                            center = center, radius = size.width * 0.7f
                                        ),
                                        radius = size.width * 0.7f
                                    )
                                }
                                .clip(RoundedCornerShape(999.dp))
                                .background(accent)
                                .clickable(role = Role.Button, onClick = { submit() })
                                .padding(horizontal = 28.dp, vertical = 12.dp)
                        ) {
                            Text("Unlock", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            Column(
                Modifier.graphicsLayer {
                    alpha = padIn
                    translationY = with(density) { (1f - padIn) * 48.dp.toPx() }
                },
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                    listOf("bio", "0", "del"),
                ).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) {
                        row.forEach { key ->
                            when (key) {
                                "bio" -> if (showBiometricButton) {
                                    FingerprintKey(accent = accent, onClick = onBiometricAuth)
                                } else {
                                    Spacer(Modifier.size(76.dp))
                                }

                                "del" -> PlainKey(accent = accent, onClick = {
                                    if (pin.isNotEmpty()) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        pin = pin.dropLast(1)
                                    }
                                }) {
                                    Icon(Backspace, contentDescription = "Delete", tint = Soft, modifier = Modifier.size(28.dp))
                                }

                                else -> GlassKey(accent = accent, onClick = { press(key) }) {
                                    Text(key, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Light)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Round glass key: sinks, brightens and glows rose while pressed, springs back on release. */
@Composable
private fun GlassKey(accent: Color, onClick: () -> Unit, content: @Composable () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val p by animateFloatAsState(
        if (pressed) 1f else 0f,
        if (pressed) tween(70) else spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow),
        label = "keyPress"
    )
    Box(
        Modifier
            .size(76.dp)
            .graphicsLayer {
                val s = 1f - 0.08f * p
                scaleX = s; scaleY = s
            }
            .drawBehind {
                if (p > 0.01f) drawCircle(
                    Brush.radialGradient(
                        listOf(accent.copy(alpha = 0.45f * p.coerceIn(0f, 1f)), Color.Transparent),
                        center = center, radius = size.minDimension * 0.85f
                    ),
                    radius = size.minDimension * 0.85f
                )
            }
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.05f + 0.12f * p.coerceIn(0f, 1f)))
            .border(1.dp, lerpColor(Color.White.copy(alpha = 0.10f), accent.copy(alpha = 0.7f), p.coerceIn(0f, 1f)), CircleShape)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
private fun PlainKey(accent: Color, onClick: () -> Unit, content: @Composable () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val p by animateFloatAsState(if (pressed) 1f else 0f, spring(dampingRatio = 0.5f), label = "plainPress")
    Box(
        Modifier
            .size(76.dp)
            .graphicsLayer { val s = 1f - 0.1f * p; scaleX = s; scaleY = s }
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.12f * p.coerceIn(0f, 1f)))
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

/** Fingerprint key with a slow pulse ring, so it's clear she can tap it. */
@Composable
private fun FingerprintKey(accent: Color, onClick: () -> Unit) {
    val pulse = rememberInfiniteTransition(label = "fpPulse")
    val t by pulse.animateFloat(
        0f, 1f, infiniteRepeatable(tween(2200, easing = LinearEasing)), label = "fpT"
    )
    Box(
        Modifier
            .size(76.dp)
            .drawBehind {
                val r = size.minDimension / 2f * (0.7f + 0.45f * t)
                drawCircle(accent.copy(alpha = 0.45f * (1f - t)), radius = r, style = Stroke(width = 1.5.dp.toPx()))
            },
        contentAlignment = Alignment.Center
    ) {
        PlainKey(accent = accent, onClick = onClick) {
            Icon(Fingerprint, contentDescription = "Unlock with fingerprint", tint = accent, modifier = Modifier.size(32.dp))
        }
    }
}

/** Heart PIN dot: pops in with a bounce and a rose glow when a digit is entered. */
@Composable
private fun HeartDot(filled: Boolean, accent: Color) {
    val p by animateFloatAsState(
        if (filled) 1f else 0f,
        spring(dampingRatio = 0.38f, stiffness = Spring.StiffnessMedium),
        label = "heartFill"
    )
    Canvas(
        Modifier
            .size(20.dp)
            .graphicsLayer { val s = 0.85f + 0.15f * p; scaleX = s; scaleY = s }
    ) {
        val fill = p.coerceIn(0f, 1f)
        if (fill > 0.01f) {
            drawCircle(
                Brush.radialGradient(
                    listOf(accent.copy(alpha = 0.40f * fill), Color.Transparent),
                    center = center, radius = size.minDimension * 1.1f
                ),
                radius = size.minDimension * 1.1f
            )
        }
        val s = size.minDimension * 1.15f
        val path = heartPath(size.width / 2f, size.height / 2f + s * 0.12f, s)
        drawPath(path, color = Color.White.copy(alpha = 0.45f * (1f - fill)), style = Stroke(width = 1.6.dp.toPx()))
        drawPath(path, color = accent.copy(alpha = fill))
    }
}

private fun lerpColor(a: Color, b: Color, t: Float) = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = a.alpha + (b.alpha - a.alpha) * t,
)

/** Night sky: small stars that slowly twinkle at different speeds. */
@Composable
private fun TwinklingStars(modifier: Modifier = Modifier) {
    val stars = remember {
        val r = kotlin.random.Random(7)
        List(42) { floatArrayOf(r.nextFloat(), r.nextFloat() * 0.62f, 0.6f + r.nextFloat() * 1.4f, r.nextFloat()) }
    }
    val t = rememberInfiniteTransition(label = "stars")
    val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "starPhase")
    Canvas(modifier) {
        stars.forEach { (x, y, s, p) ->
            val tw = 0.5f + 0.5f * kotlin.math.sin(((phase + p) * 2f * Math.PI).toFloat())
            drawCircle(
                Color.White.copy(alpha = 0.25f + 0.6f * tw),
                radius = s.dp.toPx(),
                center = Offset(x * size.width, y * size.height)
            )
        }
    }
}

/** Crescent moon with a soft glow. */
@Composable
private fun Moon(color: Color, sky: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(44.dp)) {
        val r = size.minDimension / 2f
        drawCircle(
            Brush.radialGradient(listOf(color.copy(alpha = 0.35f), Color.Transparent), center = center, radius = r * 2f),
            radius = r * 2f
        )
        drawCircle(color, radius = r * 0.8f)
        drawCircle(sky, radius = r * 0.72f, center = Offset(center.x + r * 0.38f, center.y - r * 0.28f))
    }
}
