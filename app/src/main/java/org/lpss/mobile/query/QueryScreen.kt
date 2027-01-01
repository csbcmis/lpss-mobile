package org.lpss.mobile.query

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.lpss.mobile.ui.PatrolHeader
import org.lpss.mobile.ui.StatusLabel
import org.lpss.mobile.ui.Tone
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale

/** 查詢頁：車輛與承攬商人員。 */
@Composable
fun QueryScreen(vm: QueryViewModel, modifier: Modifier = Modifier) {
    val state by vm.state.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val certificate = state.certificate
    val contractor = state.contractor
    val listState = rememberLazyListState()
    BackHandler(certificate != null || contractor != null, vm::closeDetail)
    when {
        certificate != null -> CertificateDetail(certificate, today, vm::closeDetail, modifier)
        contractor != null -> ContractorDetail(contractor, today, vm::closeDetail, modifier)
        else -> Column(modifier.fillMaxSize()) {
            PatrolHeader("資料查詢")
            SearchPage(vm, state, today, listState)
        }
    }
}

@Composable
private fun SearchPage(vm: QueryViewModel, state: QueryUiState, today: LocalDate, listState: LazyListState) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val inputFocus = remember { FocusRequester() }
    var letters by rememberSaveable { mutableStateOf(false) }
    val search = {
        // 只收鍵盤、不清焦點：用實體鍵盤時焦點會跳到「車輛」，再按 Enter 就變成點它
        keyboard?.hide()
        vm.search()
    }
    // 條件和結果放同一個捲動清單：字放大時條件區很高，分開的話結果會沒有空間
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("QueryList"), state = listState) {
        item {
            DataStatus(state)
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(MaterialTheme.shapes.medium)) {
                QueryTarget.entries.forEach { target ->
                    val selected = target == state.target
                    Surface(
                        selected = selected,
                        onClick = { if (!selected) vm.selectTarget(target) },
                        modifier = Modifier.weight(1f).testTag("Target_${target.name}"),
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                    ) {
                        Text("${target.label}查詢", Modifier.padding(vertical = 13.dp), textAlign = TextAlign.Center)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (state.target == QueryTarget.PERSON) "身分證號末 4 碼" else "車號、車證號、工號或身分證末 4 碼",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = { vm.onInput(""); inputFocus.requestFocus() }, modifier = Modifier.testTag("ClearButton"), enabled = state.input.isNotEmpty()) { Text("清除") }
            }
            OutlinedTextField(
                value = state.input,
                onValueChange = vm::onInput,
                placeholder = { Text(if (state.target == QueryTarget.PERSON) "例如 8821" else "例如 ABC-1234") },
                shape = MaterialTheme.shapes.medium,
                singleLine = true,
                trailingIcon = {
                    TextButton(onClick = { letters = !letters; inputFocus.requestFocus() }, modifier = Modifier.testTag("KeyboardButton")) {
                        Text(if (letters) "數字" else "英文")
                    }
                },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    keyboardType = if (letters) KeyboardType.Ascii else KeyboardType.Number,
                    imeAction = ImeAction.Search,
                ),
                keyboardActions = KeyboardActions(onSearch = { search() }),
                modifier = Modifier.fillMaxWidth().focusRequester(inputFocus).testTag("QueryInput"),
            )
            Button(
                onClick = search,
                shape = MaterialTheme.shapes.medium,
                enabled = state.targetData.savedAt != null && state.input.isNotBlank(),
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("QueryButton"),
            ) { Text("查詢") }
            (state.certificates ?: state.contractors)?.let {
                Text(if (it.isEmpty()) "查無資料" else "共 ${it.size} 筆", Modifier.testTag("QueryCount"), fontWeight = FontWeight.Bold)
            }
        }
        items(state.certificates.orEmpty()) { CertificateRow(it, today) { focus.clearFocus(); vm.open(it) } }
        items(state.contractors.orEmpty()) { ContractorRow(it, today) { focus.clearFocus(); vm.open(it) } }
    }
}

@Composable
private fun DataStatus(state: QueryUiState) {
    val data = state.targetData
    val time = data.savedAt?.let { SimpleDateFormat("MM/dd HH:mm", Locale.US).format(Date(it)) }
    Text(
        when {
            state.loading -> "讀取資料中…"
            state.updating -> "資料更新中…" + if (time == null) "" else "（目前為 $time）"
            data.updateError != null -> "更新失敗（${data.updateError}）\n" + if (time == null) "手機上沒有資料" else "沿用 $time 的資料"
            else -> "資料時間：${time ?: "尚未下載"}"
        },
        Modifier.padding(vertical = 8.dp).testTag("QueryStatus"),
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun CertificateRow(certificate: Certificate, today: LocalDate, onClick: () -> Unit) {
    ResultRow(
        title = "${certificate.plate}　${certificate.vehicleType}",
        status = if (certificate.isExpired(today)) "過期" else "有效",
        tone = if (certificate.isExpired(today)) Tone.Expired else Tone.Valid,
        lines = listOf(
            certificate.unit,
            "${certificate.name}　${certificate.personType}　${certificate.employment}",
            // 不是用車號查到的，要看得出是哪裡符合
            listOf(certificate.personId, certificate.permitNo).filter(String::isNotEmpty).joinToString("　車證 "),
        ),
        onClick = onClick,
    )
}

@Composable
private fun ContractorRow(contractor: Contractor, today: LocalDate, onClick: () -> Unit) {
    val banned = contractor.bans.any { it.isActive(today) }
    ResultRow(
        title = "${contractor.personId}　${contractor.kind}",
        status = when {
            banned -> "黑名單"
            contractor.bans.any { it.isUpcoming(today) } -> "黑名單未開始"
            contractor.bans.isNotEmpty() -> "曾列黑名單"
            else -> contractor.employment
        },
        tone = if (banned) Tone.Alert else Tone.Neutral,
        lines = listOf(contractor.vendor, contractor.name),
        onClick = onClick,
    )
}

@Composable
private fun ResultRow(title: String, status: String, tone: Tone, lines: List<String>, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surface).clickable(onClick = onClick).padding(12.dp).testTag("QueryRow")) {
        Row {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            StatusLabel(status, tone)
        }
        lines.filter { it.isNotBlank() }.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun CertificateDetail(certificate: Certificate, today: LocalDate, onClose: () -> Unit, modifier: Modifier) {
    DetailPage("車輛查詢明細", onClose, modifier) { CertificateFields(certificate, today) }
}

/** 一張車證的所有欄位；查詢明細與盤查照片共用。 */
@Composable
fun CertificateFields(certificate: Certificate, today: LocalDate) {
    val expired = certificate.isExpired(today)
    Column {
        Text(certificate.plate, Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.headlineSmall)
        StatusLabel(if (expired) "車證過期" else "有車證", if (expired) Tone.Expired else Tone.Valid)
        Field("到期日", certificate.expiry.ifEmpty { "不過期" }, if (expired) Tone.Expired.color() else Color.Unspecified)
        Field("車輛類型", certificate.vehicleType)
        Field("車證號", certificate.permitNo)
        Text("人員資料", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
        Field("證號", certificate.personId)
        Field("姓名", certificate.name)
        Field("單位", certificate.unit)
        Field("人員類型", certificate.personType)
        Field("人員狀態", certificate.employment)
        Field("年度", certificate.year)
        Field("有效開始日期", certificate.startDate)
        Field("有效結束日期", certificate.endDate)
        Field("註解", certificate.remark)
    }
}

@Composable
private fun ContractorDetail(contractor: Contractor, today: LocalDate, onClose: () -> Unit, modifier: Modifier) {
    DetailPage("承攬商查詢明細", onClose, modifier) {
        contractor.bans.forEach {
            val period = "${it.start} ～ ${it.end.ifEmpty { "沒有期限" }}"
            when {
                it.isActive(today) -> Field("黑名單", period, MaterialTheme.colorScheme.error)
                it.isUpcoming(today) -> Field("黑名單（還沒開始）", period)
                else -> Field("曾列黑名單", period)
            }
        }
        Field("證號", contractor.personId)
        Field("姓名", contractor.name)
        Field("單位", contractor.vendor)
        Field("在職狀態", contractor.employment)
        Field("承攬商類型", contractor.kind)
        Field("合約到期日", contractor.contractEnd.ifEmpty { if (contractor.kind == "長約") "沒有合約" else "" })
        Field("申請起日", contractor.applyStart)
        Field("申請迄日", contractor.applyEnd)
    }
}

/** 明細頁：頁首與可捲動的內容；查詢與盤查共用。 */
@Composable
fun DetailPage(title: String, onClose: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxSize()) {
        PageHeader(title, onClose)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("DetailPage")) { content() }
    }
}

/** 第二層頁面的頁首：返回鍵與標題。 */
@Composable
fun PageHeader(title: String, onBack: () -> Unit) = PatrolHeader(title, onBack)

/** 沒有資料的欄位不顯示。 */
@Composable
private fun Field(label: String, value: String, color: Color = Color.Unspecified) {
    if (value.isEmpty()) return
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(.4f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(.6f), style = MaterialTheme.typography.titleMedium, color = color, textAlign = TextAlign.End)
    }
    HorizontalDivider()
}
