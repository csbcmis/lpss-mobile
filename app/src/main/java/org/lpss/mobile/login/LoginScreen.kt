package org.lpss.mobile.login

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.lpss.mobile.BuildConfig
import org.lpss.mobile.ui.PatrolHeader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 登入頁：識別證圖示、標題、刷卡提示、底部名單狀態。 */
@Composable
fun LoginScreen(state: LoginUiState, onEmpId: (String) -> Unit, onPassword: (String, String) -> Unit) {
    val passwordLogin = state.nfc == NfcStatus.UNSUPPORTED && state.sharedLogin
    // testTagsAsResourceId：理由同 MainActivity
    Surface(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
        Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            PatrolHeader("停車場盤查")
            Box(Modifier.weight(1f).padding(24.dp), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    BadgeIcon()
                    Spacer(Modifier.height(24.dp))
                    Text(
                        when (state.nfc) {
                            NfcStatus.READY -> "請感應員工證"
                            NfcStatus.OFF -> "請開啟 NFC"
                            NfcStatus.UNSUPPORTED -> when {
                                passwordLogin -> "請輸入帳號密碼"
                                state.debug -> "測試版登入"
                                else -> "無法感應員工證"
                            }
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        when (state.nfc) {
                            NfcStatus.READY -> "將識別證貼近手機背面的 NFC 感應區"
                            NfcStatus.OFF -> "NFC 沒有開啟，請到手機設定開啟"
                            NfcStatus.UNSUPPORTED -> "這支手機沒有 NFC，不能刷卡登入"
                        },
                        modifier = Modifier.testTag("LoginHint"),
                        fontSize = 16.sp,
                        lineHeight = 28.sp,
                        textAlign = TextAlign.Center,
                    )
                    state.error?.let {
                        Spacer(Modifier.height(16.dp))
                        Text(
                            it,
                            modifier = Modifier.testTag("LoginError"),
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 18.sp,
                            lineHeight = 26.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                    if (passwordLogin) {
                        Spacer(Modifier.height(24.dp))
                        PasswordLogin(onPassword)
                    }
                    if (state.debug) {
                        Spacer(Modifier.height(32.dp))
                        DebugLogin(onEmpId)
                    }
                }
            }
            val time = state.rosterSavedAt?.let { SimpleDateFormat("MM/dd HH:mm", Locale.US).format(Date(it)) }
            Text(
                when {
                    state.fakeRoster -> "Debug 假名單"
                    state.updating -> "名單更新中…"
                    state.updateError != null -> "名單更新失敗（${state.updateError}）\n" + if (time == null) "手機上沒有名單" else "沿用 $time 的名單"
                    else -> "名單更新：${time ?: "尚未下載"}"
                },
                modifier = Modifier.testTag("RosterStatus"),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            // 建置日期＋commit 代號
            Text(
                "版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.GIT_COMMIT}）" + if (state.debug) "測試版" else "",
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp).testTag("LoginVersion"),
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** 密碼不用 rememberSaveable，不寫進系統保存的畫面狀態。 */
@Composable
private fun PasswordLogin(onPassword: (String, String) -> Unit) {
    var account by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = account,
            onValueChange = { account = it },
            label = { Text("帳號") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().testTag("AccountInput"),
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("密碼") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onPassword(account, password) }),
            modifier = Modifier.fillMaxWidth().testTag("PasswordInput"),
        )
        Button(
            onClick = { onPassword(account, password) },
            modifier = Modifier.fillMaxWidth().testTag("PasswordLoginButton"),
        ) { Text("登入") }
    }
}

@Composable
private fun DebugLogin(onEmpId: (String) -> Unit) {
    var empId by rememberSaveable { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = empId,
            onValueChange = { empId = it },
            label = { Text("工號（Debug）") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onEmpId(empId) }),
            modifier = Modifier.weight(1f).testTag("EmpIdInput"),
        )
        Button(onClick = { onEmpId(empId) }, modifier = Modifier.testTag("LoginButton")) { Text("登入") }
    }
}

/** 識別證圖示：外框、大頭照、右側三條文字線。 */
@Composable
private fun BadgeIcon() {
    val color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(width = 120.dp, height = 88.dp)) {
        val line = 6.dp.toPx()
        val w = size.width
        val h = size.height
        drawRoundRect(
            color,
            topLeft = Offset(line / 2, line / 2),
            size = Size(w - line, h - line),
            cornerRadius = CornerRadius(12.dp.toPx()),
            style = Stroke(line),
        )
        drawCircle(color, radius = h * 0.13f, center = Offset(w * 0.3f, h * 0.36f))
        drawArc(
            color,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = true,
            topLeft = Offset(w * 0.16f, h * 0.55f),
            size = Size(w * 0.28f, h * 0.4f),
        )
        listOf(0.32f, 0.5f, 0.68f).forEach { y ->
            drawLine(color, Offset(w * 0.57f, h * y), Offset(w * 0.83f, h * y), line, StrokeCap.Round)
        }
    }
}
