package org.lpss.mobile.plate

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import java.nio.FloatBuffer

/**
 * CTC 解碼，規則同感知層 `alpr/ocr.py`：連續相同合併、被 blank 隔開算兩個字；
 * 只在車牌可能出現的字元（34 個英數＋「軍」）裡選。
 *
 * @param characters 字典檔的各行；模型的類別是 blank＋字典＋空白
 */
class CtcDecoder(characters: List<String>) {
    private val classes = characters.size + 2
    private val allowed: List<Pair<Int, String>> =
        characters.mapIndexedNotNull { i, c -> if (c in PLATE_CHARS) i + 1 to c else null }

    /** [probs]：時間步 × 類別攤平的機率。回傳文字與輸出字元的平均機率。 */
    fun decode(probs: FloatArray): Pair<String, Float> {
        val text = StringBuilder()
        var sum = 0f
        var count = 0
        var previous = 0
        for (offset in probs.indices step classes) {
            var best = 0 // blank
            var bestChar = ""
            var bestProb = probs[offset]
            for ((index, char) in allowed) {
                val p = probs[offset + index]
                if (p > bestProb) {
                    best = index
                    bestChar = char
                    bestProb = p
                }
            }
            if (best != 0 && best != previous) {
                text.append(bestChar)
                sum += bestProb
                count++
            }
            previous = best
        }
        return if (count == 0) "" to 0f else text.toString() to sum / count
    }

    private companion object {
        val PLATE_CHARS = ("0123456789ABCDEFGHJKLMNPQRSTUVWXYZ" + PlateFormat.MILITARY_PREFIX).map(Char::toString).toSet()
    }
}

/** 讀字：以車牌影像微調的 PaddleOCR。只能在同一條執行緒上使用（重複利用緩衝區）。 */
class PlateOcr(
    private val env: OrtEnvironment,
    private val session: OrtSession,
    private val decoder: CtcDecoder,
) : AutoCloseable {

    private val pixels = IntArray(WIDTH * HEIGHT)
    private val tensor = FloatArray(3 * WIDTH * HEIGHT)

    /** 讀一張車牌裁切圖，回傳（未正規化的文字, 信心值）。 */
    fun read(plate: Bitmap): Pair<String, Float> {
        // 固定拉成 3:1、不保持長寬比：感知層實測讀對率差 43 個百分點
        Bitmap.createScaledBitmap(plate, WIDTH, HEIGHT, true).getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
        toChw(pixels, tensor) { it / 127.5f - 1f }
        OnnxTensor.createTensor(env, FloatBuffer.wrap(tensor), longArrayOf(1, 3, HEIGHT.toLong(), WIDTH.toLong())).use { t ->
            session.run(mapOf(session.inputNames.first() to t)).use { r ->
                val out = (r[0] as OnnxTensor).floatBuffer
                return decoder.decode(FloatArray(out.remaining()).also(out::get))
            }
        }
    }

    override fun close() = session.close()

    private companion object {
        const val WIDTH = 144
        const val HEIGHT = 48
    }
}
