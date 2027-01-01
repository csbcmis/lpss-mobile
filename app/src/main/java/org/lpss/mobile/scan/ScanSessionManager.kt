package org.lpss.mobile.scan

import android.app.Application
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import org.lpss.mobile.BuildConfig
import org.lpss.mobile.TAG
import org.lpss.mobile.data.repository.PhotoRepository
import org.lpss.mobile.data.repository.QueryRepository
import org.lpss.mobile.data.repository.ScanRepository
import org.lpss.mobile.metrics.MetricsRecorder
import org.lpss.mobile.plate.PlateRead
import org.lpss.mobile.plate.PlateVoter
import org.lpss.mobile.plate.RecentPlates
import org.lpss.mobile.plate.TrackResult
import org.lpss.mobile.plate.TrackStatus
import org.lpss.mobile.plate.VoteFrame
import org.lpss.mobile.query.PermitIndex
import org.lpss.mobile.query.PermitStatus
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 盤查期間：登入（或從實測數據切回）開始，登出或切到實測數據結束。App 退到背景、切到查詢或同步只是暫停，
 * 回來清單還在（2026-12-29 使用者定案）。
 * 期間由 [ScanViewModel.selectTab] 驅動，不綁 Compose 的生命週期，畫面重建（例如旋轉）不會切斷盤查。
 *
 * 影片重播在「實測數據」tab 進行，與即時盤查各用自己的 [Run]（投票器、紀錄檔），不會混在一起。
 *
 * 執行緒：投票器與辨識模型只在 [analysisExecutor] 上使用；檔案寫入在 [ioExecutor]，不拖慢分析的幀率；
 * 錄影的控制與事件在主執行緒。
 */
internal class ScanSessionManager(
    private val app: Application, private val scope: CoroutineScope,
    private val _state: MutableStateFlow<ScanUiState>, private val query: QueryRepository,
    private val scans: ScanRepository, private val photos: PhotoRepository,
) {
    private val metrics = SystemMetricsProvider(app)
    private val _permits = MutableStateFlow<PermitIndex?>(null)
    val permits = _permits.asStateFlow()
    val analysisExecutor = Executors.newSingleThreadExecutor()
    val analysisDispatcher = analysisExecutor.asCoroutineDispatcher()
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val ioDispatcher = ioExecutor.asCoroutineDispatcher()

    val analyzer = PlateAnalyzer(app, ::onLiveFrame) { _state.update { it.copy(modelFailed = true) } }

    /** 一次盤查或一次重播的投票器、紀錄檔與統計。只在 [analysisExecutor] 上存取。 */
    class Run(
        val voter: PlateVoter,
        val recorder: MetricsRecorder?,
        /** 影片重播不存照片，為 null */
        val photos: PlatePhotoStore? = null,
        /** 只在 [ioExecutor] 上存取；影片重播為 null */
        val session: String? = null,
    ) {
        /** 還在畫面上的車牌目前最清楚的一幀 */
        val shots = mutableMapOf<ShotKey, PlateShot>()
        /** 已經存成照片的那一幀的拍攝時間 */
        val savedShots = mutableMapOf<ShotKey, Long>()
        val recentPlates = RecentPlates()
        /** 疑似誤讀而改列待確認的車號 */
        val doubtful = mutableSetOf<String>()
        var frameIndex = 0
        val recentElapsed = ArrayDeque<Long>()
        val recent = ArrayDeque<FrameResult>()
    }

    data class ShotKey(val trackId: Int, val text: String) {
        override fun toString() = "$trackId-$text"
    }

    /** 進行中的即時盤查；只在 [analysisExecutor] 上換 */
    private var live: Run? = null

    /** 只在 [analysisExecutor] 上使用 */
    private val beeps = PlateSound.entries.associateWith { BeepPlayer(it) }

    private var systemJob: Job? = null
    val sessionsRoot get() = File(app.getExternalFilesDir(null), "sessions")

    init {
        // 開 App 預設在盤查 tab，等同切到盤查 tab
        startSession()
        scope.launch {
            query.changes.filterNotNull().collect {
                analysisExecutor.execute {
                    refreshIndex()
                    val session = live?.session ?: return@execute
                    val index = permits.value ?: return@execute
                    ioExecutor.execute { scans.fillMissing(session) { index.check(it, LocalDate.now()) } }
                }
            }
        }
    }

    private fun refreshIndex() {
        val rows = _state.value.run { accepted + unconfirmed }
        _permits.value = query.index(rows.map { it.plate })
    }

    fun startSession() {
        val start = System.currentTimeMillis()
        val root = sessionsRoot
        val historyRoot = scans.photos
        ioExecutor.execute { scans.prepare() }
        analysisExecutor.execute {
            val name = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(start))
            val folder = File(historyRoot, name)
            val run = Run(PlateVoter(), createRecorder(root, start, ""), photos.store(folder), name)
            live = run
            val dir = run.recorder?.dir?.absolutePath
            resetStats(dir)
            _state.update { it.copy(sessionActive = true) }
            Log.i(TAG, "盤查開始（紀錄：$dir）")
        }
        if (BuildConfig.TEST_TOOLS) systemJob = scope.launch {
            while (isActive) {
                val sample = metrics.readSystem()
                _state.update { it.copy(system = sample) }
                val r = live?.recorder
                ioExecutor.execute { r?.writeSystem(sample) }
                delay(1000)
            }
        }
    }

    /** 手機上保留的盤查紀錄，新的在前。排在前面的投票與存檔之後才讀，剛掃到的才不會漏。 */
    suspend fun loadHistory(): List<HistoryEntry> {
        withContext(analysisDispatcher) { }
        return withContext(ioDispatcher) { scans.history() }
    }

    /** 相機停了，還在畫面上的車牌先投票；清單、照片與已讀過的車牌都留著。 */
    fun pauseSession() = analysisExecutor.execute {
        val run = live ?: return@execute
        onVote(run, run.voter.flush())
        Log.i(TAG, "盤查暫停：讀到 ${_state.value.accepted.size} 台")
    }

    fun endSession() {
        systemJob?.cancel()
        systemJob = null
        analysisExecutor.execute {
            val run = live ?: return@execute
            live = null
            finishRun(run)
            val s = _state.value
            _state.update { it.copy(sessionActive = false) }
            Log.i(TAG, "盤查結束：${run.frameIndex} 幀，讀到 ${s.accepted.size} 台，待確認 ${s.unconfirmed.size} 台")
        }
    }

    /** 實測紀錄與車牌小圖沒有加密，正式版不存（null）。 */
    fun createRecorder(root: File, start: Long, prefix: String): MetricsRecorder? = try {
        if (BuildConfig.TEST_TOOLS) MetricsRecorder(root, start, prefix) else null
    } catch (e: Exception) {
        Log.e(TAG, "建立實測紀錄失敗，這次不存檔", e)
        null
    }

    fun resetStats(dir: String?) {
        _permits.value = null
        _state.update {
            it.copy(sessionDir = dir, accepted = emptyList(), unconfirmed = emptyList(), frames = 0, fps = 0f,
                avgConvertMs = 0, avgDetectMs = 0, avgOcrMs = 0, avgTotalMs = 0, frameSize = "-", lastLines = "")
        }
    }

    /** 分析執行緒：結束一次盤查或重播，還在畫面上的車牌投票、關檔。 */
    fun finishRun(run: Run) {
        onVote(run, run.voter.flush())
        val r = run.recorder
        ioExecutor.execute { r?.close() }
    }

    /** 分析執行緒：即時分析的一幀。 */
    private fun onLiveFrame(frame: FrameResult, image: Bitmap) {
        val run = live ?: return // 不在盤查期間（例如剛切走 tab 還有一幀在處理）
        onFrame(run, frame, image)
    }

    /** 分析執行緒：一幀的結果（即時與重播共用）。 */
    fun onFrame(run: Run, frame: FrameResult, image: Bitmap) {
        val r = run.recorder
        val index = ++run.frameIndex

        frame.readings.forEach { reading -> reading.plate?.let { run.recentPlates.seen(it, frame.elapsedMillis) } }
        // 清楚程度：字越大、OCR 越有把握越好
        val vote = run.voter.onFrame(
            frame.elapsedMillis,
            frame.readings.map { PlateRead(it.box, it.text, it.plate, it.box.height * it.confidence) },
        )
        vote.best.forEach {
            val reading = frame.readings[it.readIndex]
            run.shots[ShotKey(it.trackId, it.text)] =
                PlateShot(image.takeIf { run.photos != null }, reading.box, reading.crop, frame.wallMillis)
        }
        // 讀值一直跳的車牌，每種讀值都會留一張，不設上限會記憶體不足
        val tooOld = framesToDrop(run.shots.values.filter { it.image != null }.map { it.wallMillis }, MAX_IMAGES)
        if (tooOld.isNotEmpty()) run.shots.replaceAll { _, s -> if (s.wallMillis in tooOld) PlateShot(null, s.box, s.thumb, s.wallMillis) else s }
        onVote(run, vote)

        ioExecutor.execute {
            val cropNames = frame.readings.mapIndexedNotNull { i, p -> r?.saveCrop("%06d_%d_%s.jpg".format(index, i, p.text), p.crop) }
            r?.writeFrame(frame, cropNames)
        }

        run.recentElapsed.addLast(frame.elapsedMillis)
        while (run.recentElapsed.isNotEmpty() && frame.elapsedMillis - run.recentElapsed.first() > 1000) run.recentElapsed.removeFirst()
        run.recent.addLast(frame)
        if (run.recent.size > 30) run.recent.removeFirst()

        _state.update {
            it.copy(
                frames = index,
                fps = run.recentElapsed.size.toFloat(),
                avgConvertMs = run.recent.map { f -> f.convertMs }.average().toLong(),
                avgDetectMs = run.recent.map { f -> f.detectMs }.average().toLong(),
                avgOcrMs = run.recent.map { f -> f.ocrMs }.average().toLong(),
                avgTotalMs = run.recent.map { f -> f.totalMs }.average().toLong(),
                frameSize = "${frame.width}×${frame.height}",
                lastLines = frame.readings.joinToString(" | ") { p -> p.text },
            )
        }
    }

    /** 分析執行緒：處理一幀的投票結果；離開畫面的車牌若拍到更清楚的就換照片。 */
    private fun onVote(run: Run, vote: VoteFrame) {
        vote.results.forEach { onTrack(run, it) }
        if (vote.ended.isEmpty()) return
        val ended = vote.ended.toSet()
        for ((key, saved) in run.savedShots.filterKeys { it.trackId in ended }) {
            val best = run.shots[key] ?: continue
            if (best.wallMillis != saved) ioExecutor.execute {
                val row = rowOf(key.toString()) ?: return@execute
                val photo = best.toPhoto(row.plate, row.confirmed) ?: return@execute
                row.photo?.let { run.photos?.replace(it, photo) }
            }
        }
        // 不列入清單的（格式不符、零星誤讀）只留 log
        val dropped = run.shots.keys.filter { it.trackId in ended && it !in run.savedShots }.map { it.text }
            .filter { text -> _state.value.run { accepted + unconfirmed }.none { it.plate == text } }
        if (dropped.isNotEmpty()) Log.i(TAG, "離開畫面，沒列入清單的讀值：$dropped")
        run.shots.keys.removeAll { it.trackId in ended }
        run.savedShots.keys.removeAll { it.trackId in ended }
    }

    private fun rowOf(id: String): ReadPlate? = _state.value.run { accepted + unconfirmed }.firstOrNull { it.id == id }

    /** 分析執行緒：一塊車牌有判定（讀到或沒採用）。 */
    private fun onTrack(run: Run, t: TrackResult) {
        Log.i(TAG, "車牌 ${t.plate}：${t.status}，樣本 ${t.samples}，一致率 ${"%.2f".format(t.agreement)}")
        _state.update { it.copy(lastReadMillis = SystemClock.elapsedRealtime()) }
        // 即時盤查讀到就響，查無車證是另一種聲音；重新對準已記過的車牌也響，讓警衛知道有讀到。重播不響
        val today = LocalDate.now()
        val previous = permits.value
        var check = previous?.check(t.plate, today)
        if (run === live && check == null) {
            query.index(listOf(t.plate))?.let { extra ->
                _permits.value = previous?.merge(extra) ?: extra
                check = extra.check(t.plate, today)
            }
        }
        val read = t.status == TrackStatus.ACCEPTED || t.status == TrackStatus.DUPLICATE
        // 查無車證，但剛才看過只差一個字而且有車證的：多半是同一塊車牌讀錯，列待確認、不響，免得誤攔
        val original = if (read && check?.status == PermitStatus.NOT_FOUND) {
            run.recentPlates.similar(t.plate, t.lastSeenMillis).firstOrNull { hasPermit(it, today) }
        } else null
        if (original != null) {
            run.doubtful += t.plate
            Log.i(TAG, "車牌 ${t.plate} 查無車證，疑似 $original 的誤讀，列待確認")
        }
        // 之後單獨又讀到，就不是誤讀，改成讀到
        val confirmed = original == null && (t.status == TrackStatus.ACCEPTED || read && run.doubtful.remove(t.plate))
        if (run === live && read && original == null) {
            val sound = plateSound(check)
            val played = beeps.getValue(sound).play()
            Log.i(TAG, "提示音 ${t.plate}：車證 ${check?.status ?: "沒有資料"}，$sound ${if (played) "已播放" else "播放失敗"}")
        }
        val r = run.recorder
        ioExecutor.execute { r?.writeTrack(t) }
        if (t.status == TrackStatus.DUPLICATE && !confirmed) return // 這次盤查已經有這台的紀錄和照片
        val key = ShotKey(t.trackId, t.plate)
        val shot = run.shots[key] ?: return
        run.savedShots[key] = shot.wallMillis
        val row = ReadPlate(key.toString(), t.plate, confirmed, t.samples, t.agreement, shot.wallMillis, thumbnail(shot.thumb))
        // 同車牌先前的待確認由這一筆取代
        _state.update { s ->
            val others = s.unconfirmed.filterNot { it.plate == t.plate }
            if (confirmed) s.copy(accepted = listOf(row) + s.accepted, unconfirmed = others) else s.copy(unconfirmed = listOf(row) + others)
        }
        val photos = run.photos ?: return
        ioExecutor.execute {
            val file = shot.toPhoto(t.plate, confirmed)?.let { photos.save(it, row.thumb?.toJpeg()) }
            val replaced = scans.add(requireNotNull(run.session), ScanRecord(row.id, t.plate, confirmed, row.wallMillis, file?.name, check))
            replaced.forEach { it.photo?.let(photos::delete) }
            if (replaced.isNotEmpty()) Log.i(TAG, "移除待確認 ${t.plate}：${replaced.size} 筆（有新的紀錄）")
            if (file == null) return@execute
            fun List<ReadPlate>.withPhoto() = map { if (it.id == row.id && it.wallMillis == row.wallMillis) it.copy(photo = file) else it }
            _state.update { it.copy(accepted = it.accepted.withPhoto(), unconfirmed = it.unconfirmed.withPhoto()) }
        }
    }

    /** 分析執行緒：[plate] 有沒有登記車證（含過期）；沒有車證資料時當作沒有。 */
    private fun hasPermit(plate: String, today: LocalDate): Boolean {
        val check = permits.value?.check(plate, today) ?: query.index(listOf(plate))?.check(plate, today)
        return check != null && check.status != PermitStatus.NOT_FOUND
    }

    private fun Bitmap.toJpeg(): ByteArray = ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()

    /** 清單用的小圖；縮小避免一次盤查幾百台時佔太多記憶體。 */
    private fun thumbnail(crop: Bitmap): Bitmap =
        Bitmap.createScaledBitmap(crop, THUMB_WIDTH, (crop.height * THUMB_WIDTH / crop.width).coerceAtLeast(1), true)

    fun close() {
        // 不看目前在哪一頁：切到查詢或同步時盤查只是暫停，登出鈕就在同步頁
        endSession()
        // 排在 endSession 之後：它還要把關檔交給 ioExecutor，ioExecutor 要等它送完才能關
        analysisExecutor.execute {
            analyzer.close()
            beeps.values.forEach { it.close() }
            ioExecutor.shutdown()
        }
        analysisExecutor.shutdown()
    }

    private companion object {
        /** 記憶體裡最多留幾張整張畫面（每張約 5～8 MB） */
        private const val MAX_IMAGES = 8

        private const val THUMB_WIDTH = 160
    }
}
