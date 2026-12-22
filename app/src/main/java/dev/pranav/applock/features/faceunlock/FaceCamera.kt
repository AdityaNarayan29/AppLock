package dev.pranav.applock.features.faceunlock

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Front camera for face unlock: frames go to a [FaceAnalyzer] on one background thread,
 * optionally with a live [PreviewView] (setup screen). Tied to [owner]'s lifecycle, so the
 * camera is released when the screen closes even if [shutdown] isn't called.
 */
class FaceCamera(private val context: Context, private val owner: LifecycleOwner) {

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    private var useCases: List<UseCase> = emptyList()
    private var analyzer: FaceAnalyzer? = null

    @Volatile
    private var stopped = false

    private val main = Handler(Looper.getMainLooper())
    private var watchdog: Runnable? = null

    /** Last problem the camera reported, even a temporary one (for the error message). */
    @Volatile
    private var cameraIssue: String? = null

    /**
     * Start sending front-camera frames to [faceAnalyzer]. [onError] runs on the main thread
     * with a short reason, at most once per start.
     */
    fun start(faceAnalyzer: FaceAnalyzer, previewView: PreviewView? = null, onError: (String) -> Unit) {
        analyzer = faceAnalyzer
        stopped = false
        cameraIssue = null
        var reported = false
        val fail: (String) -> Unit = { reason ->
            if (!reported && !stopped) {
                reported = true
                Log.e(TAG, "Face camera failed: $reason")
                onError(reason)
            }
        }
        try {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                try {
                    if (stopped || owner.lifecycle.currentState == Lifecycle.State.DESTROYED) return@addListener
                    val cameraProvider = try {
                        future.get()
                    } catch (t: Throwable) {
                        fail("camera service: ${t.brief()}")
                        return@addListener
                    }
                    provider = cameraProvider
                    val selector = CameraSelector.DEFAULT_FRONT_CAMERA
                    if (!cameraProvider.hasCamera(selector)) {
                        fail("no front camera found")
                        return@addListener
                    }

                    val analysis = ImageAnalysis.Builder()
                        .setResolutionSelector(
                            ResolutionSelector.Builder()
                                .setResolutionStrategy(
                                    ResolutionStrategy(
                                        Size(640, 480),
                                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                    )
                                )
                                .build()
                        )
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .build()
                    analysis.setAnalyzer(executor, faceAnalyzer)

                    var cases: List<UseCase> = listOf(analysis)
                    if (previewView != null) {
                        val preview = Preview.Builder().build()
                        preview.setSurfaceProvider(previewView.surfaceProvider)
                        cases = listOf(analysis, preview)
                    }
                    val camera = try {
                        cameraProvider.bindToLifecycle(owner, selector, *cases.toTypedArray())
                    } catch (e: IllegalArgumentException) {
                        if (cases.size == 1) throw e
                        // Some phones can't run the live preview and the face scan together: scan only
                        Log.w(TAG, "Preview + scan not supported, scanning without preview", e)
                        try {
                            cameraProvider.unbind(*cases.toTypedArray())
                        } catch (_: Throwable) {
                        }
                        cases = listOf(analysis)
                        cameraProvider.bindToLifecycle(owner, selector, analysis)
                    }
                    useCases = cases

                    camera.cameraInfo.cameraState.observe(owner) { state ->
                        val error = state.error ?: return@observe
                        val reason = "camera ${errorName(error.code)}"
                        cameraIssue = reason
                        if (error.type == CameraState.ErrorType.CRITICAL) fail(reason)
                    }

                    // Camera opened but no picture ever arrives
                    val check = Runnable {
                        if (!stopped && faceAnalyzer.frames == 0) {
                            fail(cameraIssue ?: "camera sent no picture (is Camera access switched off in quick settings?)")
                        }
                    }
                    watchdog = check
                    main.postDelayed(check, NO_PICTURE_MS)
                } catch (t: Throwable) {
                    Log.e(TAG, "Camera failed to start", t)
                    fail("camera: ${t.brief()}")
                }
            }, ContextCompat.getMainExecutor(context))
        } catch (t: Throwable) {
            Log.e(TAG, "Camera unavailable", t)
            fail("camera unavailable: ${t.brief()}")
        }
    }

    /** Stop the camera and free the face detector. Safe to call more than once. */
    fun shutdown() {
        stopped = true
        watchdog?.let { main.removeCallbacks(it) }
        watchdog = null
        try {
            useCases.filterIsInstance<ImageAnalysis>().forEach { it.clearAnalyzer() }
            if (useCases.isNotEmpty()) provider?.unbind(*useCases.toTypedArray())
        } catch (t: Throwable) {
            Log.w(TAG, "Camera stop failed", t)
        }
        useCases = emptyList()
        val a = analyzer
        analyzer = null
        try {
            // Close the detector after any frame still being processed
            executor.execute { a?.close() }
            executor.shutdown()
        } catch (_: Throwable) {
            a?.close()
        }
    }

    companion object {
        private const val TAG = "FaceCamera"

        private const val NO_PICTURE_MS = 8_000L

        private fun errorName(code: Int): String = when (code) {
            CameraState.ERROR_CAMERA_IN_USE -> "is in use by another app"
            CameraState.ERROR_MAX_CAMERAS_IN_USE -> "is busy (too many cameras open)"
            CameraState.ERROR_OTHER_RECOVERABLE_ERROR -> "had a temporary error"
            CameraState.ERROR_STREAM_CONFIG -> "couldn't set up the picture stream"
            CameraState.ERROR_CAMERA_DISABLED -> "is turned off for apps (privacy setting or device policy)"
            CameraState.ERROR_CAMERA_FATAL_ERROR -> "stopped with a fatal error"
            CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> "is blocked by Do Not Disturb"
            else -> "error code $code"
        }

        fun hasPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
    }
}
