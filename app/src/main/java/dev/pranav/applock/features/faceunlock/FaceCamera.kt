package dev.pranav.applock.features.faceunlock

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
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

    /** Start sending front-camera frames to [faceAnalyzer]. [onError] runs on the main thread. */
    fun start(faceAnalyzer: FaceAnalyzer, previewView: PreviewView? = null, onError: () -> Unit) {
        analyzer = faceAnalyzer
        stopped = false
        try {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                try {
                    if (stopped || owner.lifecycle.currentState == Lifecycle.State.DESTROYED) return@addListener
                    val cameraProvider = future.get()
                    provider = cameraProvider
                    val selector = CameraSelector.DEFAULT_FRONT_CAMERA
                    if (!cameraProvider.hasCamera(selector)) {
                        onError()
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

                    val cases = mutableListOf<UseCase>(analysis)
                    if (previewView != null) {
                        val preview = Preview.Builder().build()
                        preview.setSurfaceProvider(previewView.surfaceProvider)
                        cases.add(preview)
                    }
                    useCases = cases
                    cameraProvider.bindToLifecycle(owner, selector, *cases.toTypedArray())
                } catch (t: Throwable) {
                    Log.e(TAG, "Camera failed to start", t)
                    onError()
                }
            }, ContextCompat.getMainExecutor(context))
        } catch (t: Throwable) {
            Log.e(TAG, "Camera unavailable", t)
            onError()
        }
    }

    /** Stop the camera and free the face detector. Safe to call more than once. */
    fun shutdown() {
        stopped = true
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

        fun hasPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
    }
}
