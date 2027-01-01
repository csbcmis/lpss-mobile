package org.lpss.mobile.query

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class PermitIndexTest {

    private val today = LocalDate.of(2026, 12, 29)

    private fun certificate(plate: String, expiry: String = "") =
        Certificate(plate, "汽車", "一般員工", "A00001", "黃〇明", "測試課", "在職", "", "115", "", "", expiry, "")

    private val valid = certificate("ABC1234", "2026-12-29")
    private val expired = certificate("ABC1234", "2026-12-28")

    private fun check(plate: String, vararg all: Certificate) = PermitIndex(all.toList()).check(plate, today)

    @Test
    fun tellsValidExpiredAndMissing() {
        assertEquals(PermitCheck(PermitStatus.VALID, listOf(valid)), check("ABC1234", valid))
        assertEquals(PermitCheck(PermitStatus.EXPIRED, listOf(expired)), check("ABC1234", expired))
        assertEquals(PermitCheck(PermitStatus.NOT_FOUND, emptyList()), check("XYZ5678", valid))
    }

    /** 同一車號有多張車證，有一張有效就算有車證，有效的排前面 */
    @Test
    fun oneValidCertificateIsEnough() {
        assertEquals(PermitCheck(PermitStatus.VALID, listOf(valid, expired)), check("ABC1234", expired, valid))
    }

    /** 盤查要整個車號相同，不像查詢頁可以部分符合 */
    @Test
    fun partOfPlateDoesNotMatch() {
        assertEquals(PermitStatus.NOT_FOUND, check("1234", valid)?.status)
        assertEquals(PermitStatus.NOT_FOUND, check("ABC12345", valid)?.status)
    }

    /** I/1、O/0、分隔線視為相同 */
    @Test
    fun similarLettersMatch() {
        assertEquals(PermitStatus.VALID, check("Z1000O", certificate("ZI-0000"))?.status)
    }

    /** 讀不出車號就沒有結果，也不可對到車號空白的車證 */
    @Test
    fun unreadablePlateHasNoResult() {
        assertNull(check("", certificate("")))
    }
}
