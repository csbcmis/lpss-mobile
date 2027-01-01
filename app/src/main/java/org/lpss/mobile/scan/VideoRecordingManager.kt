package org.lpss.mobile.scan

import android.app.Application
import android.content.ContentValues
import android.provider.MediaStore
import android.util.Log
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import org.lpss.mobile.TAG
import org.lpss.mobile.scan.ScanViewModel.Companion.VIDEO_DIR
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class VideoRecordingManager(private val app: Application, private val _state: MutableStateFlow<ScanUiState>) {
    // ↓ 錄影，只在主執行緒存取
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    /** 只錄影模式要先重新綁定相機，綁好（[onCameraBound]）才開始錄 */
    private var pendingRecord = false

    /** 相機綁定完成（主執行緒）。[video] 為 null 表示這次沒綁錄影。 */
    fun onCameraBound(video: VideoCapture<Recorder>?, combinedFailed: Boolean) {
        videoCapture = video
        if (combinedFailed && !_state.value.combinedUnsupported) {
            Log.w(TAG, "這支手機無法同時預覽＋分析＋錄影，錄影時改成只錄影")
            _state.update { it.copy(combinedUnsupported = true) }
        }
        if (pendingRecord && video != null) {
            pendingRecord = false
            startRecording(video)
        }
    }

    fun onCameraUnbound() {
        videoCapture = null
    }

    fun toggleRecording() {
        if (recording != null) {
            stopRecording()
            return
        }
        val s = _state.value
        if (s.combinedUnsupported && !s.videoOnly) {
            // 先重新綁成「預覽＋錄影」，綁好再開始錄
            pendingRecord = true
            _state.update { it.copy(videoOnly = true) }
            return
        }
        val video = videoCapture
        if (video == null) {
            Log.w(TAG, "相機還沒綁好錄影，無法開始錄影")
            _state.update { it.copy(recordMessage = "相機還沒準備好，請稍後再按") }
            return
        }
        startRecording(video)
    }

    private fun startRecording(video: VideoCapture<Recorder>) {
        val name = "LPSS_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            // 放在共用的「影片」資料夾：App 移除時不會被一起刪掉（App 專屬資料夾會）
            put(MediaStore.Video.Media.RELATIVE_PATH, "$VIDEO_DIR/")
        }
        val options = MediaStoreOutputOptions.Builder(app.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(values)
            .build()
        try {
            // 不錄聲音：不需要麥克風權限，也不會錄到旁人談話
            recording = video.output.prepareRecording(app, options)
                .start(ContextCompat.getMainExecutor(app)) { onRecordEvent(name, it) }
            _state.update { it.copy(recording = true, recordSeconds = 0, recordMessage = null) }
            Log.i(TAG, "錄影開始：$VIDEO_DIR/$name.mp4（盤查紀錄：${_state.value.sessionDir}）")
        } catch (e: Exception) {
            Log.e(TAG, "錄影開始失敗", e)
            _state.update { it.copy(recording = false, videoOnly = false, recordMessage = "錄影開始失敗：${e.message}") }
        }
    }

    fun stopRecording() {
        pendingRecord = false
        recording?.stop() // 結果在 Finalize 事件處理
        recording = null
    }

    private fun onRecordEvent(name: String, event: VideoRecordEvent) {
        when (event) {
            is VideoRecordEvent.Status -> {
                val seconds = event.recordingStats.recordedDurationNanos / 1_000_000_000
                if (seconds != _state.value.recordSeconds) _state.update { it.copy(recordSeconds = seconds) }
            }
            is VideoRecordEvent.Finalize -> {
                recording = null
                val sizeMb = event.recordingStats.numBytesRecorded / 1_000_000
                val seconds = event.recordingStats.recordedDurationNanos / 1_000_000_000
                // 有些錯誤（例如相機被關掉 ERROR_SOURCE_INACTIVE）影片仍會存下來
                val message = if (event.hasError()) {
                    Log.e(TAG, "錄影結束，錯誤碼 ${event.error}：$name（${seconds} 秒、$sizeMb MB）", event.cause)
                    "錄影結束（錯誤碼 ${event.error}），已錄 $seconds 秒：$VIDEO_DIR/$name.mp4"
                } else {
                    Log.i(TAG, "錄影結束：$VIDEO_DIR/$name.mp4（${seconds} 秒、$sizeMb MB）")
                    "影片已存：$VIDEO_DIR/$name.mp4（$seconds 秒）"
                }
                _state.update { it.copy(recording = false, videoOnly = false, recordMessage = message) }
            }
            else -> Unit
        }
    }
}
