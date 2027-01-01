package org.lpss.mobile.login

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import org.lpss.mobile.BuildConfig
import org.lpss.mobile.TAG
import org.lpss.mobile.data.repository.EmployeeRepository
import org.lpss.mobile.data.repository.ScanRepository
import org.lpss.mobile.scan.BeepPlayer
import org.lpss.mobile.scan.PlateSound
import org.lpss.mobile.sync.SyncLog
import org.lpss.mobile.sync.syncErrorText
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class NfcStatus { READY, OFF, UNSUPPORTED }

/** 沒有 NFC 的手機共用的帳號密碼，建置時寫進 APK；沒設定就不能用。 */
class SharedLogin(val account: String, val password: String) {
    val isConfigured get() = account.isNotEmpty() && password.isNotEmpty()

    /** 帳號不分大小寫、去頭尾空白（手機鍵盤會自動加）；密碼要完全相同。 */
    fun find(account: String, password: String): Employee? =
        if (isConfigured && account.trim().equals(this.account, ignoreCase = true) && password == this.password) {
            Employee(this.account, "共用帳號", "")
        } else null
}

data class LoginUiState(
    /** 登入的人；null＝還沒登入 */
    val user: Employee? = null,
    val nfc: NfcStatus = NfcStatus.READY,
    /** 登入失敗原因 */
    val error: String? = null,
    /** 手機上名單的更新時間；null＝沒有名單 */
    val rosterSavedAt: Long? = null,
    val rosterCount: Int = 0,
    /** 正在下載名單 */
    val updating: Boolean = false,
    /** 上次下載失敗的原因；成功為 null */
    val updateError: String? = null,
    /** Debug 版：可輸入工號登入 */
    val debug: Boolean = false,
    /** Debug 版沒有設定後端：使用假名單 */
    val fakeRoster: Boolean = false,
    /** 有設定共用帳密；沒有 NFC 的手機才顯示 */
    val sharedLogin: Boolean = false,
)

/**
 * 刷識別證登入：拿卡號比對手機上的名單，不需要網路。沒有 NFC 的手機改用 [SharedLogin]。
 * 登入狀態只放在記憶體，App 被關掉就要重新登入。
 * 每次進登入頁都在背景下載新名單，失敗就沿用手機上的。
 * log 不記卡號。
 */
@HiltViewModel
class LoginViewModel @Inject constructor(
    private val employees: EmployeeRepository,
    private val scans: ScanRepository,
    val syncLog: SyncLog,
) : ViewModel() {
    private val debug = BuildConfig.DEBUG
    private val shared = SharedLogin(BuildConfig.LOGIN_ACCOUNT, BuildConfig.LOGIN_PASSWORD)
    private val _state = MutableStateFlow(
        LoginUiState(debug = debug, fakeRoster = debug && !employees.configured, sharedLogin = shared.isConfigured)
    )
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    private val beep = BeepPlayer(PlateSound.READ)

    /** 只在主執行緒存取；[loading] 完成後才有值 */
    private var roster: Roster? = null
    private val loading = viewModelScope.launch {
        roster = withContext(Dispatchers.IO) { loadRoster() }
        _state.update { it.copy(rosterSavedAt = roster?.savedAt, rosterCount = roster?.employees?.size ?: 0) }
        Log.i(TAG, "人員名單：${roster?.employees?.size ?: 0} 人")
    }

    private var updating: Job? = null
    private val idle = IdleTimer(SystemClock.elapsedRealtime())

    init {
        viewModelScope.launch(Dispatchers.IO) { scans.prepare() }
        updateRoster()
        viewModelScope.launch {
            while (isActive) {
                delay(IDLE_CHECK_MS)
                logoutIfIdle()
            }
        }
        viewModelScope.launch {
            while (isActive) {
                delay(SYNC_INTERVAL_MS)
                updateRoster()
            }
        }
    }

    /** 在背景下載名單；已經在下載就不重複。 */
    fun updateRoster() {
        if (updating?.isActive == true) return
        if (!employees.configured) {
            Log.w(TAG, "沒有設定後端，不下載人員名單")
            if (!_state.value.fakeRoster) _state.update { it.copy(updateError = "沒有設定伺服器") }
            return
        }
        updating = viewModelScope.launch {
            loading.join()
            _state.update { it.copy(updating = true) }
            try {
                val downloaded = withContext(Dispatchers.IO) {
                    employees.download()
                }
                roster = downloaded
                Log.i(TAG, "人員名單已更新：${downloaded.employees.size} 人")
                syncLog.add(downloaded.savedAt, "登入名單 ${downloaded.employees.size} 人")
                _state.update {
                    it.copy(updating = false, updateError = null, rosterSavedAt = downloaded.savedAt, rosterCount = downloaded.employees.size)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onUpdateFailed(e)
            }
        }
    }

    private fun onUpdateFailed(e: Exception) {
        Log.w(TAG, "更新人員名單失敗，沿用手機上的", e)
        val reason = syncErrorText(e)
        syncLog.add(System.currentTimeMillis(), "登入名單更新失敗：$reason")
        _state.update { it.copy(updating = false, updateError = reason) }
    }

    // ↓ 閒置自動登出，都在主執行緒呼叫

    /** 有人在用：碰螢幕或讀到車牌。 */
    fun onActivity() = idle.onActivity(SystemClock.elapsedRealtime())

    fun onBackground() = idle.onBackground(SystemClock.elapsedRealtime())

    fun onForeground() {
        logoutIfIdle()
        idle.onForeground(SystemClock.elapsedRealtime())
        if (_state.value.user == null) updateRoster()
    }

    private fun logoutIfIdle() {
        if (_state.value.user != null && idle.isExpired(SystemClock.elapsedRealtime())) logout("閒置過久")
    }

    /** 登出，回到登入頁並更新名單。 */
    fun logout(reason: String) {
        val user = _state.value.user ?: return
        Log.i(TAG, "登出：${user.empId}（$reason）")
        _state.update { it.copy(user = null, error = null) }
        updateRoster()
    }

    fun onNfcStatus(status: NfcStatus) {
        if (_state.value.nfc != status) Log.i(TAG, "NFC 狀態：$status")
        _state.update { it.copy(nfc = status) }
    }

    /** 感應到卡片。由 NFC 的執行緒呼叫。 */
    fun onCard(uid: ByteArray) {
        login("刷卡（序號 ${uid.size} bytes）") { roster?.findByCard(cardIdOf(uid)) }
    }

    /** Debug 版輸入工號登入。 */
    fun onEmpId(empId: String) {
        if (debug) login("輸入工號") { roster?.findByEmpId(empId) }
    }

    /** 沒有 NFC 的手機輸入共用帳密登入，不需要名單。 */
    fun onPassword(account: String, password: String) {
        if (_state.value.nfc == NfcStatus.UNSUPPORTED) login("帳號密碼", "帳號或密碼錯誤") { shared.find(account, password) }
    }

    /** [failure] 是失敗時顯示的原因；null＝比對人員名單，依名單狀態顯示。 */
    private fun login(how: String, failure: String? = null, find: () -> Employee?) {
        viewModelScope.launch {
            loading.join()
            if (_state.value.user != null) return@launch
            val employee = find()
            if (employee != null) {
                Log.i(TAG, "$how 登入成功：${employee.empId}")
                onActivity()
                _state.update { it.copy(user = employee, error = null) }
                beep.play()
            } else {
                val reason = failure ?: if (roster == null) "手機上還沒有人員名單" else "查無此人員，請確認是否有 LPSS 權限"
                Log.w(TAG, "$how 登入失敗：$reason")
                _state.update { it.copy(error = reason) }
                // 失敗連響三聲，不看畫面也分得出來
                repeat(3) {
                    beep.play()
                    delay(FAIL_BEEP_INTERVAL_MS)
                }
            }
        }
    }

    private fun loadRoster(): Roster? = try {
        if (state.value.fakeRoster) Roster(System.currentTimeMillis(), DEBUG_EMPLOYEES) else employees.load()
    } catch (e: Exception) {
        Log.e(TAG, "讀取人員名單失敗", e)
        null
    }

    override fun onCleared() {
        beep.close()
    }

    private companion object {
        const val FAIL_BEEP_INTERVAL_MS = 180L
        const val IDLE_CHECK_MS = 10_000L
        const val SYNC_INTERVAL_MS = 60 * 60_000L
        val DEBUG_EMPLOYEES = listOf(
            Employee("TEST01", "測試警衛", "00000001"),
            Employee("TEST02", "測試主管", "00000002"),
        )
    }
}
