package org.lpss.mobile.sync

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.lpss.mobile.TAG
import org.lpss.mobile.query.PageHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** 授權頁：AGPL-3.0 要求讓使用者看得到授權、無擔保聲明與怎麼取得原始碼。全文由建置時放進 assets（build.gradle.kts）。 */
@Composable
fun LicenseScreen(onClose: () -> Unit, modifier: Modifier = Modifier) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val lines by produceState(emptyList<String>()) {
        value = withContext(Dispatchers.IO) {
            listOf("THIRD_PARTY_NOTICES.md", "LICENSE").flatMap { name ->
                try {
                    context.assets.open(name).bufferedReader().use { it.readLines() } + ""
                } catch (e: IOException) {
                    Log.e(TAG, "讀不到授權檔 $name", e)
                    listOf("讀不到 $name")
                }
            }
        }
    }
    Column(modifier.fillMaxSize()) {
        PageHeader("授權", onClose)
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("LicenseList")) {
            item {
                Text(
                    "這個 App 以 GNU AGPL-3.0 授權，可以依授權條款使用、修改與散布，不提供任何擔保。\n\n" +
                        "完整原始碼與辨識模型請向提供這支 App 的單位索取。",
                    Modifier.padding(vertical = 8.dp).testTag("LicenseSummary"),
                )
                HorizontalDivider(Modifier.padding(bottom = 8.dp))
            }
            items(lines) { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
