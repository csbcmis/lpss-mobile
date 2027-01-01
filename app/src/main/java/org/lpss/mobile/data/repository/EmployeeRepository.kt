package org.lpss.mobile.data.repository

import org.lpss.mobile.core.database.*
import org.lpss.mobile.data.LpssApi
import org.lpss.mobile.login.*
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import dagger.Lazy

@Singleton
class EmployeeRepository @Inject constructor(
    private val database: Lazy<LpssDatabase>, private val root: File, private val api: LpssApi,
) {
    val configured get() = api.isConfigured

    fun load(): Roster? {
        val db = database.get()
        DatabaseMigration(db, root).migrate(EMPLOYEES)
        val dao = db.directory()
        return dao.metadata(EMPLOYEES)?.let { Roster(it.savedAt, dao.employees()) }
    }

    fun download(): Roster {
        val roster = Roster(System.currentTimeMillis(), api.download("api/app/users", ::parseEmployees))
        database.get().replaceEmployees(roster)
        return roster
    }
}
