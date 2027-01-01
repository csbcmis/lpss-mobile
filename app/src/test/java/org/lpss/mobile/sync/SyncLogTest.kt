package org.lpss.mobile.sync

import org.lpss.mobile.data.ServerException
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException

class SyncLogTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** 新的在前，App 重開後還在 */
    @Test
    fun entriesSurviveRestartNewestFirst() {
        val file = File(folder.root, "sync.log")
        SyncLog(file).run { add(1, "第一筆"); add(2, "第二筆\n換行") }
        assertEquals(listOf(SyncLogEntry(2, "第二筆 換行"), SyncLogEntry(1, "第一筆")), SyncLog(file).entries.value)
    }

    /** 只留最近 50 筆 */
    @Test
    fun keepsLatestFiftyEntries() {
        val file = File(folder.root, "sync.log")
        SyncLog(file).run { repeat(60) { add(it.toLong(), "x") } }
        val times = SyncLog(file).entries.value.map { it.time }
        assertEquals((59L downTo 10L).toList(), times)
    }

    /** 檔案內容壞掉的行略過，不可讓 App 開不起來 */
    @Test
    fun brokenLinesAreSkipped() {
        val file = File(folder.root, "sync.log").apply { writeText("壞掉\n5\t正常\nabc\tx\n") }
        assertEquals(listOf(SyncLogEntry(5, "正常")), SyncLog(file).entries.value)
    }

    /** 伺服器有回應時要看得到是哪一台、什麼代碼，才分得出是網路問題還是伺服器問題 */
    @Test
    fun errorTextTellsServerErrorFromConnectionError() {
        assertEquals("LPSS 回應 503", syncErrorText(ServerException("LPSS 回應 503")))
        assertEquals("連不上伺服器", syncErrorText(IOException("timeout")))
        assertEquals("存檔失敗", syncErrorText(GeneralSecurityException()))
    }
}
