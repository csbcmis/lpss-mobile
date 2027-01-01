package org.lpss.mobile.plate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlateVoterTest {

    private val voter = PlateVoter()
    private val left = PlateBox(100, 100, 300, 180)
    private val right = PlateBox(700, 100, 900, 180)

    private fun read(plate: String?, box: PlateBox = left, score: Float = 1f) =
        PlateRead(box, text = plate ?: "8536N", plate = plate, score = score)

    private fun vote(millis: Long, reads: List<PlateRead>) = voter.onFrame(millis, reads).results

    /** 每 100 ms 一幀、每幀一塊車牌，回傳期間有判定的結果。 */
    private fun feed(vararg plates: String?, startMillis: Long = 0): List<TrackResult> =
        plates.flatMapIndexed { i, p -> vote(startMillis + i * 100L, listOf(read(p))) }

    /** 第二次讀到相同：當下判定讀到 */
    @Test
    fun secondMatchingRead_isAcceptedImmediately() {
        assertTrue(vote(0, listOf(read("ABC1234"))).isEmpty())
        val result = vote(100, listOf(read("ABC1234"))).single()
        assertEquals("ABC1234", result.plate)
        assertEquals(TrackStatus.ACCEPTED, result.status)
        assertEquals(2, result.samples)
        assertEquals(0L, result.firstSeenMillis)
        assertEquals(100L, result.lastSeenMillis)
    }

    /** 最近三次有兩次相同：判定讀到 */
    @Test
    fun twoOfLastThreeMatching_isAccepted() {
        val result = feed("ABC1234", "ABD1234", "ABC1234").single()
        assertEquals("ABC1234", result.plate)
        assertEquals(2.0 / 3, result.agreement, 1e-9)
    }

    /** 相同的兩次隔太多次：不算 */
    @Test
    fun matchingReadsTooFarApart_areNotAccepted() {
        assertTrue(feed("ABC1234", "ABD1234", "ABE1234", "ABC1234").isEmpty())
    }

    /** 讀到後持續在畫面：只算一次 */
    @Test
    fun plateStayingInView_isCountedOnce() {
        assertEquals(1, feed(*Array(20) { "ABC1234" }).size)
        assertTrue(voter.flush().results.isEmpty())
    }

    /** 同畫面兩台：各自判定 */
    @Test
    fun twoPlatesInFrame_areJudgedSeparately() {
        vote(0, listOf(read("ABC1234", left), read("XYZ5678", right)))
        val results = vote(100, listOf(read("XYZ5678", right), read("ABC1234", left)))
        assertEquals(setOf("ABC1234", "XYZ5678"), results.map { it.plate }.toSet())
    }

    /** 位置跳很遠但讀值相同：仍算同一台 */
    @Test
    fun sameReadingFarAway_isSameTrack() {
        vote(0, listOf(read("ABC1234", left)))
        assertEquals("ABC1234", vote(200, listOf(read("ABC1234", right))).single().plate)
        assertTrue(voter.flush().results.isEmpty())
    }

    /** 沒有空檔接連掃過多台：每台都判定讀到 */
    @Test
    fun consecutivePlatesWithoutGap_areAllAccepted() {
        val results = feed("ABC1234", "ABC1234", "XYZ5678", "XYZ5678", "KLM0001", "KLM0001")
        assertEquals(listOf("ABC1234", "XYZ5678", "KLM0001"), results.map { it.plate })
    }

    /** 移開後再對準同一車牌：判定重複 */
    @Test
    fun returningToSamePlate_isDuplicate() {
        feed("ABC1234", "ABC1234")
        val again = feed("ABC1234", "ABC1234", startMillis = 2000).single()
        assertEquals(TrackStatus.DUPLICATE, again.status)
    }

    /** 只讀到一次就離開：判定樣本不足 */
    @Test
    fun singleRead_isTooFewSamples() {
        feed("ABC1234")
        val result = vote(1000, emptyList()).single()
        assertEquals(TrackStatus.TOO_FEW_SAMPLES, result.status)
    }

    /** 中斷未超過門檻：仍是同一台 */
    @Test
    fun shortGap_keepsSameTrack() {
        feed("ABC1234")
        assertTrue(vote(300, emptyList()).isEmpty())
        assertEquals(TrackStatus.ACCEPTED, vote(500, listOf(read("ABC1234"))).single().status)
    }

    /** 手機慢到每幀超過 0.5 秒：仍要讀得到，否則永遠不會響 */
    @Test
    fun slowFrames_areStillAccepted() {
        listOf(0L, 1200L).forEach { vote(it, emptyList()) }
        assertTrue(vote(2400, listOf(read("ABC1234"))).isEmpty())
        assertEquals(TrackStatus.ACCEPTED, vote(3600, listOf(read("ABC1234"))).single().status)
    }

    /** 手機慢時，下一幀同位置可能已經是另一台：不可混在一起投票 */
    @Test
    fun slowFrames_doNotMergeDifferentPlatesAtSamePosition() {
        listOf(0L, 1200L).forEach { vote(it, emptyList()) }
        vote(2400, listOf(read("ABC1234")))
        val results = vote(3600, listOf(read("XYZ5678"))) + vote(4800, listOf(read("XYZ5678"))) + voter.flush().results
        assertEquals(TrackStatus.ACCEPTED, results.single { it.plate == "XYZ5678" }.status)
        assertEquals(TrackStatus.TOO_FEW_SAMPLES, results.single { it.plate == "ABC1234" }.status)
    }

    /** 一直讀不一致：結束時判定不一致 */
    @Test
    fun inconsistentReads_areLowAgreement() {
        feed("ABC1234", "ABD1234", "ABE1234")
        assertEquals(TrackStatus.LOW_AGREEMENT, voter.flush().results.single().status)
    }

    /** 讀出的字都不符合車牌格式（非標準車牌、雜物）：不產生結果 */
    @Test
    fun unknownFormat_givesNoResult() {
        assertTrue(feed(null, null).isEmpty())
        assertTrue(voter.flush().results.isEmpty())
    }

    /** 已經讀到過的車牌又閃過一次：不必再人工確認 */
    @Test
    fun singleReadOfAcceptedPlate_givesNoResult() {
        feed("ABC1234", "ABC1234")
        feed("ABC1234", startMillis = 2000)
        assertTrue(voter.flush().results.isEmpty())
    }

    /** 緊接在讀到的車後面、只讀到一次的另一台：不可消失，要留給人工確認 */
    @Test
    fun singleReadRightAfterAcceptedPlate_isPending() {
        feed("ABC1234", "ABC1234", "XYZ5678")
        val result = voter.flush().results.single()
        assertEquals("XYZ5678", result.plate)
        assertEquals(TrackStatus.TOO_FEW_SAMPLES, result.status)
    }

    /** 接連兩台都只讀到一次：各留一筆 */
    @Test
    fun differentPlatesReadOnce_areAllPending() {
        feed("ABC1234", "XYZ5678")
        assertEquals(setOf("ABC1234", "XYZ5678"), voter.flush().results.map { it.plate }.toSet())
    }

    /** 和讀到的車只差一兩個字：是同一台的誤讀，不必人工確認 */
    @Test
    fun misreadOfAcceptedPlate_givesNoResult() {
        feed("ABC1234", "ABC1234", "ABD1284", "ABC123")
        assertTrue(voter.flush().results.isEmpty())
    }

    /** 分數比之前高的那一幀才是最清楚的 */
    @Test
    fun best_reportsOnlyImprovedReads() {
        val best = listOf(1f, 3f, 2f, 4f).mapIndexed { i, score ->
            voter.onFrame(i * 100L, listOf(read("ABC1234", score = score))).best.size
        }
        assertEquals(listOf(1, 1, 0, 1), best)
    }

    /** 每個讀值各自挑最清楚的一幀：照片要對得上讀值 */
    @Test
    fun best_isKeptPerReading() {
        voter.onFrame(0, listOf(read("ABC1234", score = 9f)))
        val best = voter.onFrame(100, listOf(read("XYZ5678", score = 1f))).best.single()
        assertEquals("XYZ5678", best.text)
        assertEquals(0, best.readIndex)
    }

    /** 離開畫面的車牌要回報，不論有沒有讀到；結果與最清楚的一幀用同一個編號 */
    @Test
    fun ended_reportsTracksThatLeft() {
        val id = voter.onFrame(0, listOf(read("ABC1234"))).best.single().trackId
        assertEquals(id, voter.onFrame(100, listOf(read("ABC1234"))).results.single().trackId)
        assertEquals(listOf(id), voter.onFrame(1000, emptyList()).ended)
    }
}
