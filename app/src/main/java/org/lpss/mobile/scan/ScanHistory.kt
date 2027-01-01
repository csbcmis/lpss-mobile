package org.lpss.mobile.scan

import android.content.Context
import android.util.Log
import org.lpss.mobile.TAG
import org.lpss.mobile.data.EncryptedFile
import org.lpss.mobile.query.PermitCheck
import org.lpss.mobile.query.PermitStatus
import org.lpss.mobile.query.toCertificate
import org.lpss.mobile.query.toJson
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** 一台車的盤查紀錄。[photo] 是同資料夾的照片檔名，沒存成是 null；[check] 是當時的車證結果，手機上沒有車證資料是 null。 */
data class ScanRecord(
    val id: String,
    val plate: String,
    val confirmed: Boolean,
    val wallMillis: Long,
    val photo: String?,
    val check: PermitCheck?,
)

class HistoryEntry(val record: ScanRecord, val photo: File?)

/**
 * 一次盤查的紀錄，和照片放同一個資料夾，每次變動整份加密重寫，App 突然被關掉也不會少。
 * 不是執行緒安全的，要在同一條背景執行緒呼叫；存檔失敗只記 log，不中斷盤查。
 */
class ScanRecords(private val folder: File, private val open: (File) -> EncryptedFile = { EncryptedFile(it) }) {

    private val records = mutableListOf<ScanRecord>()

    /** 已經移除、照片還不能刪的：還沒存成，磁碟上的舊紀錄仍指向它 */
    private val replaced = mutableListOf<ScanRecord>()

    /** 加一筆，並移除同車牌先前的待確認。回傳可以刪照片的（由呼叫端刪）；沒存成時留到下次存成才回傳。 */
    fun add(record: ScanRecord): List<ScanRecord> {
        val old = records.filter { it.plate == record.plate && !it.confirmed }
        records -= old.toSet()
        records += record
        replaced += old
        if (!save()) return emptyList()
        return replaced.toList().also { replaced.clear() }
    }

    /**
     * 補上掃到時手機還沒有車證資料的（登入後要幾秒才載入完）。
     * 已經有結果的不動：歷史紀錄要保留盤查當時的結果。
     */
    fun fillMissingChecks(check: (String) -> PermitCheck?) {
        val filled = records.map { if (it.check == null) it.copy(check = check(it.plate)) else it }
        if (filled == records) return
        Log.i(TAG, "補上車證結果：${filled.zip(records).count { (new, old) -> new != old }} 筆")
        records.clear()
        records += filled
        save()
    }

    /** 回傳有沒有存成。 */
    private fun save(): Boolean = try {
        folder.mkdirs()
        open(File(folder, RECORDS_FILE)).save(JSONArray(records.map { it.toJson() }).toString().toByteArray())
        true
    } catch (e: IOException) {
        Log.e(TAG, "存盤查紀錄失敗：${folder.name}", e)
        false
    } catch (e: GeneralSecurityException) {
        Log.e(TAG, "加密盤查紀錄失敗：${folder.name}", e)
        false
    }
}

/** 手機上歷次的盤查紀錄與照片；[root] 底下一次盤查一個資料夾（`yyyyMMdd_HHmmss`）。有檔案 IO，要在背景執行緒呼叫。 */
class ScanHistory(private val root: File, private val open: (File) -> EncryptedFile = { EncryptedFile(it) }) {

    /** 所有紀錄，新的在前。讀不出來的那次盤查跳過。 */
    fun load(): List<HistoryEntry> = sessions().flatMap { folder ->
        read(folder).map { record -> HistoryEntry(record, record.photo?.let { File(folder, it) }) }
    }.sortedByDescending { it.record.wallMillis }

    /** 刪掉超過 [KEEP_DAYS] 天的盤查，連同照片。 */
    fun purge(today: LocalDate) {
        val oldest = today.minusDays(KEEP_DAYS)
        sessions().filter { dateOf(it)?.isBefore(oldest) == true }.forEach {
            if (it.deleteRecursively()) Log.i(TAG, "刪除過期的盤查紀錄：${it.name}") else Log.w(TAG, "刪除過期的盤查紀錄失敗：${it.name}")
        }
    }

    private fun sessions(): List<File> = root.listFiles { file -> file.isDirectory }.orEmpty().toList()

    private fun dateOf(folder: File): LocalDate? = try {
        LocalDate.parse(folder.name.substringBefore('_'), DateTimeFormatter.BASIC_ISO_DATE)
    } catch (_: DateTimeParseException) {
        null
    }

    internal fun read(folder: File): List<ScanRecord> = try {
        open(File(folder, RECORDS_FILE)).load()?.let { plain ->
            val array = JSONArray(String(plain))
            List(array.length()) { array.getJSONObject(it).toRecord() }
        }.orEmpty()
    } catch (e: IOException) {
        Log.e(TAG, "讀取盤查紀錄失敗：${folder.name}", e)
        emptyList()
    } catch (e: GeneralSecurityException) {
        Log.e(TAG, "解密盤查紀錄失敗：${folder.name}", e)
        emptyList()
    } catch (e: JSONException) {
        Log.e(TAG, "盤查紀錄格式不對：${folder.name}", e)
        emptyList()
    }

    companion object {
        const val KEEP_DAYS = 7L

        /** 放在不備份的內部空間，不放 cache：手機空間不足時系統會自己清掉 cache */
        fun rootOf(context: Context) = File(context.noBackupFilesDir, "photos")
    }
}

private const val RECORDS_FILE = "records.bin"

private fun ScanRecord.toJson() = JSONObject()
    .put("id", id)
    .put("plate", plate)
    .put("confirmed", confirmed)
    .put("time", wallMillis)
    .putOpt("photo", photo)
    .putOpt("permit", check?.status?.name)
    .put("certificates", JSONArray(check?.certificates.orEmpty().map { it.toJson() }))

private fun JSONObject.toRecord(): ScanRecord {
    val certificates = getJSONArray("certificates")
    val status = PermitStatus.entries.firstOrNull { it.name == optString("permit") }
    return ScanRecord(
        id = getString("id"),
        plate = getString("plate"),
        confirmed = getBoolean("confirmed"),
        wallMillis = getLong("time"),
        photo = if (has("photo")) getString("photo") else null,
        check = status?.let { PermitCheck(it, List(certificates.length()) { i -> certificates.getJSONObject(i).toCertificate() }) },
    )
}
