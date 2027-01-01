package org.lpss.mobile.scan

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import java.io.Closeable
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * 從錄好的影片依時間取畫面，給重播辨識用。
 *
 * 用 `MediaMetadataRetriever.getFrameAtTime(OPTION_CLOSEST)`：每次都從前一個關鍵幀解碼，慢但程式最簡單；
 * 重播是離線比對，不在乎速度（重播的耗時數字**不代表**即時盤查的速度）。
 * 回傳的畫面已依影片的旋轉資訊轉正。
 */
class VideoReplay(context: Context, uri: Uri) : Closeable {

    private val retriever = MediaMetadataRetriever().apply { setDataSource(context, uri) }

    val durationMs: Long =
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L

    /** 影片開始錄的時間（epoch 毫秒），讀不到為 null。格式如 `20261214T031500.000Z`（UTC）。 */
    val startWallMillis: Long? = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)?.let { raw ->
        try {
            SimpleDateFormat("yyyyMMdd'T'HHmmss.SSS'Z'", Locale.US)
                .apply { timeZone = TimeZone.getTimeZone("UTC") }
                .parse(raw)?.time
        } catch (_: Exception) {
            null
        }
    }

    /** 取影片第 [ms] 毫秒附近的畫面；超出影片或解碼失敗為 null。 */
    fun frameAt(ms: Long): Bitmap? =
        retriever.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)

    override fun close() = retriever.release()

    companion object {
        /** 影片的檔名（不含副檔名），給紀錄資料夾命名；讀不到用 `video`。 */
        fun baseName(context: Context, uri: Uri): String {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
            return name?.substringBeforeLast('.')?.replace(Regex("[^A-Za-z0-9_-]"), "_") ?: "video"
        }
    }
}
