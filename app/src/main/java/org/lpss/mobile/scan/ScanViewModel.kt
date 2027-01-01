package org.lpss.mobile.scan

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import org.lpss.mobile.data.repository.PhotoRepository
import org.lpss.mobile.data.repository.QueryRepository
import org.lpss.mobile.data.repository.ScanRepository
import org.lpss.mobile.metrics.SystemSample
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class AppTab { SCAN, QUERY, SYNC, METRICS }

/** 結果清單的一列。 */
data class ReadPlate(
    /** 一次盤查內不重複 */
    val id: String,
    val plate: String,
    /** false＝沒達到門檻，要人工看照片確認 */
    val confirmed: Boolean,
    val samples: Int,
    val agreement: Double,
    val wallMillis: Long,
    val thumb: Bitmap?,
    /** 加密的照片檔；還沒存好、存檔失敗或影片重播為 null */
    val photo: File? = null,
)

data class ScanUiState(
    val tab: AppTab = AppTab.SCAN,
    val sessionActive: Boolean = false,
    val sessionDir: String? = null,
    /** 這次盤查（或重播）讀到的車（ACCEPTED），新的在前 */
    val accepted: List<ReadPlate> = emptyList(),
    /** 這次盤查（或重播）沒達到門檻、要人工確認的（樣本不足、不一致），新的在前 */
    val unconfirmed: List<ReadPlate> = emptyList(),
    /** 最後一次讀到車牌的時間（elapsedRealtime），已經讀過的也算；閒置登出用 */
    val lastReadMillis: Long = 0,
    /** 辨識模型載入失敗，這次登入都不能辨識 */
    val modelFailed: Boolean = false,
    val frames: Int = 0,
    val fps: Float = 0f,
    val avgConvertMs: Long = 0,
    val avgDetectMs: Long = 0,
    val avgOcrMs: Long = 0,
    val avgTotalMs: Long = 0,
    val frameSize: String = "-",
    val lastLines: String = "",
    val system: SystemSample? = null,
    /** 錄影中 */
    val recording: Boolean = false,
    val recordSeconds: Long = 0,
    /** 上一段影片的結果（存檔位置或失敗原因） */
    val recordMessage: String? = null,
    /** 這支手機綁不起「預覽＋分析＋錄影」，錄影時改成只錄影不辨識 */
    val combinedUnsupported: Boolean = false,
    /** 目前相機只綁「預覽＋錄影」（[combinedUnsupported] 時錄影期間） */
    val videoOnly: Boolean = false,
    /** 影片重播進度或結果；null＝沒有重播過 */
    val replayMessage: String? = null,
    val replaying: Boolean = false,
)

@HiltViewModel
class ScanViewModel @Inject constructor(
    app: Application, query: QueryRepository, scans: ScanRepository, private val photos: PhotoRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ScanUiState())
    val state = _state.asStateFlow()
    private val session = ScanSessionManager(app, viewModelScope, _state, query, scans, photos)
    private val video = VideoRecordingManager(app, _state)
    private val player = VideoReplayManager(app, viewModelScope, _state, session)
    val analysisExecutor get() = session.analysisExecutor
    val analyzer get() = session.analyzer
    val permits = session.permits

    fun selectTab(tab: AppTab) {
        val old = _state.value.tab
        if (old == tab) return
        _state.update { it.copy(tab = tab) }
        if (old == AppTab.SCAN) video.stopRecording()
        if (old == AppTab.METRICS) player.cancel()
        when {
            tab == AppTab.METRICS -> session.endSession()
            old == AppTab.METRICS -> session.startSession()
            old == AppTab.SCAN -> session.pauseSession()
        }
    }

    fun onScanCovered() {
        video.stopRecording()
        session.pauseSession()
    }

    fun onCameraBound(video: VideoCapture<Recorder>?, combinedFailed: Boolean) = this.video.onCameraBound(video, combinedFailed)
    fun onCameraUnbound() = video.onCameraUnbound()
    fun toggleRecording() = video.toggleRecording()
    fun replay(uri: Uri) = player.replay(uri)
    suspend fun loadHistory() = session.loadHistory()
    fun loadPhoto(file: File) = photos.loadPhoto(file)
    fun loadThumbnail(photo: File) = photos.loadThumbnail(photo)
    suspend fun saveToAlbum(file: File) = photos.saveToAlbum(file)

    override fun onCleared() {
        video.stopRecording()
        player.cancel()
        session.close()
    }

    companion object {
        /** 影片存放位置（共用儲存空間） */
        const val VIDEO_DIR = "Movies/LPSS"

        /** 重播取幀間隔：每秒 5 幀 */
        const val REPLAY_STEP_MS = 200L
    }
}
