package org.lpss.mobile.plate

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 畫面上的一塊車牌（像素座標）。 */
data class PlateBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top

    /** 估計字高：車牌高度約 60% 是字（與感知層 CHAR_HEIGHT_RATIO 一致）。 */
    val charHeight get() = height * 0.6f

    /**
     * 值不值得讀字：形狀像車牌、字夠大，而且沒有貼到畫面邊緣（貼邊多半只拍到一半，
     * 會讀成少一兩個字但格式仍正確的車牌，例如 ABC-1234 → BC-1234）。
     */
    fun isReadable(frameWidth: Int, frameHeight: Int): Boolean =
        width > 0 && height > 0 &&
            width.toFloat() / height in MIN_ASPECT..MAX_ASPECT &&
            charHeight >= MIN_CHAR_HEIGHT &&
            left > EDGE && top > EDGE && right < frameWidth - EDGE && bottom < frameHeight - EDGE

    fun iou(o: PlateBox): Float {
        val w = min(right, o.right) - max(left, o.left)
        val h = min(bottom, o.bottom) - max(top, o.top)
        if (w <= 0 || h <= 0) return 0f
        val inter = w.toFloat() * h
        return inter / (width.toFloat() * height + o.width.toFloat() * o.height - inter)
    }

    private companion object {
        const val MIN_ASPECT = 1.15f
        /** 比感知層的 2.8 寬：手機近拍傾斜時外框較扁長 */
        const val MAX_ASPECT = 4f
        /** 與業務層的字高門檻一致 */
        const val MIN_CHAR_HEIGHT = 25f
        const val EDGE = 3
    }
}

/** 等比縮放置中補邊到正方形輸入，並把模型輸出還原成原圖座標。 */
class Letterbox(private val width: Int, private val height: Int, size: Int) {
    val scale = min(size.toFloat() / width, size.toFloat() / height)
    val scaledWidth = (width * scale).roundToInt()
    val scaledHeight = (height * scale).roundToInt()
    val padX = (size - scaledWidth) / 2
    val padY = (size - scaledHeight) / 2

    /** [output]：每 6 個數字一列（左、上、右、下、信心、類別），模型已去除重複框。 */
    fun parse(output: FloatArray, minConfidence: Float): List<PlateBox> =
        (output.indices step 6).filter { output[it + 4] >= minConfidence }.map { i ->
            fun x(v: Float) = ((v - padX) / scale).roundToInt().coerceIn(0, width)
            fun y(v: Float) = ((v - padY) / scale).roundToInt().coerceIn(0, height)
            PlateBox(x(output[i]), y(output[i + 1]), x(output[i + 2]), y(output[i + 3]))
        }
}

/**
 * 找車牌：感知層的 `plate-tlprr-v7`（ultralytics 訓練，AGPL-3.0）轉成 ONNX。
 * 只能在同一條執行緒上使用（重複利用緩衝區）。
 */
class PlateDetector(private val env: OrtEnvironment, private val session: OrtSession) : AutoCloseable {

    private val input = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(input)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pixels = IntArray(SIZE * SIZE)
    private val tensor = FloatArray(3 * SIZE * SIZE)

    fun detect(frame: Bitmap): List<PlateBox> {
        val lb = Letterbox(frame.width, frame.height, SIZE)
        canvas.drawColor(Color.rgb(114, 114, 114)) // ultralytics 訓練時的補邊顏色
        canvas.drawBitmap(
            frame, null,
            Rect(lb.padX, lb.padY, lb.padX + lb.scaledWidth, lb.padY + lb.scaledHeight), paint,
        )
        input.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        toChw(pixels, tensor) { it / 255f }
        OnnxTensor.createTensor(env, FloatBuffer.wrap(tensor), longArrayOf(1, 3, SIZE.toLong(), SIZE.toLong())).use { t ->
            session.run(mapOf(session.inputNames.first() to t)).use { r ->
                val out = (r[0] as OnnxTensor).floatBuffer
                return lb.parse(FloatArray(out.remaining()).also(out::get), MIN_CONFIDENCE)
            }
        }
    }

    override fun close() = session.close()

    private companion object {
        /** 訓練尺寸；手機影片實測 416 比 640、960 準 */
        const val SIZE = 416
        const val MIN_CONFIDENCE = 0.25f
    }
}

/** ARGB 像素轉成模型要的 RGB 平面排列。 */
internal inline fun toChw(pixels: IntArray, out: FloatArray, normalise: (Int) -> Float) {
    val n = pixels.size
    for (i in 0 until n) {
        val p = pixels[i]
        out[i] = normalise((p shr 16) and 0xFF)
        out[n + i] = normalise((p shr 8) and 0xFF)
        out[2 * n + i] = normalise(p and 0xFF)
    }
}
