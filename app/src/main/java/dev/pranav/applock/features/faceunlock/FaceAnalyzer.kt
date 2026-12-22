package dev.pranav.applock.features.faceunlock

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.abs

/** What the face scan is doing right now (shown on the lock screen / setup screen). */
enum class FaceStatus {
    SEARCHING,
    LOOK_AT_SCREEN,
    MOVE_CLOSER,
    BLINK,
    NOT_RECOGNISED,
    CAPTURED,
    MATCH,
    FAILED,
}

/**
 * Runs on every camera frame (on CameraX's analysis thread): finds the face with ML Kit and,
 * in [Mode.UNLOCK], compares it with the saved face; in [Mode.ENROLL], hands out samples.
 *
 * Unlock rule: the same tracked face must match at least twice and, when [requireBlink] is on,
 * blink (eyes open → closed → open) and match again after the blink. A photo can't blink.
 */
class FaceAnalyzer(
    context: Context,
    private val mode: Mode,
    private val templates: List<FloatArray>,
    private val requireBlink: Boolean,
    private val onStatus: (FaceStatus) -> Unit,
    private val onSample: ((FloatArray) -> Unit)? = null,
) : ImageAnalysis.Analyzer {

    enum class Mode { UNLOCK, ENROLL }

    private val appContext = context.applicationContext

    private val detector: FaceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.2f)
            .enableTracking()
            .build()
    )

    @Volatile
    private var closed = false

    @Volatile
    private var finished = false

    private var lastStatus: FaceStatus? = null
    private var errors = 0
    private var timeouts = 0

    /** Frames received from the camera so far (0 = the camera never sent a picture). */
    @Volatile
    var frames = 0
        private set

    /** Why the scan stopped, when it ends with [FaceStatus.FAILED]. */
    @Volatile
    var lastError: String? = null
        private set

    // Current tracked face (unlock)
    private var trackId: Int? = null
    private var matches = 0
    private var misses = 0
    private var sawOpen = false
    private var sawClosed = false
    private var blinked = false
    private var matchedAfterBlink = false

    // Enrolment pacing
    private var lastSampleAt = 0L

    override fun analyze(image: ImageProxy) {
        try {
            if (closed || finished) return
            frames++
            val upright = try {
                image.toUprightBitmap()
            } catch (t: Throwable) {
                throw IllegalStateException("camera picture: ${t.brief()}", t)
            }
            val faces = try {
                Tasks.await(
                    detector.process(InputImage.fromBitmap(upright, 0)),
                    DETECT_TIMEOUT_S, TimeUnit.SECONDS
                )
            } catch (e: TimeoutException) {
                // The detector loads its models on first use; a slow frame isn't a failure
                if (++timeouts >= MAX_TIMEOUTS) {
                    lastError = "face detector too slow"
                    finish(FaceStatus.FAILED)
                }
                return
            } catch (t: Throwable) {
                throw IllegalStateException("face detector: ${t.brief()}", t)
            }
            timeouts = 0
            when (mode) {
                Mode.UNLOCK -> unlockFrame(upright, faces)
                Mode.ENROLL -> enrollFrame(upright, faces)
            }
            errors = 0
        } catch (t: Throwable) {
            Log.w(TAG, "Frame failed", t)
            lastError = t.message?.takeIf { it.isNotBlank() } ?: t.brief()
            if (++errors >= MAX_ERRORS) finish(FaceStatus.FAILED)
        } finally {
            try {
                image.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun unlockFrame(upright: Bitmap, faces: List<Face>) {
        val face = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
        if (face == null) {
            resetTrack(null)
            emit(FaceStatus.SEARCHING)
            return
        }
        if (face.trackingId != trackId) resetTrack(face.trackingId)

        if (abs(face.headEulerAngleY) > MAX_YAW || abs(face.headEulerAngleX) > MAX_PITCH) {
            emit(FaceStatus.LOOK_AT_SCREEN)
            return
        }

        // Blink: eyes open -> closed -> open on this same face
        val eyes = eyesOpen(face)
        if (eyes != null) {
            if (eyes > EYES_OPEN) {
                if (sawClosed) blinked = true else sawOpen = true
            } else if (eyes < EYES_CLOSED && sawOpen) {
                sawClosed = true
            }
        }
        // Closed (or half-closed) eyes change the face a lot: only compare open-eyed frames
        if (eyes != null && eyes <= EYES_OPEN) {
            if (matches > 0) emit(if (requireBlink && !blinked) FaceStatus.BLINK else FaceStatus.SEARCHING)
            return
        }

        val crop = FaceEngine.alignedCrop(upright, face)
        if (crop == null) {
            emit(FaceStatus.MOVE_CLOSER)
            return
        }
        val embedding = FaceEngine.embed(appContext, crop)
        if (embedding == null) {
            lastError = "face model ${FaceEngine.lastError ?: "unavailable"}"
            finish(FaceStatus.FAILED)
            return
        }
        val score = FaceEngine.bestMatch(templates, embedding)
        Log.d(TAG, "match score $score (matches=$matches, blinked=$blinked)")

        if (score >= FaceEngine.MATCH_THRESHOLD) {
            matches++
            misses = 0
            if (blinked) matchedAfterBlink = true
        } else {
            misses++
            // Lost it (someone else, or a bad frame): start counting again
            if (misses >= 2) {
                matches = 0
                matchedAfterBlink = false
            }
        }

        val recognised = matches >= MIN_MATCHES
        when {
            recognised && (!requireBlink || matchedAfterBlink) -> finish(FaceStatus.MATCH)
            recognised -> emit(FaceStatus.BLINK)
            misses >= NOT_RECOGNISED_AFTER -> emit(FaceStatus.NOT_RECOGNISED)
            else -> if (lastStatus != FaceStatus.NOT_RECOGNISED) emit(FaceStatus.SEARCHING)
        }
    }

    private fun enrollFrame(upright: Bitmap, faces: List<Face>) {
        val face = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
        if (face == null) {
            emit(FaceStatus.SEARCHING)
            return
        }
        if (abs(face.headEulerAngleY) > ENROLL_MAX_YAW || abs(face.headEulerAngleX) > ENROLL_MAX_PITCH) {
            emit(FaceStatus.LOOK_AT_SCREEN)
            return
        }
        val eyes = eyesOpen(face)
        if (eyes != null && eyes < EYES_OPEN) return
        val now = System.currentTimeMillis()
        if (now - lastSampleAt < SAMPLE_GAP_MS) return
        val crop = FaceEngine.alignedCrop(upright, face)
        if (crop == null) {
            emit(FaceStatus.MOVE_CLOSER)
            return
        }
        val embedding = FaceEngine.embed(appContext, crop)
        if (embedding == null) {
            lastError = "face model ${FaceEngine.lastError ?: "unavailable"}"
            finish(FaceStatus.FAILED)
            return
        }
        lastSampleAt = now
        onSample?.invoke(embedding)
        lastStatus = FaceStatus.CAPTURED
        onStatus(FaceStatus.CAPTURED)
    }

    private fun eyesOpen(face: Face): Float? {
        val l = face.leftEyeOpenProbability ?: return null
        val r = face.rightEyeOpenProbability ?: return null
        return (l + r) / 2f
    }

    private fun resetTrack(id: Int?) {
        trackId = id
        matches = 0
        misses = 0
        sawOpen = false
        sawClosed = false
        blinked = false
        matchedAfterBlink = false
    }

    private fun emit(status: FaceStatus) {
        if (status == lastStatus || finished) return
        lastStatus = status
        onStatus(status)
    }

    private fun finish(status: FaceStatus) {
        if (finished) return
        finished = true
        lastStatus = status
        onStatus(status)
    }

    /** Stop and free the face detector. Call from the analysis thread or after it has stopped. */
    fun close() {
        closed = true
        try {
            detector.close()
        } catch (_: Throwable) {
        }
    }

    private fun ImageProxy.toUprightBitmap(): Bitmap {
        val bitmap = toBitmap()
        val rotation = imageInfo.rotationDegrees
        if (rotation == 0) return bitmap
        val m = Matrix().apply { postRotate(rotation.toFloat()) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
    }

    companion object {
        private const val TAG = "FaceAnalyzer"
        private const val MAX_ERRORS = 12
        private const val MAX_TIMEOUTS = 6
        private const val DETECT_TIMEOUT_S = 5L

        private const val MAX_YAW = 25f
        private const val MAX_PITCH = 20f
        private const val ENROLL_MAX_YAW = 20f
        private const val ENROLL_MAX_PITCH = 15f

        private const val EYES_OPEN = 0.6f
        private const val EYES_CLOSED = 0.3f

        private const val MIN_MATCHES = 2
        private const val NOT_RECOGNISED_AFTER = 6
        private const val SAMPLE_GAP_MS = 350L
    }
}
