package org.lpss.mobile.scan

import android.app.Application
import android.net.Uri
import android.util.Log
import org.lpss.mobile.TAG
import org.lpss.mobile.plate.PlateVoter
import org.lpss.mobile.scan.ScanSessionManager.Run
import org.lpss.mobile.scan.ScanViewModel.Companion.REPLAY_STEP_MS
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal class VideoReplayManager(
    private val app: Application, private val scope: CoroutineScope,
    private val _state: MutableStateFlow<ScanUiState>, private val session: ScanSessionManager,
) {
    private var replayJob: Job? = null
    fun cancel() = replayJob?.cancel()

    /**
     * 把錄好的影片每 [REPLAY_STEP_MS] 毫秒取一幀，跑和即時盤查同一套辨識與投票，紀錄寫到 `sessions/replay_<影片名>_<時間>/`。
     * 離開「實測數據」tab 就取消。
     */
    fun replay(uri: Uri) {
        if (replayJob?.isActive == true) return
        val root = session.sessionsRoot
        replayJob = scope.launch(session.analysisDispatcher) {
            var name = VideoReplay.baseName(app, uri)
            var result = "重播完成"
            var run: Run? = null
            try {
                VideoReplay(app, uri).use { video ->
                    // 相片挑選器給的檔名是編號，改用影片內的錄影開始時間：App 錄的影片檔名就是 LPSS_<這個時間>
                    video.startWallMillis?.let { name = "LPSS_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(it)) }
                    val r = Run(PlateVoter(), session.createRecorder(root, System.currentTimeMillis(), "replay_${name}_"))
                    run = r
                    session.resetStats(r.recorder?.dir?.absolutePath)
                    val replayWallBase = video.startWallMillis ?: System.currentTimeMillis()
                    val total = video.durationMs / REPLAY_STEP_MS + 1
                    _state.update { it.copy(replaying = true, replayMessage = "重播中 $name：0／$total 幀") }
                    Log.i(TAG, "重播開始：$name（$uri，長度 ${video.durationMs} ms，共 $total 幀，紀錄：${r.recorder?.dir?.absolutePath}）")
                    var ms = 0L
                    var n = 0
                    while (ms <= video.durationMs) {
                        ensureActive()
                        val t0 = System.nanoTime()
                        val bitmap = video.frameAt(ms)
                        if (bitmap != null) {
                            val frame = session.analyzer.recognize(bitmap, replayWallBase + ms, ms, t0, System.nanoTime())
                            session.onFrame(r, frame, bitmap)
                        } else {
                            Log.w(TAG, "重播取不到第 $ms ms 的畫面")
                        }
                        n++
                        _state.update { it.copy(replayMessage = "重播中 $name：$n／$total 幀") }
                        ms += REPLAY_STEP_MS
                    }
                }
            } catch (e: CancellationException) {
                result = "重播已取消"
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "重播失敗：$name", e)
                result = "重播失敗（${e.message}）"
            } finally {
                run?.let(session::finishRun)
                val s = _state.value
                Log.i(TAG, "$result：$name，${run?.frameIndex ?: 0} 幀，讀到 ${s.accepted.size} 台，待確認 ${s.unconfirmed.size} 台")
                _state.update { it.copy(replaying = false, replayMessage = "$result：$name") }
            }
        }
    }
}
