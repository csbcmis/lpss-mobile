package org.lpss.mobile.scan

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.lpss.mobile.BuildConfig
import org.lpss.mobile.R
import org.lpss.mobile.TAG
import org.lpss.mobile.query.CertificateFields
import org.lpss.mobile.query.DetailPage
import org.lpss.mobile.query.PermitCheck
import org.lpss.mobile.query.PermitIndex
import org.lpss.mobile.query.PermitStatus
import org.lpss.mobile.ui.PatrolHeader
import org.lpss.mobile.ui.StatusLabel
import org.lpss.mobile.ui.Tone
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutionException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 分析解析度（橫式）；手機沒有這個尺寸時 CameraX 選最接近的 */
private val ANALYSIS_SIZE = Size(1920, 1080)

/** 錄影目標位元率：比 1080p 的預設高，減少壓縮失真（重播辨識用）；手機不支援會自動降低 */
private const val VIDEO_BIT_RATE = 20_000_000

@Composable
fun ScanScreen(vm: ScanViewModel, state: ScanUiState, permits: PermitIndex?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        Log.i(TAG, "相機權限：${if (it) "允許" else "拒絕"}")
        granted = it
    }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

    val rows = remember(state.accepted, state.unconfirmed) { (state.accepted + state.unconfirmed).sortedByDescending { it.wallMillis } }
    // 顯示時才比對：車證資料更新、跨日到期，清單都會跟著變
    val today = LocalDate.now()
    val checks = remember(rows, permits, today) { rows.associate { it.id to permits?.check(it.plate, today) } }
    var filter by remember { mutableStateOf<Tone?>(null) }
    val tones = remember(checks, rows) { rows.map { scanTone(it.confirmed, checks[it.id]) } }
    val visible = remember(rows, tones, filter) { rows.filterIndexed { i, _ -> filter == null || tones[i] == filter } }
    val listState = rememberLazyListState()
    var viewingId by remember { mutableStateOf<String?>(null) }
    var showHistory by remember { mutableStateOf(false) }

    // 看明細或歷史紀錄時換掉整個盤查畫面，相機隨之停止，不會邊看邊響
    val viewing = rows.firstOrNull { it.id == viewingId }
    if (viewing != null) {
        PlateDetail(viewing.plate, viewing.confirmed, viewing.wallMillis, viewing.photo, checks[viewing.id], today, vm, { viewingId = null }, modifier)
        return
    }
    if (showHistory) {
        HistoryScreen(vm, { showHistory = false }, modifier)
        return
    }

    // 盤查頁保持螢幕常亮：邊走邊盤查不會碰螢幕，螢幕自動關閉會讓相機停止、錄影中斷
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        Log.i(TAG, "盤查頁：螢幕保持常亮")
        onDispose {
            view.keepScreenOn = false
            Log.i(TAG, "離開盤查頁：取消螢幕常亮")
        }
    }

    var cameraFailed by remember { mutableStateOf(false) }

    Column(modifier.fillMaxSize()) {
        PatrolHeader("即時盤查")
        // clipToBounds：PreviewView 以縮放填滿，放大的部分會畫到範圍外蓋住下方元件
        Box(Modifier.fillMaxWidth().weight(0.46f).clipToBounds()) {
            if (granted) {
                CameraPreview(vm, state.videoOnly, state.combinedUnsupported) { cameraFailed = it }
                if (BuildConfig.TEST_TOOLS) LiveMetrics(state, Modifier.align(Alignment.TopStart).padding(end = 88.dp))
                if (!cameraFailed && !state.modelFailed && !state.videoOnly) {
                    Text("● 辨識中", Modifier.align(Alignment.TopEnd).padding(8.dp).background(Color.Black.copy(alpha = .75f), MaterialTheme.shapes.small).padding(6.dp), color = Color.White, style = MaterialTheme.typography.bodyMedium)
                }
                if (cameraFailed || state.modelFailed) {
                    Text(
                        if (cameraFailed) "相機無法使用，不能盤查。請重新開啟 App，仍不行請通知管理人員" else "辨識功能無法啟動，不能盤查。請通知管理人員",
                        Modifier.align(Alignment.Center).background(MaterialTheme.colorScheme.errorContainer).padding(16.dp).testTag("ScanError"),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            } else {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("需要相機權限才能盤查", Modifier.testTag("PermissionText"))
                    TextButton(onClick = { launcher.launch(Manifest.permission.CAMERA) }, modifier = Modifier.testTag("PermissionButton")) { Text("允許相機權限") }
                }
            }
        }
        if (BuildConfig.TEST_TOOLS) RecordBar(vm, state, granted)
        ScanStats(tones, filter) {
            filter = it
            listState.requestScrollToItem(0)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("本次盤查 · ${visible.size} 筆", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { vm.onScanCovered(); showHistory = true }, modifier = Modifier.testTag("HistoryButton")) { Text("歷史紀錄") }
        }
        HorizontalDivider()
        // 停在最上面時跟著顯示最新讀到的；LazyColumn 預設會停在原本那一列，新的會排在上方看不到。已經往下捲就不動
        DisposableEffect(visible.firstOrNull()?.id) {
            if (!listState.canScrollBackward) listState.requestScrollToItem(0)
            onDispose { }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(0.54f).testTag("ResultList"), listState) {
            if (visible.isEmpty()) item { Text(if (filter == null) "尚未讀到車牌" else "沒有符合的紀錄", Modifier.padding(16.dp)) }
            items(visible, key = { it.id }) { p ->
                ResultRow(p.plate, p.confirmed, p.wallMillis, p.thumb, checks[p.id]) {
                    vm.onScanCovered()
                    viewingId = p.id
                }
                HorizontalDivider()
            }
        }
    }
}

/** 測試版的錄影鈕與狀態。 */
@Composable
private fun RecordBar(vm: ScanViewModel, state: ScanUiState, granted: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.weight(1f))
        Button(
            onClick = vm::toggleRecording,
            enabled = granted,
            colors = if (state.recording) ButtonDefaults.buttonColors(containerColor = Color.Red) else ButtonDefaults.buttonColors(),
            modifier = Modifier.testTag("RecordButton"),
        ) {
            Text(
                if (state.recording) "停止錄影 %02d:%02d".format(state.recordSeconds / 60, state.recordSeconds % 60)
                else "開始錄影"
            )
        }
    }
    state.recordMessage?.let {
        Text(it, Modifier.padding(horizontal = 8.dp).testTag("RecordMessage"), style = MaterialTheme.typography.bodySmall)
    }
    if (state.videoOnly) {
        Text(
            "這支手機無法同時錄影與辨識：錄影期間只錄影不辨識",
            Modifier.padding(horizontal = 8.dp).testTag("VideoOnlyNotice"),
            color = Color.Red,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

internal fun scanTone(confirmed: Boolean, check: PermitCheck?): Tone {
    if (!confirmed) return Tone.Pending
    return when (check?.status) {
        PermitStatus.VALID -> Tone.Valid
        PermitStatus.EXPIRED -> Tone.Expired
        PermitStatus.NOT_FOUND -> Tone.Alert
        null -> Tone.Neutral
    }
}

private fun Tone.caption() = when (this) {
    Tone.Valid -> "有車證"
    Tone.Expired -> "車證過期"
    Tone.Alert -> "查無車證"
    Tone.Pending -> "待確認"
    Tone.Neutral -> "尚無車證資料"
}

@Composable
internal fun ScanStats(tones: List<Tone>, filter: Tone?, onChange: (Tone?) -> Unit) {
    val counts = remember(tones) { tones.groupingBy { it }.eachCount() }
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).testTag("ScanStatus")) {
        for (tone in listOf(null, Tone.Alert, Tone.Expired, Tone.Pending)) {
            val color = tone?.color() ?: MaterialTheme.colorScheme.primary
            val active = filter == tone
            Column(
                Modifier.weight(1f).background(if (active) color.copy(alpha = .1f) else Color.Transparent)
                    .selectable(active) {
                        Log.i(TAG, "盤查篩選：${if (active) null else tone}")
                        onChange(if (active) null else tone)
                    }.testTag("Filter_${tone?.name ?: "All"}").padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val count = if (tone == null) tones.size else counts[tone] ?: 0
                Text(count.toString(), color = color, style = MaterialTheme.typography.headlineSmall)
                Text(if (tone == Tone.Expired) "過期" else tone?.caption() ?: "全部紀錄", color = color, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** 即時盤查與歷史紀錄使用同一列，放大字體時將狀態移到車號下方。 */
@Composable
fun ResultRow(plate: String, confirmed: Boolean, wallMillis: Long, thumb: Bitmap?, check: PermitCheck?, onClick: () -> Unit) {
    val tone = scanTone(confirmed, check)
    BoxWithConstraints(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).clickable(onClick = onClick).testTag("ResultRow").padding(12.dp),
    ) {
        val width = maxWidth / LocalDensity.current.fontScale
        val stacked = width < 300.dp || tone == Tone.Neutral
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // 有些手機扣掉邊距後不到 360dp，門檻不能再高，否則小圖會不見
            if (width >= 320.dp) {
                Box(Modifier.width(68.dp)) {
                    thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().testTag("Thumbnail")) }
                }
            }
            Column(Modifier.weight(1f)) {
                Text(plate, style = MaterialTheme.typography.headlineSmall)
                if (stacked) StatusLabel(tone.caption(), tone, Modifier.testTag("PermitStatus"))
                val certificate = check?.certificates?.firstOrNull()?.takeIf { confirmed }
                Text(
                    listOfNotNull(timeFormat.format(Date(wallMillis)), certificate?.name, certificate?.unit).filter { it.isNotBlank() }.joinToString(" · "),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (!stacked) StatusLabel(tone.caption(), tone, Modifier.testTag("PermitStatus"))
        }
    }
}

/** 照片與車證明細；盤查清單與歷史紀錄共用。照片有加密，只能在 App 內看。[date] 用來判斷過期。 */
@Composable
fun PlateDetail(
    plate: String,
    confirmed: Boolean,
    wallMillis: Long,
    photo: File?,
    check: PermitCheck?,
    date: LocalDate,
    vm: ScanViewModel,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    BackHandler(onBack = onClose)
    var failed by remember { mutableStateOf(false) }
    val image by produceState<ImageBitmap?>(null, photo) {
        value = withContext(Dispatchers.IO) {
            photo?.let(vm::loadPhoto)?.jpeg?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap()
        }
        failed = photo != null && value == null
    }
    DetailPage("$plate${if (confirmed) "" else "（待確認）"}", onClose, modifier) {
        Text(detailTimeFormat.format(Date(wallMillis)), Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodyMedium)
        var saveMessage by remember { mutableStateOf<String?>(null) }
        image?.let { bitmap ->
            var enlarged by remember { mutableStateOf(false) }
            if (enlarged) PhotoViewer(bitmap) { enlarged = false }
            Box(Modifier.padding(bottom = 12.dp)) {
                Image(bitmap, contentDescription = "放大盤查照片", modifier = Modifier.fillMaxWidth().testTag("PlatePhoto").clickable {
                    Log.i(TAG, "放大盤查照片")
                    enlarged = true
                }, contentScale = ContentScale.FillWidth)
                Text("放大", Modifier.align(Alignment.TopEnd).padding(8.dp).background(Color.Black.copy(alpha = .6f), MaterialTheme.shapes.small).padding(6.dp), color = Color.White)
                if (photo != null) SaveToAlbum(photo, vm, { saveMessage = it }, Modifier.align(Alignment.BottomEnd).padding(8.dp))
            }
        }
        saveMessage?.let { Text(it, Modifier.testTag("SaveMessage")) }
        if (failed) Text("照片打不開", color = MaterialTheme.colorScheme.error)
        val tone = scanTone(confirmed, check)
        if (!confirmed) Text("待確認，請先核對照片中的車號。", color = Tone.Pending.color())
        if (check?.certificates.isNullOrEmpty()) StatusLabel(tone.caption(), tone)
        check?.certificates?.forEachIndexed { i, certificate ->
            if (i > 0) HorizontalDivider()
            CertificateFields(certificate, date)
        }
    }
}

@Composable
private fun PhotoViewer(bitmap: ImageBitmap, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn)) {
        // 對話框是另一個視窗，要另外設 testTagsAsResourceId
        BoxWithConstraints(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }.background(Color.Black).clipToBounds()) {
            var zoom by remember { mutableStateOf(2f) }
            var offset by remember { mutableStateOf(Offset.Zero) }
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val transform = rememberTransformableState { change, pan, _ ->
                zoom = (zoom * change).coerceIn(1f, 5f)
                val x = width * (zoom - 1) / 2
                val y = height * (zoom - 1) / 2
                offset = Offset((offset.x + pan.x).coerceIn(-x, x), (offset.y + pan.y).coerceIn(-y, y))
            }
            Image(bitmap, "盤查照片，可雙指縮放", Modifier.fillMaxSize().transformable(transform).graphicsLayer {
                scaleX = zoom
                scaleY = zoom
                translationX = offset.x
                translationY = offset.y
            })
            Button(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(16.dp).testTag("PhotoClose")) { Text("關閉") }
        }
    }
}

/** 疊在照片上的存到相簿按鈕；存出去就沒有加密，所以先確認。 */
@Composable
private fun SaveToAlbum(photo: File, vm: ScanViewModel, onResult: (String) -> Unit, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    var confirming by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    // 半透明黑底：照片太亮或太暗都看得清楚
    IconButton(
        onClick = { confirming = true },
        enabled = !saving,
        modifier = modifier.size(48.dp).background(Color.Black.copy(alpha = 0.5f), CircleShape).testTag("SaveToAlbum"),
    ) {
        if (saving) {
            CircularProgressIndicator(Modifier.size(24.dp), color = Color.White)
        } else {
            Icon(painterResource(R.drawable.ic_download), contentDescription = "存到相簿", tint = Color.White)
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            // 對話框是另一個視窗，不會沿用 MainActivity 的設定
            modifier = Modifier.semantics { testTagsAsResourceId = true },
            title = { Text("存到相簿？") },
            text = { Text("相簿裡的照片沒有加密，其他 App 也看得到，而且不會自動刪除，用完請自行刪除。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        saving = true
                        scope.launch {
                            onResult(vm.saveToAlbum(photo)?.let { "已存到相簿（$it）" } ?: "存到相簿失敗")
                            saving = false
                        }
                    },
                    modifier = Modifier.testTag("SaveConfirm"),
                ) { Text("儲存") }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }, modifier = Modifier.testTag("SaveCancel")) { Text("取消") }
            },
        )
    }
}

private val detailTimeFormat = SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.US)
private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

/**
 * 相機預覽＋分析＋錄影。預覽與分析綁同一個 ViewPort，分析影像的 cropRect＝畫面上看得到的範圍。
 * 切換只錄影模式會重新綁定；離開盤查 tab 時解除綁定（錄影也隨之結束）。
 *
 * 綁定順序：預覽＋分析＋錄影 → 綁不起來改綁預覽＋分析（並記下這支手機不支援，錄影時改綁 [videoOnly] 的預覽＋錄影）。
 */
@Composable
private fun CameraPreview(vm: ScanViewModel, videoOnly: Boolean, combinedUnsupported: Boolean, onFailed: (Boolean) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            // COMPATIBLE（TextureView）：預設的 SurfaceView 在 FILL_CENTER 放大時不受 Compose 版面裁切，
            // 畫面會蓋到下面的解析度切換與結果清單（模擬器實際發生）
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }

    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

    LaunchedEffect(videoOnly) {
        val ready = withContext(Dispatchers.IO) { cameraProvider(context) }
        if (ready == null) {
            onFailed(true)
            return@LaunchedEffect
        }
        provider = ready
        // ViewPort 要等 PreviewView 排版完成才拿得到
        while (previewView.viewPort == null) delay(50)
        val viewPort = previewView.viewPort!!

        val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            ANALYSIS_SIZE,
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        )
                    )
                    .build()
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        analysis.setAnalyzer(vm.analysisExecutor, vm.analyzer)
        val video = VideoCapture.withOutput(
            Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD)))
                .setTargetVideoEncodingBitRate(VIDEO_BIT_RATE)
                .build()
        )

        val attempts: List<List<UseCase>> = when {
            videoOnly -> listOf(listOf(preview, video))
            !BuildConfig.TEST_TOOLS || combinedUnsupported -> listOf(listOf(preview, analysis))
            else -> listOf(listOf(preview, analysis, video), listOf(preview, analysis))
        }
        var combinedFailed = false
        var bound = false
        for ((i, useCases) in attempts.withIndex()) {
            val group = UseCaseGroup.Builder().setViewPort(viewPort).apply { useCases.forEach(::addUseCase) }.build()
            try {
                ready.unbindAll()
                ready.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, group)
                val hasVideo = video in useCases
                Log.i(
                    TAG,
                    "相機綁定完成：要求 $ANALYSIS_SIZE，" +
                        (if (analysis in useCases) "實際分析 ${analysis.resolutionInfo?.resolution}" else "不分析") + "，" +
                        (if (hasVideo) "錄影 ${video.resolutionInfo?.resolution}" else "不錄影"),
                )
                vm.onCameraBound(if (hasVideo) video else null, combinedFailed)
                bound = true
                break
            } catch (e: Exception) {
                Log.e(TAG, "相機綁定失敗（${useCases.size} 個 use case）", e)
                if (i == 0 && useCases.size == 3) combinedFailed = true
            }
        }
        onFailed(!bound)
    }

    DisposableEffect(Unit) {
        onDispose {
            // 不可在這裡重新取得：初始化失敗過的話會在主執行緒一直等，畫面卡死
            provider?.unbindAll()
            vm.onCameraUnbound()
            Log.i(TAG, "相機解除綁定")
        }
    }
}

/** 相機被停用或故障時 CameraX 初始化會失敗，回傳 null。 */
private fun cameraProvider(context: Context): ProcessCameraProvider? = try {
    ProcessCameraProvider.getInstance(context).get()
} catch (e: ExecutionException) {
    Log.e(TAG, "相機初始化失敗", e)
    null
}

/** `PowerManager.currentThermalStatus` 的白話（3 以上手機會降速） */
private fun thermalText(status: Int?): String = when (status) {
    null -> "-"
    0 -> "正常"
    1 -> "微溫"
    2 -> "偏熱"
    3 -> "過熱（降速）"
    4 -> "嚴重過熱"
    else -> "危險（$status）"
}

/**
 * 預覽左上角的即時數字：階段 1 判斷「手機跑不跑得動」用（目標每秒 5 幀、底線 3；溫度過熱會降速）。
 * 切到「實測數據」tab 會結束盤查，所以盤查中的即時數字放在這裡。
 */
@Composable
private fun LiveMetrics(state: ScanUiState, modifier: Modifier) {
    val s = state.system
    Text(
        "每秒 %.0f 幀｜每幀 %d 毫秒（取圖 %d＋找牌 %d＋讀字 %d）\n溫度%s｜電池 %s°C %s%%｜畫面 %s".format(
            state.fps, state.avgTotalMs, state.avgConvertMs, state.avgDetectMs, state.avgOcrMs,
            thermalText(s?.thermalStatus), s?.batteryTempC ?: "-", s?.batteryLevel ?: "-", state.frameSize,
        ),
        color = Color.White,
        fontSize = 12.sp,
        modifier = modifier.background(Color.Black.copy(alpha = 0.5f)).padding(4.dp).testTag("LiveMetrics"),
    )
}
