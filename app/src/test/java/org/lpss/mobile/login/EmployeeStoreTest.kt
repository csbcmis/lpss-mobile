package org.lpss.mobile.login

import org.lpss.mobile.data.EncryptedFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator

class EmployeeStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var file: File
    private lateinit var store: EmployeeStore
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private val roster = Roster(
        savedAt = 1_798_000_000_000,
        employees = listOf(
            Employee("TEST01", "測試警衛", "04A1B2C3"),
            Employee("TEST02", "沒有卡號", ""),
        ),
    )

    @Before
    fun setUp() {
        file = File(folder.root, "employees.bin")
        store = EmployeeStore(EncryptedFile(file) { key })
    }

    /** 存進去再讀出來要一模一樣（含中文與更新時間） */
    @Test
    fun savedRosterCanBeLoaded() {
        store.save(roster)
        assertEquals(roster, store.load())
    }

    /** 再存一次會整份取代：已經沒有權限的人不可留在手機上 */
    @Test
    fun savingAgainReplacesPreviousRoster() {
        store.save(roster)
        val next = Roster(1_798_000_100_000, listOf(Employee("TEST03", "新的人", "11223344")))
        store.save(next)
        assertEquals(next, store.load())
    }

    /** 還沒下載過名單 */
    @Test
    fun loadReturnsNullWhenNothingSaved() {
        assertNull(store.load())
    }

    /** 檔案裡看不到工號、姓名、卡號 */
    @Test
    fun fileDoesNotContainPlainText() {
        store.save(roster)
        val raw = String(file.readBytes(), Charsets.UTF_8)
        listOf("TEST01", "測試警衛", "04A1B2C3").forEach { assertFalse(it, raw.contains(it)) }
    }

    /** 檔案被改過就讀取失敗，不會載入錯的名單 */
    @Test
    fun tamperedFileIsRejected() {
        store.save(roster)
        val bytes = file.readBytes()
        bytes[bytes.size - 20] = (bytes[bytes.size - 20].toInt() xor 1).toByte()
        file.writeBytes(bytes)
        assertThrows(GeneralSecurityException::class.java) { store.load() }
    }

    /** 卡號轉成大寫十六進位、位元組順序不反轉、每個位元組補滿兩位 */
    @Test
    fun cardIdIsUpperCaseHexInOriginalOrder() {
        assertEquals("04A1000F", cardIdOf(byteArrayOf(0x04, 0xA1.toByte(), 0x00, 0x0F)))
    }

    /** 名單的卡號大小寫、前後空白不影響比對（固定長度欄位可能補空白） */
    @Test
    fun findByCardIgnoresCaseAndPadding() {
        val padded = Roster(0, listOf(Employee("TEST01", "測試警衛", "04a1b2c3   ")))
        assertEquals("TEST01", padded.findByCard("04A1B2C3")?.empId)
    }

    @Test
    fun findByCardReturnsNullForUnknownCard() {
        assertNull(roster.findByCard("FFFFFFFF"))
    }

    /** 讀不到卡號時，不可對到名單上沒有卡號的人 */
    @Test
    fun blankCardNeverMatches() {
        assertNull(roster.findByCard(""))
        assertNull(roster.findByCard("  "))
    }

    @Test
    fun findByEmpIdIgnoresCaseAndPadding() {
        assertEquals("測試警衛", roster.findByEmpId(" test01 ")?.name)
        assertNull(roster.findByEmpId("NOBODY"))
    }
}
