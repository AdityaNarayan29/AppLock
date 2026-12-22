package dev.pranav.applock.features.faceunlock

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.util.Log
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceLandmark
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/**
 * On-device face matching with MobileFaceNet (assets/MobileFaceNet.tflite, MIT licence,
 * from github.com/syaringan357/Android-MobileFaceNet-MTCNN-FaceAntiSpoofing).
 *
 * A face is cropped and aligned to 112x112 using the eye positions, turned into a
 * 192-number "embedding", and compared with the saved ones by cosine similarity.
 * Nothing leaves the phone.
 */
object FaceEngine {
    private const val TAG = "FaceEngine"
    private const val MODEL = "MobileFaceNet.tflite"

    const val INPUT = 112
    const val EMBEDDING = 192

    /** Cosine similarity needed to count as the same person (MobileFaceNet's usual threshold). */
    const val MATCH_THRESHOLD = 0.6f

    // In a standard aligned 112x112 face the eyes are ~35 px apart, centred at (56, 51.6)
    private const val EYE_DISTANCE = 35.2f
    private const val EYE_Y = 51.6f

    /** Smallest usable face: eyes at least this many pixels apart in the camera frame. */
    private const val MIN_EYE_DISTANCE = 18f

    private val lock = Any()

    @Volatile
    private var interpreter: Interpreter? = null

    /** Why the face model last failed, shown on the setup screen. */
    @Volatile
    var lastError: String? = null
        private set

    /** Kept for the life of the process so each lock screen starts matching right away. */
    private fun interpreter(context: Context): Interpreter? {
        interpreter?.let { return it }
        synchronized(lock) {
            interpreter?.let { return it }
            return try {
                val bytes = context.applicationContext.assets.open(MODEL).use { it.readBytes() }
                val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
                buffer.put(bytes)
                buffer.rewind()
                val options = Interpreter.Options().setNumThreads(4)
                Interpreter(buffer, options).also { interpreter = it }
            } catch (t: Throwable) {
                Log.e(TAG, "Could not load the face model", t)
                lastError = "didn't load (${t.brief()})"
                null
            }
        }
    }

    /** Load the model ahead of time (e.g. while the camera starts). */
    fun warmUp(context: Context) {
        interpreter(context)
    }

    /**
     * Cut out [face] from [upright] (an upright camera frame), level the eyes and scale it to
     * 112x112. Returns null when the face is too small to match reliably.
     */
    fun alignedCrop(upright: Bitmap, face: Face): Bitmap? {
        return try {
            val m = Matrix()
            val left = face.getLandmark(FaceLandmark.LEFT_EYE)?.position
            val right = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position
            if (left != null && right != null) {
                // a = eye on the left of the image, b = eye on the right
                val a = if (left.x <= right.x) left else right
                val b = if (left.x <= right.x) right else left
                val dx = b.x - a.x
                val dy = b.y - a.y
                val distance = hypot(dx, dy)
                if (distance < MIN_EYE_DISTANCE) return null
                val angle = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
                val scale = EYE_DISTANCE / distance
                m.postTranslate(-(a.x + b.x) / 2f, -(a.y + b.y) / 2f)
                m.postRotate(-angle)
                m.postScale(scale, scale)
                m.postTranslate(INPUT / 2f, EYE_Y)
            } else {
                val box = face.boundingBox
                val side = max(box.width(), box.height()).toFloat()
                if (side < MIN_EYE_DISTANCE * 3f) return null
                val scale = INPUT / side
                m.postTranslate(-box.exactCenterX(), -box.exactCenterY())
                m.postScale(scale, scale)
                m.postTranslate(INPUT / 2f, INPUT / 2f)
            }
            val out = Bitmap.createBitmap(INPUT, INPUT, Bitmap.Config.ARGB_8888)
            Canvas(out).drawBitmap(upright, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            out
        } catch (t: Throwable) {
            Log.e(TAG, "Crop failed", t)
            null
        }
    }

    /**
     * Embedding for a 112x112 face crop (see [alignedCrop]), unit length. The face and its
     * mirror image are both run (the model takes two at once) and averaged, which makes
     * matching steadier. Returns null if the model can't run.
     */
    fun embed(context: Context, face: Bitmap): FloatArray? {
        val model = interpreter(context) ?: return null
        return try {
            val pixels = IntArray(INPUT * INPUT)
            face.getPixels(pixels, 0, INPUT, 0, 0, INPUT, INPUT)
            val input = ByteBuffer.allocateDirect(2 * INPUT * INPUT * 3 * 4).order(ByteOrder.nativeOrder())
            for (mirror in 0..1) {
                for (y in 0 until INPUT) {
                    for (x in 0 until INPUT) {
                        val px = pixels[y * INPUT + if (mirror == 0) x else INPUT - 1 - x]
                        input.putFloat((((px shr 16) and 0xFF) - 127.5f) / 128f)
                        input.putFloat((((px shr 8) and 0xFF) - 127.5f) / 128f)
                        input.putFloat(((px and 0xFF) - 127.5f) / 128f)
                    }
                }
            }
            input.rewind()
            val output = Array(2) { FloatArray(EMBEDDING) }
            synchronized(lock) { model.run(input, output) }
            val a = normalize(output[0])
            val b = normalize(output[1])
            normalize(FloatArray(EMBEDDING) { a[it] + b[it] })
        } catch (t: Throwable) {
            Log.e(TAG, "Face model failed", t)
            lastError = "failed to run (${t.brief()})"
            null
        }
    }

    /** Cosine similarity of two unit-length embeddings (1 = identical). */
    fun similarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return -1f
        var dot = 0f
        for (i in a.indices) dot += a[i] * b[i]
        return dot
    }

    /** Best similarity of [embedding] against any saved template. */
    fun bestMatch(templates: List<FloatArray>, embedding: FloatArray): Float =
        templates.maxOfOrNull { similarity(it, embedding) } ?: -1f

    private fun normalize(v: FloatArray): FloatArray {
        var sum = 0f
        for (x in v) sum += x * x
        val norm = sqrt(sum).coerceAtLeast(1e-10f)
        return FloatArray(v.size) { v[it] / norm }
    }
}

/** Short, readable error for the screen: root cause class and message. */
internal fun Throwable.brief(): String {
    var t: Throwable = this
    while (true) {
        val c = t.cause ?: break
        if (c === t) break
        if (t is java.util.concurrent.ExecutionException || t.message.isNullOrBlank()) t = c else break
    }
    val name = t.javaClass.simpleName.ifBlank { t.javaClass.name }
    return "$name: ${t.message.orEmpty()}".trim().trimEnd(':').take(180)
}
