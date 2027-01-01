package org.lpss.mobile

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraManager
import android.nfc.NfcAdapter
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import dagger.hilt.android.AndroidEntryPoint
import org.lpss.mobile.login.LoginScreen
import org.lpss.mobile.login.LoginViewModel
import org.lpss.mobile.login.NfcStatus
import org.lpss.mobile.metrics.MetricsScreen
import org.lpss.mobile.query.QueryScreen
import org.lpss.mobile.query.QueryViewModel
import org.lpss.mobile.scan.AppTab
import org.lpss.mobile.scan.ScanScreen
import org.lpss.mobile.scan.ScanViewModel
import org.lpss.mobile.sync.SyncScreen
import org.lpss.mobile.ui.LocalNight
import org.lpss.mobile.ui.TabIcon
import org.lpss.mobile.ui.theme.LPSSMobileTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** 記住使用者選的深淺色 */
private const val NIGHT_KEY = "night"

/** 相機關閉後，等系統恢復 NFC 的時間 */
private const val NFC_RESTORE_MS = 500L

/** 登入期間共用。畫面重建時保留，登出時等相機解除後再釋放。 */
class LoginSession : ViewModel(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    override fun onCleared() = viewModelStore.clear()
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val session: LoginSession by viewModels()
    private val loginVm: LoginViewModel by viewModels()
    private val nfcAdapter by lazy { NfcAdapter.getDefaultAdapter(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val versionName = packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        Log.i(TAG, "App 啟動 v$versionName")
        val preferences = getPreferences(MODE_PRIVATE)
        setContent {
            val systemDark = isSystemInDarkTheme()
            // 手動切換過就用記住的，沒切換過跟著系統
            val night = remember(systemDark) { mutableStateOf(preferences.getBoolean(NIGHT_KEY, systemDark)) }
            LaunchedEffect(night) {
                // drop(1)：第一個是初始值，不是使用者切換的
                snapshotFlow { night.value }.drop(1).collect { preferences.edit().putBoolean(NIGHT_KEY, it).apply() }
            }
            LaunchedEffect(night.value) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !night.value
                controller.isAppearanceLightNavigationBars = !night.value
            }
            LPSSMobileTheme(darkTheme = night.value) {
                CompositionLocalProvider(LocalNight provides night) {
                    // 登入後才建立 ScanViewModel：它一建立就開始盤查、載入模型
                    val login by loginVm.state.collectAsStateWithLifecycle()
                    if (login.user == null) {
                        LoginScreen(login, loginVm::onEmpId, loginVm::onPassword)
                        return@CompositionLocalProvider
                    }
                    // 放在最前面：離開時最後才執行，盤查頁的相機已經先解除
                    DisposableEffect(Unit) { onDispose { if (loginVm.state.value.user == null) session.viewModelStore.clear() } }
                    // 登入就建立，在背景下載查詢資料，不用等點到查詢頁
                    val queryVm: QueryViewModel = viewModel(session, factory = defaultViewModelProviderFactory, extras = defaultViewModelCreationExtras)
                    val vm: ScanViewModel = viewModel(session, factory = defaultViewModelProviderFactory, extras = defaultViewModelCreationExtras)
                    val state by vm.state.collectAsStateWithLifecycle()
                    // 邊走邊盤查不會碰螢幕，讀到車牌也算有在使用，包含已經讀過的
                    LaunchedEffect(state.lastReadMillis) { loginVm.onActivity() }
                    // testTagsAsResourceId：讓 Modifier.testTag 出現在 uiautomator 的 resource-id，實機驗證腳本靠它點元件
                    Scaffold(
                        modifier = Modifier.fillMaxSize().semantics { testTagsAsResourceId = true },
                        bottomBar = {
                            NavigationBar {
                                NavigationBarItem(
                                    selected = state.tab == AppTab.SCAN,
                                    onClick = { vm.selectTab(AppTab.SCAN) },
                                    icon = { TabIcon(AppTab.SCAN) },
                                    label = { Text("盤查") },
                                    modifier = Modifier.testTag("TabScan"),
                                )
                                NavigationBarItem(
                                    selected = state.tab == AppTab.QUERY,
                                    onClick = { vm.selectTab(AppTab.QUERY) },
                                    icon = { TabIcon(AppTab.QUERY) },
                                    label = { Text("查詢") },
                                    modifier = Modifier.testTag("TabQuery"),
                                )
                                NavigationBarItem(
                                    selected = state.tab == AppTab.SYNC,
                                    onClick = { vm.selectTab(AppTab.SYNC) },
                                    icon = { TabIcon(AppTab.SYNC) },
                                    label = { Text("同步") },
                                    modifier = Modifier.testTag("TabSync"),
                                )
                                if (BuildConfig.TEST_TOOLS) NavigationBarItem(
                                    selected = state.tab == AppTab.METRICS,
                                    onClick = { vm.selectTab(AppTab.METRICS) },
                                    icon = { TabIcon(AppTab.METRICS) },
                                    label = { Text("實測數據") },
                                    modifier = Modifier.testTag("TabMetrics"),
                                )
                            }
                        },
                    ) { innerPadding ->
                        when (state.tab) {
                            AppTab.SCAN -> {
                                val permits by vm.permits.collectAsStateWithLifecycle()
                                ScanScreen(vm, state, permits, Modifier.padding(innerPadding))
                            }
                            AppTab.QUERY -> QueryScreen(queryVm, Modifier.padding(innerPadding))
                            AppTab.SYNC -> {
                                val query by queryVm.state.collectAsStateWithLifecycle()
                                val log by loginVm.syncLog.entries.collectAsStateWithLifecycle()
                                SyncScreen(
                                    login,
                                    query,
                                    log,
                                    onSync = { loginVm.updateRoster(); queryVm.update() },
                                    onLogout = { loginVm.logout("按登出") },
                                    modifier = Modifier.padding(innerPadding),
                                )
                            }
                            AppTab.METRICS -> MetricsScreen(state, versionName, vm::replay, Modifier.padding(innerPadding))
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        loginVm.onForeground()
    }

    override fun onStop() {
        super.onStop()
        loginVm.onBackground()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        loginVm.onActivity()
    }

    /** 從下拉選單開關 NFC 不會觸發 onResume，要另外聽。 */
    private val nfcStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(NfcAdapter.EXTRA_ADAPTER_STATE, NfcAdapter.STATE_OFF)) {
                NfcAdapter.STATE_ON, NfcAdapter.STATE_OFF -> startNfc()
            }
        }
    }

    private val cameraManager by lazy { getSystemService(CameraManager::class.java) }
    private var nfcRestore: Job? = null

    /**
     * 開相機時系統會暫停 NFC，關相機後恢復，但 App 的 reader mode 會一起被清掉，
     * 不重新啟用的話，盤查過再登出就刷不了卡。
     */
    private val cameraCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) {
            nfcRestore?.cancel()
            nfcRestore = lifecycleScope.launch {
                delay(NFC_RESTORE_MS)
                Log.i(TAG, "相機已關閉，重新啟用刷卡")
                startNfc()
            }
        }

        override fun onCameraUnavailable(cameraId: String) {
            nfcRestore?.cancel()
        }
    }

    override fun onResume() {
        super.onResume()
        startNfc()
        if (nfcAdapter != null) cameraManager.registerAvailabilityCallback(cameraCallback, null)
        ContextCompat.registerReceiver(
            this, nfcStateReceiver, IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /** 更新 NFC 狀態並開始感應。 */
    private fun startNfc() {
        val adapter = nfcAdapter
        loginVm.onNfcStatus(
            when {
                adapter == null -> NfcStatus.UNSUPPORTED
                !adapter.isEnabled -> NfcStatus.OFF
                else -> NfcStatus.READY
            }
        )
        // 登入只讀卡片序號。系統預設會先檢查 NDEF，約 0.7 秒且沒有聲音，卡片常已經拿開，所以跳過。
        // 登入後也不關：關掉的話，盤查中卡片靠近手機會跳出系統的感應視窗（LoginViewModel 會忽略登入後的感應）
        adapter?.enableReaderMode(
            this,
            { tag -> loginVm.onCard(tag.id) },
            NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
            null,
        )
    }

    override fun onPause() {
        super.onPause()
        unregisterReceiver(nfcStateReceiver)
        cameraManager.unregisterAvailabilityCallback(cameraCallback)
        nfcRestore?.cancel()
        nfcAdapter?.disableReaderMode(this)
    }
}

/** App 的 logcat tag */
const val TAG = "LPSS"
