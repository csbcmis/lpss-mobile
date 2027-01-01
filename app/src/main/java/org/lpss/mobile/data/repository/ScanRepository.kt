package org.lpss.mobile.data.repository

import android.util.Log
import org.lpss.mobile.TAG
import org.lpss.mobile.core.database.*
import org.lpss.mobile.query.PermitCheck
import org.lpss.mobile.scan.*
import dagger.Lazy
import java.io.File
import java.time.LocalDate
import java.util.concurrent.Callable
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ScanRepository @Inject constructor(private val database: Lazy<LpssDatabase>, private val root: File) {
    val photos = File(root, "photos")

    @Synchronized
    fun prepare() {
        try {
            val db = database.get()
            val today = LocalDate.now()
            db.history().purge(today.minusDays(ScanHistory.KEEP_DAYS).toEpochDay())
            ScanHistory(photos).purge(today)
            DatabaseMigration(db, root).history(photos)
        } catch (e: Exception) {
            Log.e(TAG, "盤查紀錄初始化失敗", e)
        }
    }

    fun history(): List<HistoryEntry> = try {
        database.get().history().history().map {
            HistoryEntry(it.model(), it.row.photo?.let { name -> File(File(photos, it.row.session), name) })
        }
    } catch (e: Exception) {
        Log.e(TAG, "讀取盤查紀錄失敗", e)
        emptyList()
    }

    /** 交易提交後才交還可刪除的舊照片。 */
    fun add(session: String, record: ScanRecord): List<RecordRow> = try {
        val db = database.get()
        db.runInTransaction(Callable {
            val dao = db.history()
            dao.start(sessionRow(session))
            val old = dao.pending(session, record.plate)
            dao.remove(old)
            dao.insertRecord(session, record)
            old
        })
    } catch (e: Exception) {
        Log.e(TAG, "儲存盤查紀錄失敗", e)
        emptyList()
    }

    fun fillMissing(session: String, check: (String) -> PermitCheck?) {
        try {
            val db = database.get()
            db.runInTransaction {
                val dao = db.history()
                for (row in dao.missing(session)) {
                    val found = check(row.plate) ?: continue
                    dao.update(row.copy(status = found.status.name))
                    dao.saveCheck(row.rowId, found)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "補齊盤查結果失敗", e)
        }
    }
}
