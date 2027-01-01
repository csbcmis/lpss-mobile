package org.lpss.mobile.core.database

import androidx.room.*
import org.lpss.mobile.login.Employee
import org.lpss.mobile.query.*

@Entity(tableName = "Employees")
data class EmployeeRow(@PrimaryKey val position: Int, @Embedded val employee: Employee)

@Entity(tableName = "Certificates", indices = [Index("plateKey")])
data class CertificateRow(
    @PrimaryKey val position: Int,
    @Embedded val certificate: Certificate,
    val plateKey: String = normalise(certificate.plate),
    val permitKey: String = normalise(certificate.permitNo),
)

@Entity(tableName = "Contractors")
data class ContractorRow(
    @PrimaryKey val position: Int,
    val personId: String, val name: String, val vendor: String, val kind: String,
    val employment: String, val contractEnd: String, val applyStart: String, val applyEnd: String,
)

@Entity(tableName = "ContractorBans", primaryKeys = ["owner", "ordinal"],
    foreignKeys = [ForeignKey(entity = ContractorRow::class, parentColumns = ["position"],
        childColumns = ["owner"], onDelete = ForeignKey.CASCADE)])
data class BanRow(val owner: Int, val ordinal: Int, @Embedded val ban: Ban)

data class ContractorDetails(
    @Embedded val row: ContractorRow,
    @Relation(parentColumn = "position", entityColumn = "owner") val bans: List<BanRow>,
) {
    fun model() = with(row) {
        Contractor(personId, name, vendor, kind, employment, contractEnd, applyStart, applyEnd,
            bans.sortedBy { it.ordinal }.map { it.ban })
    }
}

@Entity(tableName = "SyncMetadata")
data class SyncRow(@PrimaryKey val source: String, val savedAt: Long, val itemCount: Int)

@Entity(tableName = "ScanSessions")
data class SessionRow(@PrimaryKey val folder: String, val day: Long)

@Entity(tableName = "ScanRecords", indices = [Index("session", "plate"), Index("wallMillis")],
    foreignKeys = [ForeignKey(entity = SessionRow::class, parentColumns = ["folder"],
        childColumns = ["session"], onDelete = ForeignKey.CASCADE)])
data class RecordRow(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val session: String, val track: String, val plate: String, val confirmed: Boolean,
    val wallMillis: Long, val photo: String?, val status: String?,
)

@Entity(tableName = "ScanPermitSnapshots", primaryKeys = ["recordId", "ordinal"],
    foreignKeys = [ForeignKey(entity = RecordRow::class, parentColumns = ["rowId"],
        childColumns = ["recordId"], onDelete = ForeignKey.CASCADE)])
data class SnapshotRow(val recordId: Long, val ordinal: Int, @Embedded val certificate: Certificate)

data class RecordDetails(
    @Embedded val row: RecordRow,
    @Relation(parentColumn = "rowId", entityColumn = "recordId") val snapshots: List<SnapshotRow>,
)

@Dao
interface DirectoryDao {
    @Query("SELECT * FROM SyncMetadata WHERE source = :source")
    fun metadata(source: String): SyncRow?
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun put(row: SyncRow)

    @Query("DELETE FROM Employees") fun clearEmployees()
    @Insert fun employees(rows: List<EmployeeRow>)
    @Query("SELECT empId, name, cardId FROM Employees ORDER BY position") fun employees(): List<Employee>

    @Query("DELETE FROM Certificates") fun clearCertificates()
    @Insert fun certificates(rows: List<CertificateRow>)
    @Query("SELECT COUNT(*) FROM Certificates") fun certificateCount(): Int
    @Query("SELECT * FROM Certificates WHERE plateKey IN (:plates) ORDER BY position")
    fun plates(plates: List<String>): List<CertificateRow>

    @Query("""SELECT * FROM Certificates WHERE instr(plateKey, :key) > 0 OR instr(permitKey, :key) > 0
        OR instr(upper(personId), CASE WHEN substr(personId,1,1) = '*' THEN :masked ELSE :person END) > 0
        ORDER BY (instr(plateKey, :key) > 0) DESC, plate DESC, position""")
    fun searchVehicles(key: String, person: String, masked: String): List<CertificateRow>

    @Query("DELETE FROM Contractors") fun clearContractors()
    @Insert fun contractors(rows: List<ContractorRow>)
    @Insert fun bans(rows: List<BanRow>)
    @Query("SELECT COUNT(*) FROM Contractors") fun contractorCount(): Int
    @Query("SELECT COUNT(*) FROM ContractorBans") fun banCount(): Int
    @Transaction
    @Query("""SELECT * FROM Contractors WHERE
        instr(upper(personId), CASE WHEN substr(personId,1,1) = '*' THEN :masked ELSE :person END) > 0
        ORDER BY personId DESC, position""")
    fun searchPeople(person: String, masked: String): List<ContractorDetails>
}

@Dao
interface HistoryDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun start(session: SessionRow): Long
    @Query("SELECT EXISTS(SELECT 1 FROM ScanSessions WHERE folder = :folder)") fun exists(folder: String): Boolean
    @Query("DELETE FROM ScanSessions WHERE day < :oldest") fun purge(oldest: Long)
    @Insert fun add(record: RecordRow): Long
    @Insert fun snapshots(rows: List<SnapshotRow>)
    @Query("SELECT * FROM ScanRecords WHERE session = :session AND plate = :plate AND confirmed = 0")
    fun pending(session: String, plate: String): List<RecordRow>
    @Delete fun remove(rows: List<RecordRow>)
    @Query("SELECT * FROM ScanRecords WHERE session = :session AND status IS NULL")
    fun missing(session: String): List<RecordRow>
    @Update fun update(row: RecordRow)
    @Transaction
    @Query("SELECT * FROM ScanRecords WHERE session = :session ORDER BY rowId")
    fun session(session: String): List<RecordDetails>
    @Transaction
    @Query("SELECT * FROM ScanRecords ORDER BY wallMillis DESC, rowId DESC")
    fun history(): List<RecordDetails>
}

@Database(entities = [EmployeeRow::class, CertificateRow::class, ContractorRow::class, BanRow::class,
    SyncRow::class, SessionRow::class, RecordRow::class, SnapshotRow::class], version = 1, exportSchema = true)
abstract class LpssDatabase : RoomDatabase() {
    abstract fun directory(): DirectoryDao
    abstract fun history(): HistoryDao
}
