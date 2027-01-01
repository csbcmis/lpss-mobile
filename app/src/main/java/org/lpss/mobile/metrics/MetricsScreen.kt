package org.lpss.mobile.metrics

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.lpss.mobile.scan.ScanUiState
import org.lpss.mobile.scan.ScanViewModel

/**
 * 實測數據：切到這個 tab 時盤查已經結束，顯示**上一次盤查（或影片重播）**的摘要與紀錄檔位置。
 * 盤查中的即時數字在盤查畫面左上角。
 *
 * 影片重播：用系統相片挑選器選錄好的影片（不需要權限），跑和即時盤查同一套辨識。
 */
@Composable
fun MetricsScreen(state: ScanUiState, versionName: String, onReplay: (Uri) -> Unit, modifier: Modifier = Modifier) {
    val s = state.system
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(onReplay) }
    Column(
        modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("LPSS 盤查 v$versionName（實測版）", style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("VersionText"))
        Text("影片重播", style = MaterialTheme.typography.titleSmall)
        Button(
            onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
            enabled = !state.replaying,
            modifier = Modifier.testTag("ReplayButton"),
        ) { Text("選影片重播") }
        Text(
            "影片在 ${ScanViewModel.VIDEO_DIR}；每秒取 ${1000 / ScanViewModel.REPLAY_STEP_MS} 幀辨識。重播的耗時不代表即時盤查的速度",
            style = MaterialTheme.typography.bodySmall,
        )
        state.replayMessage?.let { Text(it, Modifier.testTag("ReplayMessage")) }
        Text("上一次盤查／重播", style = MaterialTheme.typography.titleSmall)
        Text("讀到 ${state.accepted.size} 台、待確認 ${state.unconfirmed.size} 台、共 ${state.frames} 幀", Modifier.testTag("MetricsSummary"))
        if (state.accepted.isNotEmpty()) {
            Text("讀到的車牌：" + state.accepted.reversed().joinToString("、") { it.plate }, Modifier.testTag("MetricsPlates"))
        }
        Text("分析解析度：${state.frameSize}")
        Text("結束前：%.0f fps，取圖 %d ms、找車牌 %d ms、讀字 %d ms、總 %d ms（最近 30 幀平均）".format(
            state.fps, state.avgConvertMs, state.avgDetectMs, state.avgOcrMs, state.avgTotalMs), Modifier.testTag("MetricsTiming"))
        Text("溫度狀態 ${s?.thermalStatus ?: "-"}（0 正常，3 以上會降頻）、餘裕 ${s?.thermalHeadroom ?: "-"}")
        Text("電池 ${s?.batteryTempC ?: "-"}°C、${s?.batteryLevel ?: "-"}%")
        Text("最後一幀的讀值：${state.lastLines.ifEmpty { "（無）" }}")
        Text("紀錄檔", style = MaterialTheme.typography.titleSmall)
        Text(state.sessionDir ?: "（沒有存檔）", style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("SessionDir"))
        Text(
            "用 adb pull /sdcard/Android/data/org.lpss.mobile/files/sessions 拉回電腦",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
