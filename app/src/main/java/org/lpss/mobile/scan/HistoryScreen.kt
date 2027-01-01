package org.lpss.mobile.scan

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.lpss.mobile.query.PageHeader
import org.lpss.mobile.ui.Tone
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 歷史紀錄：選日期看那天盤查的車，車證是盤查當時的結果。 */
@Composable
fun HistoryScreen(vm: ScanViewModel, onClose: () -> Unit, modifier: Modifier) {
    /** 依日期分組，新的在前；null＝讀取中 */
    val days by produceState<Map<LocalDate, List<HistoryEntry>>?>(null) { value = vm.loadHistory().groupBy { dateOf(it.record) } }
    var selected by remember { mutableStateOf<LocalDate?>(null) }
    var viewing by remember { mutableStateOf<HistoryEntry?>(null) }
    val listState = rememberLazyListState()
    val dateState = rememberLazyListState()
    var filter by remember { mutableStateOf<Tone?>(null) }

    viewing?.let {
        val r = it.record
        PlateDetail(r.plate, r.confirmed, r.wallMillis, it.photo, r.check, dateOf(r), vm, { viewing = null }, modifier)
        return
    }
    BackHandler(onBack = onClose)
    val today = LocalDate.now()
    val dates = remember(days, today) {
        ((0L until ScanHistory.KEEP_DAYS).map { today.minusDays(it) } + days.orEmpty().keys).distinct().sortedDescending()
    }
    val day = selected ?: days?.keys?.maxOrNull() ?: today
    val entries = days?.get(day).orEmpty()
    val tones = remember(entries) { entries.map { scanTone(it.record.confirmed, it.record.check) } }
    val visible = remember(entries, filter) { entries.filterIndexed { i, _ -> filter == null || tones[i] == filter } }
    Column(modifier.fillMaxSize()) {
        PageHeader("歷史紀錄", onClose)
        LazyRow(Modifier.padding(horizontal = 12.dp), state = dateState, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(dates) { date ->
                FilterChip(
                    date == day,
                    {
                        selected = date
                        filter = null
                        listState.requestScrollToItem(0)
                    },
                    { Text("${date.format(chipFormat)}（${days?.get(date)?.size ?: 0}）", maxLines = 1) },
                    Modifier.testTag("HistoryDay_${date.format(DateTimeFormatter.BASIC_ISO_DATE)}"),
                )
            }
        }
        ScanStats(tones, filter) {
            filter = it
            listState.requestScrollToItem(0)
        }
        LazyColumn(Modifier.fillMaxSize().testTag("HistoryList"), listState) {
            item {
                Text("保留 ${ScanHistory.KEEP_DAYS} 天，超過的連同照片自動刪除。", Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                if (visible.isEmpty()) Text(if (days == null) "讀取中…" else "沒有紀錄", Modifier.padding(16.dp).testTag("HistoryStatus"))
                HorizontalDivider()
            }
            items(visible, key = { entry -> entry.photo?.path ?: "${entry.record.wallMillis}-${entry.record.id}" }) {
                val r = it.record
                // 捲到才解密
                val thumbnail by produceState<Bitmap?>(null) { value = withContext(Dispatchers.IO) { it.photo?.let(vm::loadThumbnail) } }
                ResultRow(r.plate, r.confirmed, r.wallMillis, thumbnail, r.check) { viewing = it }
                HorizontalDivider()
            }
        }
    }
}

private val chipFormat = DateTimeFormatter.ofPattern("MM/dd")

private fun dateOf(record: ScanRecord): LocalDate = Instant.ofEpochMilli(record.wallMillis).atZone(ZoneId.systemDefault()).toLocalDate()
