package org.lpss.mobile.sync

import android.util.Log
import org.lpss.mobile.TAG
import org.lpss.mobile.data.ServerException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException

data class SyncLogEntry(val time: Long, val text: String)

/**
 * 同步紀錄，留最近 [MAX_ENTRIES] 筆。每行「時間（毫秒）、Tab、內容」。
 * **沒有加密**，只能寫筆數與失敗原因，不可寫個資。在主執行緒使用。
 */
class SyncLog(private val file: File) {

    private val _entries = MutableStateFlow(read())

    /** 新的在前 */
    val entries: StateFlow<List<SyncLogEntry>> = _entries.asStateFlow()

    fun add(time: Long, text: String) {
        _entries.value = (listOf(SyncLogEntry(time, text.replace('\n', ' '))) + _entries.value).take(MAX_ENTRIES)
        try {
            file.writeText(_entries.value.joinToString("") { "${it.time}\t${it.text}\n" })
        } catch (e: IOException) {
            Log.w(TAG, "存同步紀錄失敗", e)
        }
    }

    private fun read(): List<SyncLogEntry> = try {
        if (!file.exists()) emptyList()
        else file.readLines().mapNotNull { line ->
            val time = line.substringBefore('\t').toLongOrNull() ?: return@mapNotNull null
            SyncLogEntry(time, line.substringAfter('\t'))
        }
    } catch (e: IOException) {
        Log.w(TAG, "讀同步紀錄失敗", e)
        emptyList()
    }

    companion object {
        const val MAX_ENTRIES = 50
    }
}

/** 同步失敗給使用者看的原因：分得出是網路不通還是伺服器有問題。 */
fun syncErrorText(e: Exception): String = when (e) {
    is ServerException -> e.message.orEmpty()
    is android.database.SQLException, is GeneralSecurityException -> "存檔失敗"
    else -> "連不上伺服器"
}
