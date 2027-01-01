package org.lpss.mobile.query

import androidx.lifecycle.viewModelScope
import org.lpss.mobile.data.repository.QueryDataSource
import org.lpss.mobile.sync.SyncLog
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class QueryViewModelTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun failedVehicleSyncKeepsOldDataAndPeopleStillRefresh() = runBlocking {
        val source = object : QueryDataSource {
            override val configured = true
            override fun sync(target: QueryTarget, download: Boolean): DataInfo {
                if (!download) return DataInfo(10, 1)
                if (target == QueryTarget.VEHICLE) throw IOException()
                return DataInfo(20, 2)
            }
            override fun vehicles(input: String) = emptyList<Certificate>()
            override fun people(input: String) = emptyList<Contractor>()
        }
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            val vm = QueryViewModel(source, SyncLog(folder.newFile()))
            try {
                val state = withTimeout(5000) { vm.state.first { it.contractorData.savedAt == 20L && !it.updating } }
                assertEquals(10L, state.certificateData.savedAt)
                assertNotNull(state.certificateData.updateError)
                assertEquals(DataInfo(20, 2), state.contractorData)
                vm.selectTarget(QueryTarget.PERSON)
                assertEquals(state.contractorData, vm.state.value.targetData)
            } finally {
                vm.viewModelScope.cancel()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun partialIndexDoesNotReportUnknownPlatesAsMissing() {
        val index = PermitIndex(emptyList(), setOf("ABC123"))
        assertNull(index.check("XYZ", LocalDate.now()))
        assertEquals(PermitStatus.NOT_FOUND, index.check("ABC-123", LocalDate.now())?.status)
    }
}
