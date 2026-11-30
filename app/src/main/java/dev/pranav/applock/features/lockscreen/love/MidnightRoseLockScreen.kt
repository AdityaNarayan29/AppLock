package dev.pranav.applock.features.lockscreen.love

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Night = Color(0xFF120E16)
private var lastAutoBiometric = 0L
private val Muted = Color(0xFFA898A2)
private val Soft = Color(0xFFCFC3CA)

/**
 * "Midnight Rose" PIN lock screen: dark background with a soft rose glow, floating hearts,
 * the love note from love-notes.json, heart PIN indicators and round glass keys.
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
) {
    // Fingerprint first: open the prompt right away (at most once every few seconds,
    // so cancelling it to use the PIN doesn't immediately reopen it)
    LaunchedEffect(Unit) {
        val now = System.currentTimeMillis()
        if (autoBiometric && showBiometricButton && now - lastAutoBiometric > 5000) {
            lastAutoBiometric = now
            delay(250)
            onBiometricAuth()
        }
    }

    val config = rememberLoveConfig()
    val accent = config.color
    val message = remember(config) { config.pickMessage() }
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val shake = remember { Animatable(0f) }

    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }

    val icon = remember(packageName) {
        packageName?.let {
            runCatching { context.packageManager.getApplicationIcon(it).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        }
    }

    fun wrongPin() {
        error = true
        pin = ""
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        scope.launch {
            for (x in listOf(18f, -14f, 10f, -6f, 0f)) shake.animateTo(x, tween(45))
        }
    }

    fun press(digit: String) {
        if (pin.length >= 16) return
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        error = false
        pin += digit
        if (autoUnlock && pin.length >= 4) onPinAttempt(pin)
    }

    fun submit() {
        if (pin.length >= 4 && !onPinAttempt(pin)) wrongPin()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Night)
    ) {
        // Rose glow
        Box(
            Modifier
                .size(560.dp)
                .offset(x = (-90).dp, y = (-240).dp)
                .background(Brush.radialGradient(listOf(accent.copy(alpha = 0.30f), Color.Transparent)))
        )
        if (config.hearts) {
            FloatingHearts(color = accent, modifier = Modifier.fillMaxSize(), count = 10)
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
            // "Continue to <app>" chip
            if (!appName.isNullOrBlank()) Row(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(999.dp))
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
            Spacer(Modifier.height(12.dp))
            Text(
                text = if (error) "Wrong PIN, try again" else "ENTER YOUR PIN",
                color = if (error) accent else Muted,
                fontSize = 13.sp,
                letterSpacing = 1.sp
            )

            Spacer(Modifier.height(28.dp))
            Row(
                Modifier.graphicsLayer { translationX = shake.value },
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                repeat(maxOf(4, pin.length)) { i -> HeartDot(filled = i < pin.length, accent = accent) }
            }

            if (!autoUnlock && pin.length >= 4) {
                Spacer(Modifier.height(22.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(accent)
                        .clickable(role = Role.Button, onClick = { submit() })
                        .padding(horizontal = 28.dp, vertical = 12.dp)
                ) {
                    Text("Unlock", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                }
            }

            Spacer(Modifier.weight(1f))

            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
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
                                    PlainKey(onClick = onBiometricAuth) {
                                        Icon(Fingerprint, contentDescription = "Unlock with fingerprint", tint = accent, modifier = Modifier.size(32.dp))
                                    }
                                } else {
                                    Spacer(Modifier.size(76.dp))
                                }

                                "del" -> PlainKey(onClick = {
                                    if (pin.isNotEmpty()) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        pin = pin.dropLast(1)
                                    }
                                }) {
                                    Icon(Backspace, contentDescription = "Delete", tint = Soft, modifier = Modifier.size(28.dp))
                                }

                                else -> GlassKey(onClick = { press(key) }) {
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

@Composable
private fun GlassKey(onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier
            .size(76.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.05f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
private fun PlainKey(onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier
            .size(76.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
private fun HeartDot(filled: Boolean, accent: Color) {
    Canvas(Modifier.size(20.dp)) {
        val s = size.minDimension * 1.15f
        val path = heartPath(size.width / 2f, size.height / 2f + s * 0.12f, s)
        if (filled) {
            drawPath(path, color = accent)
        } else {
            drawPath(path, color = Color.White.copy(alpha = 0.45f), style = Stroke(width = 1.6.dp.toPx()))
        }
    }
}
