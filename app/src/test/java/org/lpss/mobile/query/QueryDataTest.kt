package org.lpss.mobile.query

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class QueryDataTest {

    private val today = LocalDate.of(2026, 12, 29)

    private fun certificate(
        plate: String, vehicleType: String = "汽車", personId: String = "A00001", permitNo: String = "", expiry: String = "",
    ) = Certificate(plate, vehicleType, "一般員工", personId, "黃〇明", "測試課", "在職", permitNo, "115", "", "", expiry, "")

    private fun contractor(personId: String) = Contractor(personId, "黃〇明", "測試廠商", "長約", "在職", "2026-12-31", "", "", emptyList())

    private val all = listOf(
        certificate("ABC1234"),
        certificate("XYZ1234", vehicleType = "機車", personId = "******6789", permitNo = "M0012"),
        certificate("ZI0000"),
        certificate("AAA5678", vehicleType = "", personId = ""),
    )

    private fun plates(input: String) = searchCertificates(all, input).map { it.plate }

    /** 後端 `GET api/app/certificates` 的格式 */
    @Test
    fun parsesCertificates() {
        val json = """[{"plate":"ABC1234","vehicleType":"汽車","personType":"一般員工","personId":"A00001","name":"黃〇明",
            "unit":"測試課","employment":"在職","permitNo":"","year":"115","startDate":"","endDate":"","expiry":"2028-12-31","remark":""}]"""
        assertEquals(listOf(certificate("ABC1234", expiry = "2028-12-31")), parseCertificates(json.reader()))
    }

    /** 後端 `GET api/app/contractors` 的格式 */
    @Test
    fun parsesContractors() {
        val json = """[{"personId":"******6789","name":"黃〇明","vendor":"測試廠商","kind":"長約","employment":"在職",
            "contractEnd":"2026-12-31","applyStart":"","applyEnd":"","bans":[{"start":"2026-01-01","end":""}]}]"""
        assertEquals(listOf(contractor("******6789").copy(bans = listOf(Ban("2026-01-01", "")))), parseContractors(json.reader()))
    }

    /** 空的或缺欄位都不可拿去取代手機上的資料 */
    @Test
    fun emptyOrUnexpectedContentIsRejected() {
        listOf("", "[]", "{}", "[1]", "<html></html>", """[{"plate":"ABC1234"}]""").forEach {
            assertThrows(it, JSONException::class.java) { parseCertificates(it.reader()) }
            assertThrows(it, JSONException::class.java) { parseContractors(it.reader()) }
        }
    }

    /** 傳到一半斷線的不可當成完整資料 */
    @Test
    fun truncatedContentIsRejected() {
        val item = """{"plate":"A","vehicleType":"","personType":"","personId":"","name":"","unit":"","employment":"","permitNo":"","year":"","startDate":"","endDate":"","expiry":"","remark":""}"""
        assertEquals(2, parseCertificates("[$item, $item]".reader()).size)
        listOf("[$item", "[$item,", "[$item $item]").forEach {
            assertThrows(it, JSONException::class.java) { parseCertificates(it.reader()) }
        }
    }

    /** 到期日當天仍有效，隔天才過期；沒有到期日不過期 */
    @Test
    fun certificateExpiresAfterItsLastDay() {
        assertFalse(certificate("A", expiry = "2026-12-29").isExpired(today))
        assertTrue(certificate("A", expiry = "2026-12-28").isExpired(today))
        assertFalse(certificate("A", expiry = "").isExpired(today))
    }

    /** 黑名單沒有迄日或看不懂時，一律當作仍在禁止中 */
    @Test
    fun banIsActiveUnlessItsEndHasPassed() {
        assertTrue(Ban("2026-01-01", "2026-12-29").isActive(today))
        assertFalse(Ban("2025-01-01", "2026-12-28").isActive(today))
        assertTrue(Ban("2025-01-01", "").isActive(today))
        assertTrue(Ban("2025-01-01", "永久").isActive(today))
    }

    /** 還沒開始的不算禁止中，也不是「曾列」；起日看不懂就當作已經開始 */
    @Test
    fun banIsNotActiveBeforeItStarts() {
        assertFalse(Ban("2026-12-30", "2027-03-01").isActive(today))
        assertTrue(Ban("2026-12-30", "2027-03-01").isUpcoming(today))
        assertTrue(Ban("2026-12-29", "").isActive(today))
        assertFalse(Ban("2026-12-29", "").isUpcoming(today))
        assertTrue(Ban("", "").isActive(today))
    }

    /** 部分符合，依車號由大到小 */
    @Test
    fun findsEveryPlateContainingTheInput() {
        assertEquals(listOf("XYZ1234", "ABC1234"), plates("1234"))
    }

    /** 分隔線、空白、大小寫不影響；I/1、O/0 視為相同 */
    @Test
    fun plateInputIsNormalised() {
        assertEquals(listOf("ABC1234"), plates(" abc-1234 "))
        assertEquals(listOf("ZI0000"), plates("Z1000O"))
    }

    /** 不用先選查什麼：車號、車證號、工號、身分證末 4 碼任一個符合就列出 */
    @Test
    fun findsByPermitOrPerson() {
        assertEquals(listOf("XYZ1234"), plates("m001"))
        assertEquals(listOf("ZI0000", "ABC1234"), plates("a00001"))
        assertEquals(listOf("XYZ1234"), plates("6789"))
    }

    /** 同時符合時，車號符合的排前面 */
    @Test
    fun plateMatchesComeFirst() {
        val mixed = listOf(certificate("ZZZ0001", permitNo = "5678"), certificate("AAA5678"), certificate("YYY0002", personId = "******5678"))
        assertEquals(listOf("AAA5678", "ZZZ0001", "YYY0002"), searchCertificates(mixed, "5678").map { it.plate })
    }

    /** 習慣輸入整個身分證號也要查得到：手機上只有末 4 碼 */
    @Test
    fun fullIdFallsBackToLastFourDigits() {
        assertEquals(listOf("XYZ1234"), plates("A123456789"))
        assertEquals(1, searchContractors(listOf(contractor("******6789")), "A123456789").size)
    }

    /** 空白輸入不可列出全部資料 */
    @Test
    fun blankInputFindsNothing() {
        assertEquals(emptyList<String>(), plates(" - "))
        assertEquals(0, searchContractors(listOf(contractor("******6789")), " ").size)
    }

    @Test
    fun findsContractorsByLastDigits() {
        val people = listOf(contractor("******6789"), contractor("******1234"), contractor("****6789"))
        assertEquals(listOf("****6789", "******6789").toSet(), searchContractors(people, "6789").map { it.personId }.toSet())
    }

    /** 同步後，開著的明細要換成同一筆的新內容；不在了或分不出是哪一筆就是 null，不可顯示成別人的 */
    @Test
    fun openedDetailFollowsNewData() {
        val old = certificate("ABC1234", expiry = "2028-12-31")
        val updated = old.copy(expiry = "2025-12-31")
        assertEquals(updated, listOf(certificate("XYZ5678"), updated).latestOf(old))
        assertNull(listOf(certificate("XYZ5678")).latestOf(old))
        assertNull(listOf(updated, old.copy(remark = "另一張")).latestOf(old))
        assertEquals(old, listOf(updated, old).latestOf(old))

        val person = contractor("******6789")
        val banned = person.copy(bans = listOf(Ban("2026-01-01", "")))
        assertEquals(banned, listOf(contractor("******1111"), banned).latestOf(person))
        assertNull(listOf(contractor("******1111")).latestOf(person))
    }
}
