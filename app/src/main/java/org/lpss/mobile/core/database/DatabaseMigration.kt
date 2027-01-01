package org.lpss.mobile.core.database

import android.util.Log
import org.lpss.mobile.TAG
import org.lpss.mobile.data.EncryptedFile
import org.lpss.mobile.login.EmployeeStore
import org.lpss.mobile.login.Roster
import org.lpss.mobile.query.*
import org.lpss.mobile.scan.ScanHistory
import org.lpss.mobile.scan.ScanRecord
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal const val EMPLOYEES = "employees"
internal const val VEHICLES = "certificates"
internal const val PEOPLE = "contractors"

/** 每份資料獨立驗證及提交，用同一交易裡的 metadata 或場次列防止重複匯入。 */
internal class DatabaseMigration(private val db: LpssDatabase, private val root: File) {
    private val dao = db.directory()

    fun migrate(source: String) {
        if (dao.metadata(source) != null) return
        val file = File(root, "$source.bin")
        if (!file.exists()) return
        val encrypted = EncryptedFile(file)
        when (source) {
            EMPLOYEES -> EmployeeStore(encrypted).load()?.let { db.replaceEmployees(it) }
            VEHICLES -> QueryStore(encrypted, ::parseCertificates).load()?.let { db.replaceVehicles(it) }
            PEOPLE -> QueryStore(encrypted, ::parseContractors).load()?.let { db.replacePeople(it) }
        }
        Log.i(TAG, "舊資料匯入完成：$source")
    }

    fun history(photos: File) {
        val legacy = ScanHistory(photos)
        val history = db.history()
        for (folder in photos.listFiles().orEmpty()) {
            if (!File(folder, "records.bin").isFile || history.exists(folder.name)) continue
            try {
                val records = legacy.read(folder)
                if (records.isEmpty()) continue
                db.runInTransaction {
                    if (history.start(sessionRow(folder.name)) != -1L) {
                        records.forEach { history.insertRecord(folder.name, it) }
                        check(history.session(folder.name).map { it.model() } == records)
                    }
                }
                Log.i(TAG, "匯入舊盤查 ${records.size} 筆")
            } catch (e: Exception) {
                Log.e(TAG, "舊盤查匯入失敗，保留原始檔", e)
            }
        }
    }
}

internal fun LpssDatabase.replaceEmployees(roster: Roster) = runInTransaction {
    val dao = directory()
    require(roster.employees.isNotEmpty())
    dao.clearEmployees()
    dao.employees(roster.employees.mapIndexed(::EmployeeRow))
    check(dao.employees() == roster.employees)
    dao.put(SyncRow(EMPLOYEES, roster.savedAt, roster.employees.size))
}

internal fun LpssDatabase.replaceVehicles(saved: Saved<Certificate>) = runInTransaction {
    val dao = directory()
    require(saved.items.isNotEmpty())
    dao.clearCertificates()
    var i = 0
    saved.items.chunked(500) { batch -> dao.certificates(batch.map { CertificateRow(i++, it) }) }
    check(dao.certificateCount() == saved.items.size)
    dao.put(SyncRow(VEHICLES, saved.savedAt, i))
}

internal fun LpssDatabase.replacePeople(saved: Saved<Contractor>) = runInTransaction {
    val dao = directory()
    require(saved.items.isNotEmpty())
    dao.clearContractors()
    var i = 0
    saved.items.chunked(500) { batch ->
        val bans = mutableListOf<BanRow>()
        dao.contractors(batch.map { c ->
            val id = i++
            c.bans.forEachIndexed { n, ban -> bans.add(BanRow(id, n, ban)) }
            with(c) { ContractorRow(id, personId, name, vendor, kind, employment, contractEnd, applyStart, applyEnd) }
        })
        if (bans.isNotEmpty()) dao.bans(bans)
    }
    check(dao.contractorCount() == saved.items.size && dao.banCount() == saved.items.sumOf { it.bans.size })
    dao.put(SyncRow(PEOPLE, saved.savedAt, i))
}

internal fun sessionRow(folder: String) =
    SessionRow(folder, LocalDate.parse(folder.substringBefore('_'), DateTimeFormatter.BASIC_ISO_DATE).toEpochDay())

internal fun HistoryDao.insertRecord(session: String, record: ScanRecord) {
    val id = add(RecordRow(session = session, track = record.id, plate = record.plate, confirmed = record.confirmed,
        wallMillis = record.wallMillis, photo = record.photo, status = record.check?.status?.name))
    record.check?.let { saveCheck(id, it) }
}

internal fun HistoryDao.saveCheck(id: Long, check: PermitCheck) {
    snapshots(check.certificates.mapIndexed { i, cert -> SnapshotRow(id, i, cert) })
}

internal fun RecordDetails.model() = with(row) {
    ScanRecord(track, plate, confirmed, wallMillis, photo, status?.let {
        PermitCheck(PermitStatus.valueOf(it), snapshots.sortedBy { s -> s.ordinal }.map { s -> s.certificate })
    })
}
