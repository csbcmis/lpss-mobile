package org.lpss.mobile

import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.lpss.mobile.core.database.*
import org.lpss.mobile.data.EncryptedFile
import org.lpss.mobile.data.LpssApi
import org.lpss.mobile.data.repository.*
import org.lpss.mobile.login.*
import org.lpss.mobile.query.*
import org.lpss.mobile.scan.*
import dagger.Lazy
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

class DatabaseTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "test-${UUID.randomUUID()}.db"
    private val root = File(context.cacheDir, name)
    private val vehicle = Certificate("AB-I23", "", "", "******6789", "測試", "", "", "M001", "", "", "", "", "")
    private val session = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE) + "_100000"
    private lateinit var db: LpssDatabase
    private val lazyDb = Lazy { db }

    private fun open() = Room.databaseBuilder(context, LpssDatabase::class.java, name)
        .openHelperFactory(SupportOpenHelperFactory(DatabaseKeyManager.password(context, name))).build()

    @Before fun setup() {
        System.loadLibrary("sqlcipher")
        root.mkdirs()
        db = open()
    }

    @After fun cleanup() {
        db.close()
        context.deleteDatabase(name)
        File(context.noBackupFilesDir, "$name.key").delete()
        root.deleteRecursively()
    }

    @Test fun migrateReopenAndRollback() {
        val roster = Roster(10, listOf(Employee("E01", "測試", "0001")))
        EmployeeStore(EncryptedFile(File(root, "employees.bin"))).save(roster)
        val cars = listOf(vehicle, vehicle.copy(plate = "XYZ", permitNo = "AB123"))
        val json = org.json.JSONArray(cars.map { it.toJson() }).toString()
        QueryStore(EncryptedFile(File(root, "certificates.bin")), ::parseCertificates)
            .save(20, json.byteInputStream())
        val people = """[{"personId":"******6789","name":"測試","vendor":"廠商","kind":"","employment":"","contractEnd":"","applyStart":"","applyEnd":"","bans":[{"start":"2026-01-01","end":""}]}]"""
        QueryStore(EncryptedFile(File(root, "contractors.bin")), ::parseContractors)
            .save(30, people.byteInputStream())
        val query = QueryRepository(lazyDb, root, LpssApi)
        assertEquals(roster, EmployeeRepository(lazyDb, root, LpssApi).load())
        assertNull(query.index(listOf(vehicle.plate)))
        assertEquals(DataInfo(20, 2), query.sync(QueryTarget.VEHICLE, false))
        assertEquals(DataInfo(30, 1), query.sync(QueryTarget.PERSON, false))
        db.close()
        val header = ByteArray(16)
        context.getDatabasePath(name).inputStream().use { java.io.DataInputStream(it).readFully(header) }
        assertFalse(String(header).startsWith("SQLite format"))
        db = open()
        for (term in listOf("AB123", "a-b", "A123456789", "MO01", "---", "6789")) {
            assertEquals(searchCertificates(cars, term), query.vehicles(term))
            assertEquals(searchContractors(parseContractors(people.reader()), term), query.people(term))
        }
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_insert BEFORE INSERT ON Certificates BEGIN SELECT RAISE(ABORT,'test'); END")
        try {
            db.replaceVehicles(Saved(40, listOf(vehicle)))
            fail("交易應失敗")
        } catch (_: android.database.SQLException) {
            assertEquals(DataInfo(20, 2), query.sync(QueryTarget.VEHICLE, false))
            assertEquals(cars, query.vehicles("AB123"))
        }
        assertEquals(30L, db.directory().metadata(PEOPLE)?.savedAt)
    }

    @Test fun historyPreservesSnapshotAndReplacesOnlyPending() {
        val scans = ScanRepository(lazyDb, root)
        val check = PermitCheck(PermitStatus.VALID, listOf(vehicle))
        val first = ScanRecord("old", vehicle.plate, true, 10, "old.bin", check)
        ScanRecords(File(scans.photos, session)).add(first)
        scans.prepare()
        scans.prepare()
        assertEquals(first, scans.history().single().record)
        scans.add(session, first.copy(id = "pending", confirmed = false, photo = "pending.bin", check = null))
        val removed = scans.add(session, first.copy(id = "new", wallMillis = 20, photo = null, check = null))
        assertEquals("pending.bin", removed.single().photo)
        val newer = PermitCheck(PermitStatus.NOT_FOUND, emptyList())
        scans.fillMissing(session) { newer }
        assertEquals(listOf(newer, check), scans.history().map { it.record.check })
        db.history().purge(LocalDate.now().plusDays(1).toEpochDay())
        assertTrue(scans.history().isEmpty())
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM ScanPermitSnapshots").use {
            assertTrue(it.moveToFirst())
            assertEquals(0, it.getInt(0))
        }
    }

    @Test fun fullDirectorySizeAndIncrementalLookup() {
        val query = QueryRepository(lazyDb, root, LpssApi)
        db.replaceVehicles(Saved(10, List(67_000) { vehicle.copy(plate = "AB-$it") }))
        db.replacePeople(Saved(20, List(61_000) { Contractor("E$it", "測試", "", "", "", "", "", "", emptyList()) }))
        assertEquals(DataInfo(10, 67_000), query.sync(QueryTarget.VEHICLE, false))
        assertEquals(DataInfo(20, 61_000), query.sync(QueryTarget.PERSON, false))
        assertEquals("E60999", query.people("E60999").single().personId)
        assertEquals("AB-66999", query.vehicles("AB66999").single().plate)
        val first = query.index(listOf("AB-66999"))!!
        val next = first.merge(query.index(listOf("NA999"))!!)
        assertEquals(PermitStatus.VALID, next.check("AB66999", LocalDate.now())?.status)
        assertEquals(PermitStatus.NOT_FOUND, next.check("NA999", LocalDate.now())?.status)
        assertNull(first.check("NA999", LocalDate.now()))
    }

    @Test fun loginSessionReleasesCameraExecutor() {
        Assume.assumeTrue(context.packageName.endsWith(".isolatedtest"))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var login: LoginViewModel
            lateinit var owner: LoginSession
            scenario.onActivity {
                login = ViewModelProvider(it)[LoginViewModel::class.java]
                owner = ViewModelProvider(it)[LoginSession::class.java]
                login.onEmpId("TEST01")
            }
            waitUntil { login.state.value.user != null }
            lateinit var scan: ScanViewModel
            scenario.onActivity {
                scan = ViewModelProvider(owner.viewModelStore, it.defaultViewModelProviderFactory,
                    it.defaultViewModelCreationExtras)[ScanViewModel::class.java]
            }
            waitUntil { scan.state.value.sessionActive }
            scenario.onActivity { login.logout("測試") }
            waitUntil { scan.analysisExecutor.isShutdown }
            assertNull(login.state.value.user)
        }
    }

    private fun waitUntil(ready: () -> Boolean) {
        repeat(200) {
            if (ready()) return
            Thread.sleep(50)
        }
        fail("等待狀態變更逾時")
    }
}
