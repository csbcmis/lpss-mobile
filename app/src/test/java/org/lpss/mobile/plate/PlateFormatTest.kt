package org.lpss.mobile.plate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlateFormatTest {

    // ── normalize ──────────────────────────────────────────

    /** 去分隔符與空白並轉大寫 */
    @Test
    fun normalize_removesSeparatorsAndUppercases() {
        assertEquals("ABC1234", PlateFormat.normalize(" abc-1234 "))
    }

    /** I與O轉成1與0 */
    @Test
    fun normalize_convertsIAndOToDigits() {
        // 台灣車牌不用 I、O，OCR 讀到一律是 1、0 的誤判
        assertEquals("Z10100", PlateFormat.normalize("ZI0I0O"))
    }

    /** 不轉換Q與D */
    @Test
    fun normalize_keepsQAndD() {
        // Q、D 是車牌合法字母，不能轉成 0
        assertEquals("QD1234", PlateFormat.normalize("QD-1234"))
    }

    /** 保留開頭的軍字 */
    @Test
    fun normalize_keepsLeadingMilitaryPrefix() {
        assertEquals("軍C12345", PlateFormat.normalize("軍C-12345"))
    }

    /** 其他位置的中文去掉 */
    @Test
    fun normalize_dropsOtherChinese() {
        assertEquals("ABC1234", PlateFormat.normalize("ABC-1234 臺灣"))
    }

    /** 沒有英數回傳空字串 */
    @Test
    fun normalize_returnsEmptyWithoutAlphanumerics() {
        assertEquals("", PlateFormat.normalize("— 臺灣 —"))
    }

    // ── isKnownFormat ─────────────────────────────────────

    /** 各種登記格式都接受 */
    @Test
    fun isKnownFormat_acceptsRegisteredFormats() {
        val plates = listOf(
            "軍A12345", // 軍用牌
            "ABC1234",  // 汽車 2012 年起
            "123ABC",   // 機車
            "ABC123",   // 機車
            "AB1234",   // 汽車舊制
            "1234AB",   // 汽車舊制
            "A1B234",   // 英數交錯
            "1234A5",
            "A12345",
            "1AB234",
            "1A2345",
            "123AB",
            "123A4",
            "AB123",    // 機車舊制
            "A1234",
            "AB12345",
        )
        for (p in plates) assertTrue("應接受 $p", PlateFormat.isKnownFormat(p))
    }

    /** 不在表內的型式拒絕 */
    @Test
    fun isKnownFormat_rejectsUnlistedFormats() {
        val plates = listOf(
            "",
            "1234",       // 太短
            "ABC",
            "ABCD1234",   // 太長
            "A1B2C3",     // 不在表內的交錯
            "12345678",
        )
        for (p in plates) assertFalse("應拒絕 $p", PlateFormat.isKnownFormat(p))
    }

    // ── candidates ────────────────────────────────────────

    /** 只回傳正規化後符合格式的行並去重複 */
    @Test
    fun candidates_returnsDistinctKnownFormats() {
        val lines = listOf("臺灣省", "abc-1234", "ABC 1234", "電話 07-1234567", "RAA-OO12")
        assertEquals(listOf("ABC1234", "RAA0012"), PlateFormat.candidates(lines))
    }
}
