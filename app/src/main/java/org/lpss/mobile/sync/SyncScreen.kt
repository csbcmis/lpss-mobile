package org.lpss.mobile.sync

import android.util.Log
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.lpss.mobile.TAG
import org.lpss.mobile.login.LoginUiState
import org.lpss.mobile.query.QueryUiState
import org.lpss.mobile.scan.AppTab
import org.lpss.mobile.ui.PatrolHeader
import org.lpss.mobile.ui.TabIcon
import org.lpss.mobile.ui.theme.ActionBlue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 同步摘要保留各份資料的更新時間及錯誤。 */
@Composable
fun SyncScreen(
    login: LoginUiState,
    query: QueryUiState,
    log: List<SyncLogEntry>,
    onSync: () -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showLicense by rememberSaveable { mutableStateOf(false) }
    if (showLicense) {
        LicenseScreen(onClose = { showLicense = false }, modifier = modifier)
        return
    }
    val busy = login.updating || query.updating || query.loading
    var expanded by rememberSaveable { mutableStateOf(false) }
    val certificates = query.certificateData
    val contractors = query.contractorData
    val failures = listOfNotNull(login.updateError, certificates.updateError, contractors.updateError).size
    val timestamps = listOf(login.rosterSavedAt, certificates.savedAt, contractors.savedAt)
    val latest = timestamps.filterNotNull().maxOrNull()
    val separateTimes = timestamps.map { it?.div(60_000L) }.distinct().size > 1
    val colors = MaterialTheme.colorScheme
    val border = BorderStroke(1.dp, colors.outlineVariant)
    val shape = MaterialTheme.shapes.medium
    Column(modifier.fillMaxSize()) {
        PatrolHeader("資料同步")
        LazyColumn(
            Modifier.fillMaxSize().testTag("SyncList"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Surface(Modifier.fillMaxWidth(), shape = shape, border = border) {
                    Column(Modifier.padding(16.dp)) {
                        when {
                            busy -> Text("正在更新資料…", style = MaterialTheme.typography.titleMedium)
                            failures > 0 -> Text(
                                if (failures == timestamps.size) "同步失敗" else "部分資料更新失敗",
                                color = colors.error, style = MaterialTheme.typography.titleMedium,
                            )
                            null in timestamps -> Text("本機資料不完整", style = MaterialTheme.typography.titleMedium)
                            else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                // 用 sp 換算，圓圈才會跟著字一起放大
                                Box(Modifier.size(with(LocalDensity.current) { 22.sp.toDp() }).border(2.dp, colors.tertiary, CircleShape), contentAlignment = Alignment.Center) {
                                    Text("✓", color = colors.tertiary, style = MaterialTheme.typography.labelMedium)
                                }
                                Text("最近一次同步成功", color = colors.tertiary, fontWeight = FontWeight.Bold)
                            }
                        }
                        Text(
                            if (latest == null) "尚無更新紀錄" else "更新於 ${timeText(latest)}",
                            Modifier.padding(top = 6.dp, bottom = 4.dp), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                        )
                        DataBlock("登入名單", "%,d 人".format(Locale.US, login.rosterCount), login.rosterSavedAt, login.updateError, "SyncRoster", separateTimes)
                        DataBlock("車輛資料", "%,d 筆".format(Locale.US, certificates.count), certificates.savedAt, certificates.updateError, "SyncCertificates", separateTimes)
                        DataBlock("承攬商資料", "%,d 筆".format(Locale.US, contractors.count), contractors.savedAt, contractors.updateError, "SyncContractors", separateTimes)
                    }
                }
            }
            item {
                Button(
                    onClick = onSync, shape = shape, enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = ActionBlue, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("SyncNow"),
                ) {
                    TabIcon(AppTab.SYNC)
                    Text(if (busy) "同步中…" else "立即同步", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            item {
                Text("每小時自動同步。無法連線時沿用手機上的資料。", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            item {
                Surface(shape = shape, border = border) {
                    Column(Modifier.fillMaxWidth()) {
                        TextButton(
                            onClick = {
                                expanded = !expanded
                                Log.i(TAG, "同步紀錄展開=$expanded")
                            },
                            modifier = Modifier.fillMaxWidth().testTag("SyncLogToggle"), shape = shape, contentPadding = PaddingValues(horizontal = 16.dp),
                        ) {
                            Text(if (expanded) "▾  同步紀錄" else "▸  同步紀錄", Modifier.weight(1f), color = colors.onSurface, style = MaterialTheme.typography.bodyLarge)
                        }
                        if (expanded) {
                            HorizontalDivider()
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(if (log.isEmpty()) "目前沒有同步紀錄" else "最近 ${SyncLog.MAX_ENTRIES} 筆", color = colors.onSurfaceVariant)
                                log.forEach {
                                    Text("${timeText(it.time)}　${it.text}", Modifier.testTag("SyncLogRow"), style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
            }
            item {
                Surface(
                    onClick = { showLicense = true }, shape = shape, border = border,
                    modifier = Modifier.fillMaxWidth().testTag("LicenseButton"),
                ) {
                    Text("▸  授權與原始碼", Modifier.padding(horizontal = 16.dp, vertical = 13.dp))
                }
            }
            item { login.user?.let { UserBar(it.name, onLogout) } }
        }
    }
}

@Composable
private fun DataBlock(title: String, count: String, savedAt: Long?, error: String?, tag: String, showTime: Boolean) {
    HorizontalDivider()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.testTag(tag), horizontalAlignment = Alignment.End) {
            Text(if (savedAt == null) "手機上沒有資料" else count)
            if (showTime && savedAt != null) {
                Text(timeText(savedAt), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (error != null) {
        Text(
            "上次更新失敗：$error" + if (savedAt != null) "，沿用本機資料" else "",
            Modifier.padding(bottom = 8.dp).testTag("${tag}Error"), color = MaterialTheme.colorScheme.error,
        )
    }
}

private fun timeText(millis: Long) = SimpleDateFormat("MM/dd HH:mm", Locale.US).format(Date(millis))

/** 登入的人與登出鈕。登出會清掉這次的盤查清單，所以要再確認一次。 */
@Composable
private fun UserBar(name: String, onLogout: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("登入者　$name", Modifier.weight(1f).testTag("UserName"))
        TextButton(onClick = { confirming = true }, modifier = Modifier.testTag("LogoutButton")) { Text("登出", color = MaterialTheme.colorScheme.error) }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            // 對話框是另一個視窗，不會沿用 MainActivity 的設定
            modifier = Modifier.semantics { testTagsAsResourceId = true },
            title = { Text("要登出嗎？") },
            text = { Text("這次的盤查會結束並清空清單，照片仍加密保存在手機。") },
            confirmButton = {
                TextButton(onClick = { confirming = false; onLogout() }, modifier = Modifier.testTag("LogoutConfirm")) { Text("登出") }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }, modifier = Modifier.testTag("LogoutCancel")) { Text("取消") }
            },
        )
    }
}
