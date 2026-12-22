package dev.pranav.applock.features.faceunlock

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.pranav.applock.core.utils.appLockRepository
import dev.pranav.applock.ui.theme.AppAccent
import dev.pranav.applock.ui.theme.AppLockTheme

/**
 * Face unlock setup: shows the front camera in a circle and saves a few looks at her face
 * (slightly different angles). Turns face unlock on when done.
 */
class FaceEnrollActivity : ComponentActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var camera: FaceCamera? = null
    private var analyzer: FaceAnalyzer? = null
    private lateinit var previewView: PreviewView

    private val samples = mutableListOf<FloatArray>()
    private var attempts = 0

    private var captured by mutableIntStateOf(0)
    private var status by mutableStateOf("Getting the camera ready…")
    private var hasPermission by mutableStateOf(false)
    private var askedPermission by mutableStateOf(false)
    private var done by mutableStateOf(false)
    private var failed by mutableStateOf(false)
    private var detail by mutableStateOf<String?>(null)

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            askedPermission = true
            hasPermission = granted
            if (granted) startCamera()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        previewView = PreviewView(this).apply {
            // TextureView so the round clip works
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        hasPermission = FaceCamera.hasPermission(this)

        setContent {
            AppLockTheme {
                EnrollScreen()
            }
        }

        if (hasPermission) startCamera() else permissionLauncher.launch(Manifest.permission.CAMERA)
        // Load the face model while the camera starts
        Thread { FaceEngine.warmUp(applicationContext) }.start()
    }

    private fun startCamera() {
        if (camera != null || done) return
        failed = false
        detail = null
        status = "Look at the screen"
        try {
            val faceAnalyzer = FaceAnalyzer(
                context = this,
                mode = FaceAnalyzer.Mode.ENROLL,
                templates = emptyList(),
                requireBlink = false,
                onStatus = { s -> handler.post { onStatus(s) } },
                onSample = { e -> handler.post { onSample(e) } }
            )
            analyzer = faceAnalyzer
            camera = FaceCamera(this, this).also { cam ->
                cam.start(faceAnalyzer, previewView) { reason -> handler.post { onCameraFailed(reason) } }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Setup camera failed", t)
            onCameraFailed("setup: ${t.brief()}")
        }
    }

    private fun onStatus(s: FaceStatus) {
        if (done) return
        status = when (s) {
            FaceStatus.SEARCHING -> "Look at the screen"
            FaceStatus.LOOK_AT_SCREEN -> "Face the screen straight on"
            FaceStatus.MOVE_CLOSER -> "Come a little closer"
            FaceStatus.CAPTURED -> if (captured < TARGET - 1) "Slowly move your head a little" else "Almost there…"
            FaceStatus.FAILED -> {
                onCameraFailed(analyzer?.lastError ?: "the face scan stopped")
                return
            }
            else -> status
        }
    }

    private fun onSample(embedding: FloatArray) {
        if (done) return
        attempts++
        samples.add(embedding)
        if (samples.size >= TARGET) {
            // Drop a look that doesn't agree with the others (someone else, blur…)
            val scores = samples.map { s ->
                samples.filter { it !== s }.map { FaceEngine.similarity(it, s) }.average()
            }
            val worst = scores.indices.minByOrNull { scores[it] } ?: 0
            if (scores[worst] < CONSISTENCY && attempts < MAX_ATTEMPTS) {
                samples.removeAt(worst)
            } else {
                finishEnrollment()
                return
            }
        }
        captured = samples.size
    }

    private fun finishEnrollment() {
        done = true
        captured = TARGET
        status = "All set! Your face unlocks your apps now"
        camera?.shutdown()
        camera = null
        try {
            val repo = applicationContext.appLockRepository()
            repo.setFaceTemplates(samples.toList())
            repo.setFaceUnlockEnabled(true)
            setResult(RESULT_OK)
        } catch (t: Throwable) {
            Log.e(TAG, "Saving face failed", t)
            status = "Couldn't save your face. Please try again"
            done = false
            failed = true
            return
        }
        handler.postDelayed({ finish() }, 1500)
    }

    private fun onCameraFailed(reason: String?) {
        camera?.shutdown()
        camera = null
        analyzer = null
        if (done) return
        Log.e(TAG, "Face setup stopped: $reason")
        failed = true
        detail = reason
        status = "Face unlock couldn't start. Tap to try again"
    }

    private fun retry() {
        samples.clear()
        attempts = 0
        captured = 0
        startCamera()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        camera?.shutdown()
        camera = null
        super.onDestroy()
    }

    @androidx.compose.runtime.Composable
    private fun EnrollScreen() {
        val accent = AppAccent.accent(this)
        val background = AppAccent.background(this)
        val progress by animateFloatAsState(captured / TARGET.toFloat(), tween(400), label = "progress")

        Box(
            Modifier
                .fillMaxSize()
                .background(background)
        ) {
            Box(
                Modifier
                    .size(520.dp)
                    .align(Alignment.TopCenter)
                    .padding(top = 0.dp)
                    .background(Brush.radialGradient(listOf(accent.copy(alpha = 0.22f), Color.Transparent)))
            )
            IconButton(
                onClick = { finish() },
                modifier = Modifier
                    .systemBarsPadding()
                    .padding(8.dp)
            ) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = Color(0xFFCFC3CA))
            }

            Column(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .padding(start = 32.dp, end = 32.dp, top = 64.dp, bottom = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "Face unlock",
                    color = Color.White,
                    fontFamily = FontFamily.Serif,
                    fontStyle = FontStyle.Italic,
                    fontSize = 34.sp
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "Hold the phone like you normally do and look at the screen.",
                    color = Color(0xFFCFC3CA),
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(40.dp))

                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(292.dp)) {
                    if (hasPermission) {
                        AndroidView(
                            factory = { previewView },
                            modifier = Modifier
                                .size(260.dp)
                                .clip(CircleShape)
                        )
                    } else {
                        Box(
                            Modifier
                                .size(260.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.05f))
                        )
                    }
                    // Progress ring
                    Canvas(Modifier.size(292.dp)) {
                        val stroke = 6.dp.toPx()
                        val inset = stroke / 2f
                        val arcSize = Size(size.width - stroke, size.height - stroke)
                        drawArc(
                            color = Color.White.copy(alpha = 0.10f),
                            startAngle = 0f, sweepAngle = 360f, useCenter = false,
                            topLeft = Offset(inset, inset), size = arcSize,
                            style = Stroke(stroke)
                        )
                        drawArc(
                            color = accent,
                            startAngle = -90f, sweepAngle = 360f * progress, useCenter = false,
                            topLeft = Offset(inset, inset), size = arcSize,
                            style = Stroke(stroke, cap = StrokeCap.Round)
                        )
                    }
                }

                Spacer(Modifier.height(32.dp))
                val message = when {
                    !hasPermission && askedPermission -> "App Lock needs the camera to see your face. Tap to allow it"
                    !hasPermission -> "Allow the camera to set up face unlock"
                    else -> status
                }
                val tappable = (!hasPermission && askedPermission) || failed
                Text(
                    message,
                    color = if (done) accent else Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .then(
                            if (tappable) Modifier
                                .border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                                .clickable {
                                    if (!hasPermission) openAppSettings() else retry()
                                }
                            else Modifier
                        )
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                )
                val why = detail
                if (failed && why != null) {
                    Spacer(Modifier.height(12.dp))
                    SelectionContainer {
                        Text(
                            "Reason: $why",
                            color = Color(0xFFA898A2),
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Good light helps. Take off sunglasses.",
                        color = Color(0xFFA898A2),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        "Your face is saved only on this phone. Your PIN always works too.",
                        color = Color(0xFFA898A2),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    private fun openAppSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            )
        } catch (_: Throwable) {
        }
    }

    override fun onResume() {
        super.onResume()
        // Came back from system settings with the camera now allowed
        if (!hasPermission && FaceCamera.hasPermission(this)) {
            hasPermission = true
            startCamera()
        }
    }

    companion object {
        private const val TAG = "FaceEnroll"
        private const val TARGET = 5
        private const val MAX_ATTEMPTS = 12
        private const val CONSISTENCY = 0.5
    }
}
