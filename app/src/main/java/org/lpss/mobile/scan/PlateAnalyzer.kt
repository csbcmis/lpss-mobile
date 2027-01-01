package org.lpss.mobile.scan

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import org.lpss.mobile.TAG
import org.lpss.mobile.plate.CtcDecoder
import org.lpss.mobile.plate.PlateBox
import org.lpss.mobile.plate.PlateDetector
import org.lpss.mobile.plate.PlateFormat
import org.lpss.mobile.plate.PlateOcr
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** 一幀裡讀過字的一塊車牌。 */
class PlateReading(
    val box: PlateBox,
    /** 正規化後的讀值（可能不符合車牌格式） */
    val text: String,
    val confidence: Float,
    val crop: Bitmap,
) {
    /** 符合車牌格式的讀值，不符合為 null */
    val plate: String? get() = text.takeIf(PlateFormat::isKnownFormat)
}

/** 一幀的辨識結果與耗時。 */
class FrameResult(
    val wallMillis: Long,
    /** `SystemClock.elapsedRealtime`，給投票算間隔（不受改系統時間影響） */
    val elapsedMillis: Long,
    /** 辨識畫面（轉正後）的寬高 */
    val width: Int,
    val height: Int,
    /** 取得畫面：即時分析是 YUV 轉 Bitmap＋裁可見範圍＋轉正；影片重播是解碼一幀 */
    val convertMs: Long,
    /** 找車牌 */
    val detectMs: Long,
    /** 讀字（這一幀所有車牌合計） */
    val ocrMs: Long,
    val totalMs: Long,
    /** 找到的車牌數，含太小、貼邊而沒讀字的 */
    val detected: Int,
    /** 讀過字的車牌，大的在前 */
    val readings: List<PlateReading>,
)

/**
 * 把預覽畫面上看得到的整個範圍拿來辨識，做法與感知層相同：**先找車牌、再逐塊讀字**
 * （2026-12-29 起取代 ML Kit；同一批手機影片單張讀對率 43% → 97%）。
 *
 * 預覽與分析綁同一個 ViewPort，分析影像的 cropRect 就是畫面上看得到的範圍。
 *
 * @param onFrame 在分析執行緒上呼叫
 * @param onLoadFailed 模型載入失敗，只呼叫一次，之後不再重試
 */
class PlateAnalyzer(
    private val context: Context,
    private val onFrame: (FrameResult, image: Bitmap) -> Unit,
    private val onLoadFailed: () -> Unit,
) : ImageAnalysis.Analyzer {

    private class Models(val detector: PlateDetector, val ocr: PlateOcr)

    /** 第一幀才載入：約 50 MB，不能在主執行緒做 */
    private var models: Models? = null
    private var loadError: Exception? = null

    private fun models(): Models {
        models?.let { return it }
        loadError?.let { throw IllegalStateException("辨識模型載入失敗", it) }
        try {
            return loadModels()
        } catch (e: Exception) {
            Log.e(TAG, "辨識模型載入失敗", e)
            loadError = e
            onLoadFailed()
            throw e
        }
    }

    private fun loadModels(): Models {
        val t0 = SystemClock.elapsedRealtime()
        val env = OrtEnvironment.getEnvironment()
        fun session(name: String) = OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(THREADS)
            env.createSession(mapAsset("models/$name"), options)
        }
        val keys = context.assets.open("models/$OCR_KEYS").bufferedReader().use { it.readLines() }
        val detector = PlateDetector(env, session(DETECTOR_MODEL))
        val ocr = try {
            PlateOcr(env, session(OCR_MODEL), CtcDecoder(keys))
        } catch (e: Exception) {
            detector.close()
            throw e
        }
        Log.i(TAG, "模型載入完成：$DETECTOR_MODEL、$OCR_MODEL，${SystemClock.elapsedRealtime() - t0} ms")
        return Models(detector, ocr).also { models = it }
    }

    /**
     * 直接對應 APK 內的檔案，不佔 App 的記憶體配額。讀成 ByteArray 要同時放兩份（約 76 MB），
     * 和登入後載入的車證資料撞在一起會記憶體不足閃退（2026-12-29 實際發生）。
     * 檔案在 APK 內不可壓縮，見 build.gradle.kts 的 noCompress。
     */
    private fun mapAsset(path: String): ByteBuffer = context.assets.openFd(path).use { fd ->
        fd.createInputStream().use { it.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length) }
    }

    override fun analyze(image: ImageProxy) {
        if (loadError != null) {
            image.close()
            return
        }
        try {
            models() // 載入時間不算進第一幀的耗時
            val wall = System.currentTimeMillis()
            val elapsed = SystemClock.elapsedRealtime()
            val t0 = System.nanoTime()
            val visible = cropVisible(image)
            onFrame(recognize(visible, wall, elapsed, t0, System.nanoTime()), visible)
        } catch (e: Exception) {
            Log.e(TAG, "分析一幀失敗", e)
        } finally {
            image.close()
        }
    }

    /**
     * 辨識一張已轉正的畫面。即時分析與影片重播共用，要在同一條執行緒上呼叫。
     *
     * @param startNanos 開始取得這張畫面的時間（`System.nanoTime`）
     * @param convertedNanos 畫面取得、轉正完成的時間；與 [startNanos] 的差記成「轉圖」耗時
     */
    fun recognize(
        frame: Bitmap,
        wallMillis: Long,
        elapsedMillis: Long,
        startNanos: Long,
        convertedNanos: Long,
    ): FrameResult {
        val m = models()
        val boxes = m.detector.detect(frame)
        val detectedNanos = System.nanoTime()
        val readings = boxes.filter { it.isReadable(frame.width, frame.height) }
            .sortedByDescending { it.height }
            .map { box ->
                val crop = Bitmap.createBitmap(frame, box.left, box.top, box.width, box.height)
                val (text, confidence) = m.ocr.read(crop)
                PlateReading(box, PlateFormat.normalize(text), confidence, crop)
            }
        val endNanos = System.nanoTime()
        return FrameResult(
            wallMillis = wallMillis,
            elapsedMillis = elapsedMillis,
            width = frame.width,
            height = frame.height,
            convertMs = (convertedNanos - startNanos) / 1_000_000,
            detectMs = (detectedNanos - convertedNanos) / 1_000_000,
            ocrMs = (endNanos - detectedNanos) / 1_000_000,
            totalMs = (endNanos - startNanos) / 1_000_000,
            detected = boxes.size,
            readings = readings,
        )
    }

    /** 取畫面上看得到的範圍（cropRect）並轉正。 */
    private fun cropVisible(image: ImageProxy): Bitmap {
        val full = image.toBitmap()
        val visible = image.cropRect
        val matrix = Matrix().apply { postRotate(image.imageInfo.rotationDegrees.toFloat()) }
        return Bitmap.createBitmap(full, visible.left, visible.top, visible.width(), visible.height(), matrix, true)
    }

    fun close() {
        models?.run {
            detector.close()
            ocr.close()
        }
        models = null
    }

    private companion object {
        const val DETECTOR_MODEL = "plate-tlprr-v7.onnx"
        const val OCR_MODEL = "ocr-recognition-mil20261111.onnx"
        const val OCR_KEYS = "ppocr_keys_v1.txt"
        const val THREADS = 4
    }
}
