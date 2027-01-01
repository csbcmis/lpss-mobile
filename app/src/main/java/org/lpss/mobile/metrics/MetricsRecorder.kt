package org.lpss.mobile.metrics

import android.graphics.Bitmap
import android.util.Log
import org.lpss.mobile.TAG
import org.lpss.mobile.plate.TrackResult
import org.lpss.mobile.scan.FrameResult
import java.io.File
import java.io.FileOutputStream
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 每秒一次的系統狀態。 */
data class SystemSample(
    val wallMillis: Long,
    /** `PowerManager.currentThermalStatus`（0 正常～6 關機） */
    val thermalStatus: Int,
    /** `PowerManager.getThermalHeadroom(10)`，1.0 起會降頻；不支援為 NaN */
    val thermalHeadroom: Float,
    val batteryTempC: Float,
    val batteryLevel: Int,
)

/**
 * 一次盤查的實測紀錄，寫到 App 專屬外部儲存（不需權限，adb 可拉）：
 * `/sdcard/Android/data/org.lpss.mobile/files/sessions/<prefix><開始時間>/`（影片重播的 prefix 是 `replay_<影片名>_`）
 * - `frames.csv`：每一幀（解析度、取圖／找車牌／讀字／總耗時、找到幾塊車牌、各塊的讀值、符合格式的讀值、最大一塊的字高、裁切圖檔名）
 * - `tracks.csv`：每台車的投票結果
 * - `system.csv`：每秒的溫度狀態、電池溫度與電量
 * - `crops/`：每一塊讀過字的車牌（帶回電腦與現有流程比對讀值）
 *
 * 方法都是同步的，可從不同執行緒呼叫；呼叫端應放在背景執行緒（有檔案 IO）。
 */
class MetricsRecorder(root: File, startMillis: Long, prefix: String = "") {

    val dir: File = File(root, prefix + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(startMillis)))
    private val cropDir = File(dir, "crops")
    private val frames: Writer
    private val tracks: Writer
    private val system: Writer
    private var closed = false

    init {
        cropDir.mkdirs()
        frames = open("frames.csv", "time,elapsed_ms,width,height,convert_ms,detect_ms,ocr_ms,total_ms,detected,reads,plates,char_height_px,crops")
        tracks = open("tracks.csv", "plate,status,samples,agreement,first_elapsed_ms,last_elapsed_ms")
        system = open("system.csv", "time,thermal_status,thermal_headroom,battery_temp_c,battery_level")
        Log.i(TAG, "實測紀錄開始：${dir.absolutePath}")
    }

    private fun open(name: String, header: String): Writer =
        FileOutputStream(File(dir, name)).bufferedWriter(Charsets.UTF_8).apply {
            write("﻿") // BOM：Excel 直接開中文不亂碼
            write(header)
            write("\n")
        }

    @Synchronized
    fun writeFrame(f: FrameResult, cropNames: List<String>) {
        if (closed) return
        frames.write(
            listOf(
                time(f.wallMillis), f.elapsedMillis, f.width, f.height, f.convertMs, f.detectMs, f.ocrMs, f.totalMs,
                f.detected, csv(f.readings.joinToString(" | ") { it.text }), csv(f.readings.mapNotNull { it.plate }.joinToString(" ")),
                f.readings.firstOrNull()?.box?.charHeight?.toInt() ?: "", csv(cropNames.joinToString(" ")),
            ).joinToString(",") + "\n"
        )
    }

    /** 存車牌裁切圖，回傳檔名；失敗回傳 null（不中斷盤查）。 */
    @Synchronized
    fun saveCrop(name: String, bitmap: Bitmap): String? {
        if (closed) return null
        return try {
            FileOutputStream(File(cropDir, name)).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            name
        } catch (e: Exception) {
            Log.e(TAG, "存裁切圖失敗：$name", e)
            null
        }
    }

    @Synchronized
    fun writeTrack(t: TrackResult) {
        if (closed) return
        tracks.write("${t.plate},${t.status},${t.samples},${"%.3f".format(Locale.US, t.agreement)},${t.firstSeenMillis},${t.lastSeenMillis}\n")
    }

    @Synchronized
    fun writeSystem(s: SystemSample) {
        if (closed) return
        system.write("${time(s.wallMillis)},${s.thermalStatus},${s.thermalHeadroom},${s.batteryTempC},${s.batteryLevel}\n")
        // 每秒 flush 一次：App 被系統砍掉時最多掉一秒資料
        frames.flush()
        tracks.flush()
        system.flush()
    }

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        listOf(frames, tracks, system).forEach {
            try {
                it.close()
            } catch (e: Exception) {
                Log.e(TAG, "關閉實測紀錄檔失敗", e)
            }
        }
        Log.i(TAG, "實測紀錄結束：${dir.absolutePath}")
    }

    private fun time(millis: Long) = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(millis))

    private fun csv(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
}
