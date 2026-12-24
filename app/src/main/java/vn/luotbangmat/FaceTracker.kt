package vn.luotbangmat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import kotlin.math.hypot

/** Đổi khung hình camera thành FaceSample. Chỉ chạy trên một luồng. Ảnh không được lưu. */
class FaceTracker(
    private val context: Context,
    private val frameGapMs: () -> Long,
    private val onSample: (FaceSample?) -> Unit,
    private val onError: (Throwable) -> Unit,
) : ImageAnalysis.Analyzer {
    private var landmarker: FaceLandmarker? = null
    private var lastMs = 0L
    private var failed = false

    override fun analyze(image: ImageProxy) {
        try {
            val now = SystemClock.uptimeMillis()
            if (failed || now - lastMs < frameGapMs()) return
            lastMs = now
            val raw = image.toBitmap()
            val m = Matrix().apply { postRotate(image.imageInfo.rotationDegrees.toFloat()) }
            val bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
            onSample(detect(bmp, now))
        } catch (e: Throwable) {
            failed = true
            onError(e)
        } finally {
            image.close()
        }
    }

    private fun detect(bmp: Bitmap, now: Long): FaceSample? {
        val lm = landmarker ?: create().also { landmarker = it }
        val r = lm.detectForVideo(BitmapImageBuilder(bmp).build(), now)
        val pts = r.faceLandmarks().firstOrNull() ?: return null
        val shapes = r.faceBlendshapes().orElse(null)?.firstOrNull() ?: return null
        val b = shapes.associate { it.categoryName() to it.score() }
        fun s(name: String) = b[name] ?: 0f
        fun avg(name: String) = (s(name + "Left") + s(name + "Right")) / 2f

        // 33 và 263: đuôi mắt; 1: chóp mũi. Chia cho khoảng cách hai mắt để không phụ thuộc xa gần.
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        val a = pts[33]; val c = pts[263]; val nose = pts[1]
        val eye = hypot((a.x() - c.x()) * w, (a.y() - c.y()) * h).coerceAtLeast(1f)
        return FaceSample(
            tMs = now,
            vertical = avg("eyeLookUp") - avg("eyeLookDown"),
            blink = minOf(s("eyeBlinkLeft"), s("eyeBlinkRight")),
            brow = maxOf(s("browInnerUp"), avg("browOuterUp")),
            jaw = s("jawOpen"),
            pucker = s("mouthPucker"),
            yaw = (nose.x() - (a.x() + c.x()) / 2f) * w / eye,
            pitch = (nose.y() - (a.y() + c.y()) / 2f) * h / eye,
        )
    }

    private fun create(): FaceLandmarker {
        val base = BaseOptions.builder().setModelAssetPath("face_landmarker.task").build()
        val options = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.VIDEO)
            .setNumFaces(1)
            .setOutputFaceBlendshapes(true)
            .build()
        return FaceLandmarker.createFromOptions(context, options)
    }

    fun close() {
        failed = true
        landmarker?.close()
        landmarker = null
    }
}
