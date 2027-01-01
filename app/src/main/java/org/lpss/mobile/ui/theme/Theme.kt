package org.lpss.mobile.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val Light = lightColorScheme(
    primary = ActionBlue, onPrimary = Color.White, secondary = Navy, tertiary = Color(0xFF087A50),
    background = Paper, onBackground = Color(0xFF122942),
    surface = Color.White, onSurface = Color(0xFF122942), onSurfaceVariant = Color(0xFF53677E),
    surfaceContainer = Color.White, surfaceContainerHigh = Paper, surfaceVariant = Paper,
    secondaryContainer = Color(0xFFDBEBFF), onSecondaryContainer = Navy,
    outlineVariant = Color(0xFFDBE4ED), error = Color(0xFFC62828),
)

private val Dark = darkColorScheme(
    primary = NightBlue, onPrimary = Navy, secondary = NightBlue, tertiary = Color(0xFF6CDEB1),
    background = NightPaper, onBackground = Color(0xFFEDF5FF),
    surface = Color(0xFF13263B), onSurface = Color(0xFFEDF5FF), onSurfaceVariant = Color(0xFFAEC1D7),
    surfaceContainer = Color(0xFF13263B), surfaceContainerHigh = Navy, surfaceVariant = Navy,
    secondaryContainer = Navy, onSecondaryContainer = NightBlue,
    outlineVariant = Color(0xFF30465E), error = Color(0xFFFF9898),
)

@Composable
fun LPSSMobileTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) Dark else Light,
        typography = Typography,
        shapes = Shapes(medium = RoundedCornerShape(12.dp)),
        content = content,
    )
}
