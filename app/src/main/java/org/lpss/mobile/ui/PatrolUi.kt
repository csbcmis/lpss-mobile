package org.lpss.mobile.ui

import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.lpss.mobile.R
import org.lpss.mobile.TAG
import org.lpss.mobile.scan.AppTab
import org.lpss.mobile.ui.theme.Navy

val LocalNight = compositionLocalOf<MutableState<Boolean>?> { null }

@Composable
fun PatrolHeader(title: String, back: (() -> Unit)? = null) {
    val night = LocalNight.current
    Surface(color = Navy, contentColor = Color.White) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (back == null) {
                Text("LPSS", Modifier.padding(horizontal = 8.dp), fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic, fontSize = 21.sp)
                VerticalDivider(Modifier.height(22.dp), color = Color.White.copy(alpha = .35f))
            } else {
                IconButton(onClick = back, modifier = Modifier.testTag("BackButton")) {
                    Icon(painterResource(R.drawable.ic_arrow_back), "返回")
                }
            }
            Text(title, Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.titleLarge)
            if (night != null) {
                val label = if (night.value) "切換淺色" else "切換深色"
                IconButton(onClick = {
                    night.value = !night.value
                    Log.i(TAG, label)
                }, modifier = Modifier.testTag("ThemeButton").semantics { contentDescription = label }) {
                    Text(if (night.value) "☀" else "☾", fontSize = 24.sp, color = Color.White)
                }
            }
        }
    }
}

@Composable
fun TabIcon(tab: AppTab) {
    val tint = LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        scale(size.width / 24f, pivot = Offset.Zero) {
            fun line(x: Int, y: Int, endX: Int, endY: Int) =
                drawLine(tint, Offset(x.toFloat(), y.toFloat()), Offset(endX.toFloat(), endY.toFloat()), 2f)
            when (tab) {
                AppTab.SCAN -> {
                    for (x in listOf(3, 21)) for (y in listOf(3, 21)) {
                        line(x, y, if (x == 3) 8 else 16, y)
                        line(x, y, x, if (y == 3) 8 else 16)
                    }
                    line(2, 12, 22, 12)
                }
                AppTab.QUERY -> {
                    drawCircle(tint, 7f, Offset(10f, 10f), style = Stroke(2f))
                    line(15, 15, 21, 21)
                }
                AppTab.SYNC -> {
                    drawArc(tint, 15f, 150f, false, Offset(3f, 3f), androidx.compose.ui.geometry.Size(18f, 18f), style = Stroke(2f))
                    drawArc(tint, 195f, 150f, false, Offset(3f, 3f), androidx.compose.ui.geometry.Size(18f, 18f), style = Stroke(2f))
                    line(3, 14, 3, 20)
                    line(3, 14, 9, 14)
                    line(21, 10, 21, 4)
                    line(21, 10, 15, 10)
                }
                AppTab.METRICS -> {
                    line(5, 20, 5, 12)
                    line(12, 20, 12, 4)
                    line(19, 20, 19, 8)
                }
            }
        }
    }
}

enum class Tone(val symbol: String) {
    Valid("✓"), Expired("◷"), Alert("⚠"), Pending("?"), Neutral("—");

    @Composable
    fun color(): Color {
        val colors = MaterialTheme.colorScheme
        return when (this) {
            Valid -> colors.tertiary
            Expired -> if (colors.surface.luminance() < .5f) Color(0xFFFFBD75) else Color(0xFFB45309)
            Alert -> colors.error
            Pending -> colors.primary
            Neutral -> colors.onSurfaceVariant
        }
    }
}

@Composable
fun StatusLabel(text: String, tone: Tone, modifier: Modifier = Modifier) {
    val color = tone.color()
    Surface(modifier, shape = RoundedCornerShape(7.dp), color = color.copy(alpha = .09f), contentColor = color) {
        Text("${tone.symbol} $text", Modifier.padding(horizontal = 8.dp, vertical = 5.dp), style = MaterialTheme.typography.labelMedium)
    }
}
