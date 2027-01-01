package org.lpss.mobile.plate

/** 一塊車牌的判定：讀到（[ACCEPTED]、[DUPLICATE]）在達到門檻當下，沒採用的在離開畫面時。 */
enum class TrackStatus {
    /** 讀到，且這次盤查還沒記過這個車牌 */
    ACCEPTED,

    /** 讀到，但這次盤查已經記過同一車牌（同一次盤查同一車牌只成一筆紀錄） */
    DUPLICATE,

    /** 讀到合格車牌的次數不足 */
    TOO_FEW_SAMPLES,

    /** 多幀讀值不一致 */
    LOW_AGREEMENT,
}

/**
 * 一塊車牌的投票結果。
 *
 * @property trackId 同一塊車牌在畫面上這段期間的編號，與 [BestShot.trackId] 對應
 * @property plate 得票最多的讀值
 * @property samples 參與投票的幀數
 * @property agreement 最多票讀值佔全部樣本的比例
 */
data class TrackResult(
    val trackId: Int,
    val plate: String,
    val samples: Int,
    val agreement: Double,
    val firstSeenMillis: Long,
    val lastSeenMillis: Long,
    val status: TrackStatus,
)

/**
 * 一幀裡的一塊車牌。
 *
 * @property text 正規化後的讀值
 * @property plate 同 [text]，格式不符或讀不出為 null（仍佔一個樣本）
 * @property score 清楚程度，越高越好；用來挑照片
 */
data class PlateRead(val box: PlateBox, val text: String, val plate: String?, val score: Float)

/** 這一幀的第 [readIndex] 塊車牌，是 [trackId] 讀成 [text] 的各幀中目前最清楚的。 */
data class BestShot(val trackId: Int, val text: String, val readIndex: Int)

/**
 * 一幀的投票結果。
 *
 * @property results 這一幀達到門檻，或離開畫面而沒採用的
 * @property best 這一幀拍得比之前清楚的車牌（照片要換成這一幀）
 * @property ended 離開畫面的車牌編號，不論有沒有讀到
 */
class VoteFrame(val results: List<TrackResult>, val best: List<BestShot>, val ended: List<Int>)

/**
 * 多幀投票。一個實例＝一次盤查（切到盤查 tab 開始、切走結束）。
 *
 * 每塊車牌各自投票：**最近 [window] 次有 [minSame] 次讀到相同**的當下就判定讀到。
 * 門檻比業務層（4 個樣本、一致率 0.8）低，因為騎車經過時一塊車牌只看得到約 0.5 秒。
 *
 * 跨幀配對先比讀值、再比位置：移動快時同一塊車牌在相鄰兩幀可能完全不重疊。
 * 超過 [gapMillis] 沒看到就算離開；手機慢、每幀間隔就超過時放寬，否則每一幀都當成新的車，永遠湊不到 [minSame] 次。
 *
 * 不是執行緒安全的，呼叫端要在同一條執行緒上呼叫。
 */
class PlateVoter(
    private val window: Int = 3,
    private val minSame: Int = 2,
    private val gapMillis: Long = 500,
) {
    private class Track(val id: Int, var box: PlateBox, val firstSeen: Long) {
        var lastSeen = firstSeen
        val recent = ArrayDeque<String?>()
        /** 全部合格讀值，離開時還沒判定讀到才用得上 */
        val reads = mutableListOf<String>()
        val confirmed = mutableSetOf<String>()
        /** 各讀值目前最清楚一幀的分數；分開記，照片才對得上讀值 */
        val bestScores = mutableMapOf<String, Float>()
    }

    private val tracks = mutableListOf<Track>()
    private val acceptedPlates = mutableSetOf<String>()
    private var nextId = 0
    private var lastFrame: Long? = null
    /** 前兩幀的間隔，代表手機目前的速度 */
    private var frameInterval = 0L

    /** 餵入一幀看到的所有車牌。 */
    fun onFrame(timestampMillis: Long, reads: List<PlateRead>): VoteFrame {
        val gap = (frameInterval * SLOW_FRAME_TOLERANCE).coerceIn(gapMillis, maxOf(gapMillis, MAX_GAP_MILLIS))
        frameInterval = lastFrame?.let { timestampMillis - it } ?: 0
        lastFrame = timestampMillis
        val left = tracks.filter { timestampMillis - it.lastSeen > gap }
        tracks -= left.toSet()
        val best = mutableListOf<BestShot>()
        val results = left.flatMap(::close) + match(reads, timestampMillis).mapIndexedNotNull { i, (track, read) ->
            if (read.score > (track.bestScores[read.text] ?: Float.NEGATIVE_INFINITY)) {
                track.bestScores[read.text] = read.score
                best += BestShot(track.id, read.text, i)
            }
            add(track, read, timestampMillis)
        }
        return VoteFrame(results, best, left.map { it.id })
    }

    /** 結束所有還在畫面上的車牌（盤查結束時呼叫）。 */
    fun flush(): VoteFrame =
        VoteFrame(tracks.flatMap(::close), emptyList(), tracks.map { it.id }).also { tracks.clear() }

    private fun match(reads: List<PlateRead>, now: Long): List<Pair<Track, PlateRead>> {
        val free = tracks.toMutableList()
        val matched = arrayOfNulls<Track>(reads.size)
        reads.forEachIndexed { i, r ->
            matched[i] = free.firstOrNull { r.plate != null && (r.plate in it.recent || r.plate in it.confirmed) }?.also(free::remove)
        }
        return reads.mapIndexed { i, r ->
            val track = matched[i]
                // 隔太久的只認讀值：同位置可能已經是另一台
                ?: free.filter { now - it.lastSeen <= gapMillis }.maxByOrNull { it.box.iou(r.box) }
                    ?.takeIf { it.box.iou(r.box) >= MIN_IOU }?.also(free::remove)
                ?: Track(nextId++, r.box, now).also(tracks::add)
            track to r
        }
    }

    private fun add(track: Track, read: PlateRead, now: Long): TrackResult? {
        track.box = read.box
        track.lastSeen = now
        track.recent.addLast(read.plate)
        if (track.recent.size > window) track.recent.removeFirst()
        read.plate?.let(track.reads::add)
        val (plate, count) = mostCommon(track.recent.filterNotNull()) ?: return null
        if (count < minSame || !track.confirmed.add(plate)) return null
        val status = if (acceptedPlates.add(plate)) TrackStatus.ACCEPTED else TrackStatus.DUPLICATE
        return TrackResult(track.id, plate, track.recent.size, count.toDouble() / track.recent.size, track.firstSeen, now, status)
    }

    /**
     * 離開畫面：從沒讀出合格車牌的（非標準車牌、雜物）不產生結果，還沒判定讀到的留給人工確認。
     * 緊接著的另一台可能依位置併進同一個 [Track]，所以差很多的讀值各算一台；只差一兩個字的是同一台的誤讀。
     */
    private fun close(track: Track): List<TrackResult> {
        val seen = track.confirmed.toMutableList()
        val results = mutableListOf<TrackResult>()
        val byCount = track.reads.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
        for ((plate, count) in byCount) {
            if (seen.any { isMisread(plate, it) }) continue
            seen += plate
            if (plate in acceptedPlates) continue // 這次盤查已經讀到過
            val samples = track.reads.count { isMisread(it, plate) }
            val status = if (samples < minSame) TrackStatus.TOO_FEW_SAMPLES else TrackStatus.LOW_AGREEMENT
            results += TrackResult(track.id, plate, samples, count.toDouble() / samples, track.firstSeen, track.lastSeen, status)
        }
        return results
    }

    /** 編輯距離在 [MAX_MISREAD] 以內。 */
    private fun isMisread(a: String, b: String): Boolean {
        var previous = IntArray(b.length + 1) { it }
        a.forEachIndexed { i, char ->
            val current = IntArray(b.length + 1)
            current[0] = i + 1
            for (j in b.indices) {
                current[j + 1] = minOf(previous[j + 1] + 1, current[j] + 1, previous[j] + if (char == b[j]) 0 else 1)
            }
            previous = current
        }
        return previous[b.length] <= MAX_MISREAD
    }

    private fun mostCommon(plates: List<String>): Pair<String, Int>? =
        plates.groupingBy { it }.eachCount().maxByOrNull { it.value }?.toPair()

    private companion object {
        const val MIN_IOU = 0.1f
        const val MAX_MISREAD = 2
        const val SLOW_FRAME_TOLERANCE = 3
        const val MAX_GAP_MILLIS = 3000L
    }
}

/**
 * 最近 [windowMillis] 內看過的車號。同一塊車牌可能連續兩幀讀錯同一個字（J 看成 3），投票擋不掉，
 * 查無車證時用它找出剛才那個只差一個字的車號。
 *
 * 不是執行緒安全的，和 [PlateVoter] 用同一條執行緒。
 */
class RecentPlates(private val windowMillis: Long = 3000) {
    private val lastSeen = mutableMapOf<String, Long>()

    fun seen(plate: String, now: Long) {
        lastSeen.values.removeAll { now - it > windowMillis }
        lastSeen[plate] = now
    }

    /** 剛看過、長度相同且只差一個字的車號。 */
    fun similar(plate: String, now: Long): List<String> = lastSeen.filter { (other, time) ->
        now - time <= windowMillis && other.length == plate.length && other.indices.count { other[it] != plate[it] } == 1
    }.keys.toList()
}
