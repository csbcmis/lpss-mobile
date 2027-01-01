package org.lpss.mobile.scan

import org.lpss.mobile.data.EncryptedFile
import org.lpss.mobile.query.Certificate
import org.lpss.mobile.query.PermitCheck
import org.lpss.mobile.query.PermitStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.GeneralSecurityException
import java.time.LocalDate
import javax.crypto.KeyGenerator

class ScanHistoryTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val open = { file: File -> EncryptedFile(file) { key } }
    private val history by lazy { ScanHistory(folder.root, open) }

    private fun session(name: String) = File(folder.root, name)
    private fun records(name: String) = ScanRecords(session(name), open)

    private val certificate =
        Certificate("ABC1234", "汽車", "一般員工", "A00001", "黃〇明", "測試課", "在職", "B1", "115", "", "", "2028-12-31", "註解")
    private val valid = PermitCheck(PermitStatus.VALID, listOf(certificate))

    private fun record(id: String, plate: String, confirmed: Boolean = true, millis: Long = 1, check: PermitCheck? = null) =
        ScanRecord(id, plate, confirmed, millis, "$id.bin", check)

    /** 之後調閱要看得到當時的車證結果，不受車證資料更新影響 */
    @Test
    fun recordsAreKeptWithTheirPermitResult() {
        val saved = record("1", "ABC1234", check = valid)
        records("20261230_080000").add(saved)
        val entry = history.load().single()
        assertEquals(saved, entry.record)
        assertEquals(File(session("20261230_080000"), "1.bin"), entry.photo)
    }

    /** 沒照片、沒車證資料、讀不出車號都要存得起來 */
    @Test
    fun recordsWithoutPhotoOrPermitAreKept() {
        val saved = listOf(
            ScanRecord("1", "ABC1234", false, 2, null, null),
            ScanRecord("2", "XYZ5678", true, 1, null, PermitCheck(PermitStatus.NOT_FOUND, emptyList())),
        )
        records("20261230_080000").run { saved.forEach { add(it) } }
        assertEquals(saved, history.load().map { it.record })
    }

    /** 各次盤查合在一起，新的在前 */
    @Test
    fun allSessionsAreListedNewestFirst() {
        records("20261229_080000").run { add(record("1", "AAA1111", millis = 10)); add(record("2", "BBB2222", millis = 30)) }
        records("20261230_080000").add(record("1", "CCC3333", millis = 20))
        assertEquals(listOf("BBB2222", "CCC3333", "AAA1111"), history.load().map { it.record.plate })
    }

    /** 同車牌的待確認只留最新一筆；正式讀到就不留 */
    @Test
    fun onlyOnePendingRecordPerPlate() {
        val records = records("20261230_080000")
        assertTrue(records.add(record("1", "ABC1234", confirmed = false)).isEmpty())
        records.add(record("2", "XYZ5678", confirmed = false))
        assertEquals(listOf("1"), records.add(record("3", "ABC1234", confirmed = false)).map { it.id })
        assertEquals(listOf("3"), records.add(record("4", "ABC1234")).map { it.id })
        assertEquals(setOf("2", "4"), history.load().map { it.record.id }.toSet())
    }

    /** 盤查中下載到新的車證資料：已有結果的要保留當時的，只補當時手機上還沒有車證資料的 */
    @Test
    fun onlyFillsMissingPermitResults() {
        val notFound = PermitCheck(PermitStatus.NOT_FOUND, emptyList())
        val records = records("20261230_080000")
        records.add(record("1", "ABC1234", millis = 2, check = notFound))
        records.add(record("2", "XYZ5678", millis = 1, check = null))
        records.fillMissingChecks { valid }
        assertEquals(listOf(notFound, valid), history.load().map { it.record.check })
    }

    /** 沒存成時磁碟上還是舊紀錄，照片不可刪；之後存成了才交給呼叫端刪 */
    @Test
    fun replacedRecordIsReturnedOnlyAfterSaved() {
        var broken = false
        val records = ScanRecords(session("20261230_080000")) { file ->
            EncryptedFile(file) { if (broken) throw GeneralSecurityException("測試：存不了") else key }
        }
        records.add(record("1", "ABC1234", confirmed = false))
        broken = true
        assertTrue(records.add(record("2", "ABC1234")).isEmpty())
        assertEquals(listOf("1"), history.load().map { it.record.id })
        broken = false
        assertEquals(listOf("1"), records.add(record("3", "XYZ5678")).map { it.id })
        assertTrue(records.add(record("4", "DEF5678")).isEmpty())
    }

    /** 檔案裡看不到車號 */
    @Test
    fun recordFileIsEncrypted() {
        records("20261230_080000").add(record("1", "ABC1234", check = valid))
        session("20261230_080000").listFiles()!!.forEach {
            assertFalse(String(it.readBytes(), Charsets.ISO_8859_1).contains("ABC1234"))
        }
    }

    /** 壞掉的一次盤查不可讓其他的都看不到；舊版只有照片沒有紀錄檔 */
    @Test
    fun damagedSessionIsSkipped() {
        records("20261230_080000").add(record("1", "ABC1234"))
        records("20261229_080000").add(record("1", "XYZ5678"))
        session("20261229_080000").listFiles()!!.forEach { it.writeBytes(byteArrayOf(1, 2, 3)) }
        session("20261228_080000").mkdirs()
        assertEquals(listOf("ABC1234"), history.load().map { it.record.plate })
    }

    /** 超過 7 天的連同照片刪掉，剛好 7 天的還在；不認得的資料夾不動 */
    @Test
    fun oldSessionsArePurged() {
        listOf("20261222_235959", "20261223_000000", "20261230_080000", "other").forEach {
            session(it).mkdirs()
            File(session(it), "photo.bin").writeText("x")
        }
        history.purge(LocalDate.of(2026, 12, 30))
        assertEquals(setOf("20261223_000000", "20261230_080000", "other"), folder.root.list()!!.toSet())
    }

    /** 還沒盤查過，資料夾不存在 */
    @Test
    fun missingFolderIsEmpty() {
        val none = ScanHistory(File(folder.root, "none"), open)
        none.purge(LocalDate.of(2026, 12, 30))
        assertTrue(none.load().isEmpty())
    }
}
