package org.lpss.mobile.plate

import org.junit.Assert.assertEquals
import org.junit.Test

class CtcDecoderTest {

    /** 索引 0＝blank、1=A、2=1、3=漢（不可能出現在車牌）、4=軍、5=空白 */
    private val decoder = CtcDecoder(listOf("A", "1", "漢", "軍"))

    /** 每個時間步給「索引 to 機率」，其餘為 0。 */
    private fun probs(vararg steps: Pair<Int, Float>) =
        FloatArray(steps.size * 6).also { a -> steps.forEachIndexed { t, (i, p) -> a[t * 6 + i] = p } }

    /** 連續相同合併：被blank隔開算兩個字 */
    @Test
    fun decode_mergesRepeatsUnlessSeparatedByBlank() {
        assertEquals("AA1", decoder.decode(probs(1 to 1f, 1 to 1f, 0 to 1f, 1 to 1f, 2 to 1f)).first)
    }

    /** 不可能的字元不參與選擇 */
    @Test
    fun decode_ignoresImpossibleCharacters() {
        val p = probs(3 to 0.9f)
        p[1] = 0.1f
        assertEquals("A", decoder.decode(p).first)
    }

    /** 軍字可以讀出 */
    @Test
    fun decode_readsMilitaryPrefix() {
        assertEquals("軍A", decoder.decode(probs(4 to 1f, 1 to 1f)).first)
    }

    /** 信心值只平均輸出的字元 */
    @Test
    fun decode_confidenceAveragesEmittedCharactersOnly() {
        assertEquals(0.7f, decoder.decode(probs(1 to 0.8f, 0 to 0.1f, 2 to 0.6f)).second, 1e-6f)
    }

    /** 全是blank：回傳空字串 */
    @Test
    fun decode_allBlankReturnsEmpty() {
        assertEquals("" to 0f, decoder.decode(probs(0 to 1f, 0 to 1f)))
    }
}
