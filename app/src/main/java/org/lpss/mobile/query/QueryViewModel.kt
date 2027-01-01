package org.lpss.mobile.query

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import org.lpss.mobile.TAG
import org.lpss.mobile.data.repository.QueryDataSource
import org.lpss.mobile.sync.SyncLog
import org.lpss.mobile.sync.syncErrorText
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 查詢對象 */
enum class QueryTarget(val label: String) { VEHICLE("車輛"), PERSON("人員") }

data class QueryUiState(
    val target: QueryTarget = QueryTarget.VEHICLE,
    val input: String = "",
    /** 結果清單；null＝還沒查 */
    val certificates: List<Certificate>? = null,
    val contractors: List<Contractor>? = null,
    /** 正在看的明細 */
    val certificate: Certificate? = null,
    val contractor: Contractor? = null,
    val certificateData: DataInfo = DataInfo(),
    val contractorData: DataInfo = DataInfo(),
    /** 正在讀手機上的資料 */
    val loading: Boolean = true,
    /** 正在下載 */
    val updating: Boolean = false,
) {
    /** 目前查詢對象用的那份資料 */
    val targetData: DataInfo get() = if (target == QueryTarget.VEHICLE) certificateData else contractorData
}

/** 手機上的一份資料。[savedAt] 是下載時間，null＝沒有資料；[updateError] 是上次下載失敗的原因，成功為 null。 */
data class DataInfo(val savedAt: Long? = null, val count: Int = 0, val updateError: String? = null)

/**
 * 車輛與承攬商查詢，查手機上的資料，不需要網路。登入時在背景下載新的，失敗就沿用手機上的。
 * 兩份資料一份一份處理、各自存檔：一份失敗不影響另一份，記憶體也不用同時放兩份新的。
 * log 不記查詢內容與結果（個資）。
 */
@HiltViewModel
class QueryViewModel @Inject constructor(
    private val repository: QueryDataSource, private val syncLog: SyncLog,
) : ViewModel() {
    private val _state = MutableStateFlow(QueryUiState())
    val state = _state.asStateFlow()
    private var updating: Job? = null
    private var searching: Job? = null

    private val loading = viewModelScope.launch {
        for (target in QueryTarget.entries) sync(target, false)
        _state.update { it.copy(loading = false) }
    }

    init {
        update()
        viewModelScope.launch {
            while (isActive) {
                delay(SYNC_INTERVAL_MS)
                update()
            }
        }
    }

    /** 下載新資料；已經在下載就不重複。 */
    fun update() {
        if (updating?.isActive == true) return
        updating = viewModelScope.launch {
            loading.join()
            _state.update { it.copy(updating = true) }
            try {
                for (target in QueryTarget.entries) sync(target, true)
            } finally {
                _state.update { it.copy(updating = false) }
            }
        }
    }

    private suspend fun sync(target: QueryTarget, download: Boolean) {
        val vehicle = target == QueryTarget.VEHICLE
        val name = if (vehicle) "車輛資料" else "承攬商資料"
        val old = if (vehicle) state.value.certificateData else state.value.contractorData
        val info = try {
            val data = withContext(Dispatchers.IO) { repository.sync(target, download) }
            if (download && data.savedAt != null) syncLog.add(data.savedAt, "$name ${data.count} 筆")
            Log.i(TAG, "$name ${data.count} 筆")
            data
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "$name 更新失敗，沿用手機上的資料", e)
            val message = if (download) syncErrorText(e) else "讀取失敗"
            if (download && repository.configured) syncLog.add(System.currentTimeMillis(), "$name 更新失敗：$message")
            old.copy(updateError = message)
        }
        _state.update { if (vehicle) it.copy(certificateData = info) else it.copy(contractorData = info) }
        if (download && info.updateError == null) refresh(target)
    }

    /** 點已經選取的不清空輸入。 */
    fun selectTarget(target: QueryTarget) {
        if (target != _state.value.target) reset { it.copy(target = target, input = "") }
    }

    fun onInput(input: String) = reset { it.copy(input = input) }

    /** 條件改了就清掉結果，免得把舊結果看成新條件的。 */
    private fun reset(change: (QueryUiState) -> QueryUiState) {
        searching?.cancel()
        _state.update { change(it).copy(certificates = null, contractors = null) }
    }

    fun search() {
        val query = _state.value
        if (query.targetData.savedAt == null || query.input.isBlank()) return
        searching?.cancel()
        searching = viewModelScope.launch {
            try {
                if (query.target == QueryTarget.VEHICLE) {
                    val found = withContext(Dispatchers.IO) { repository.vehicles(query.input) }
                    Log.i(TAG, "車輛查詢：${found.size} 筆")
                    _state.update { it.copy(certificates = found, certificate = it.certificate?.let(found::latestOf)) }
                } else {
                    val found = withContext(Dispatchers.IO) { repository.people(query.input) }
                    Log.i(TAG, "人員查詢：${found.size} 筆")
                    _state.update { it.copy(contractors = found, contractor = it.contractor?.let(found::latestOf)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "本機查詢失敗", e)
            }
        }
    }

    /** 資料換新後，畫面上的結果、開著的明細與進行中的查詢都用原條件重查。 */
    private fun refresh(target: QueryTarget) {
        val query = _state.value
        if (query.target != target) return
        val shown = query.certificates != null || query.contractors != null
        if (shown || searching?.isActive == true) search()
    }

    fun open(certificate: Certificate) = _state.update { it.copy(certificate = certificate) }

    fun open(contractor: Contractor) = _state.update { it.copy(contractor = contractor) }

    fun closeDetail() = _state.update { it.copy(certificate = null, contractor = null) }

    private companion object {
        const val SYNC_INTERVAL_MS = 60 * 60_000L
    }
}
