package org.lpss.mobile.data.repository

import android.util.Log
import org.lpss.mobile.TAG
import org.lpss.mobile.core.database.*
import org.lpss.mobile.data.LpssApi
import org.lpss.mobile.data.ServerException
import org.lpss.mobile.query.*
import dagger.Lazy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

interface QueryDataSource {
    val configured: Boolean
    fun sync(target: QueryTarget, download: Boolean): DataInfo
    fun vehicles(input: String): List<Certificate>
    fun people(input: String): List<Contractor>
}

@Singleton
class QueryRepository @Inject constructor(
    private val database: Lazy<LpssDatabase>, private val root: File, private val api: LpssApi,
) : QueryDataSource {
    private val revision = MutableStateFlow<Long?>(null)
    val changes = revision.asStateFlow()
    override val configured get() = api.isConfigured

    /** 登出時尚未結束的下載不可晚於下一次登入覆蓋新資料。網路讀取期間不持有資料庫交易。 */
    @Synchronized
    override fun sync(target: QueryTarget, download: Boolean): DataInfo {
        val vehicle = target == QueryTarget.VEHICLE
        val source = if (vehicle) VEHICLES else PEOPLE
        if (download && !configured) throw ServerException("沒有設定伺服器")
        val db = database.get()
        if (!download) {
            DatabaseMigration(db, root).migrate(source)
        } else {
            val now = System.currentTimeMillis()
            if (vehicle) {
                db.replaceVehicles(Saved(now, api.stream("api/app/$source") { parseCertificates(it.reader()) }))
            } else {
                db.replacePeople(Saved(now, api.stream("api/app/$source") { parseContractors(it.reader()) }))
            }
        }
        val meta = db.directory().metadata(source) ?: return DataInfo()
        if (vehicle) revision.value = meta.savedAt
        return DataInfo(meta.savedAt, meta.itemCount)
    }

    override fun vehicles(input: String): List<Certificate> {
        val person = input.filter { it.isLetterOrDigit() }.uppercase()
        if (person.isEmpty()) return emptyList()
        return database.get().directory().searchVehicles(normalise(input), person, masked(person)).map { it.certificate }
    }

    override fun people(input: String): List<Contractor> {
        val person = input.filter { it.isLetterOrDigit() }.uppercase()
        if (person.isEmpty()) return emptyList()
        return database.get().directory().searchPeople(person, masked(person)).map { it.model() }
    }

    private fun masked(person: String) = if (person.length == 10) person.takeLast(4) else person

    /** 僅載入本次掃到的車號，讀取失敗時不可判為查無。 */
    fun index(plates: Collection<String>): PermitIndex? {
        if (revision.value == null) return null
        return try {
            val dao = database.get().directory()
            val keys = plates.map(::normalise).distinct()
            PermitIndex(keys.chunked(500).flatMap { batch -> dao.plates(batch).map { it.certificate } }, keys.toSet())
        } catch (e: Exception) {
            Log.e(TAG, "讀取車證失敗", e)
            null
        }
    }
}
