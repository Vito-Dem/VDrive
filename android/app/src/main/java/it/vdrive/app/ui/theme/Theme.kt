package it.vdrive.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object VDriveColors {
    val Background = Color(0xFF0E0F12)
    val Surface = Color(0xFF17191E)
    val SurfaceHigh = Color(0xFF20232A)
    val Outline = Color(0xFF30343D)
    val TextPrimary = Color(0xFFF3F4F6)
    val TextSecondary = Color(0xFFA7ADB8)
    val Red = Color(0xFFD92B3A)
    val RedText = Color(0xFFFF6B6B)
    val Good = Color(0xFF4ADE80)
    val Warning = Color(0xFFFBBF24)
    val Route = Color(0xFF3987E5)
}

private val colors = darkColorScheme(
    primary = VDriveColors.Red,
    onPrimary = Color.White,
    primaryContainer = VDriveColors.SurfaceHigh,
    onPrimaryContainer = VDriveColors.TextPrimary,
    secondary = VDriveColors.RedText,
    background = VDriveColors.Background,
    onBackground = VDriveColors.TextPrimary,
    surface = VDriveColors.Surface,
    onSurface = VDriveColors.TextPrimary,
    surfaceVariant = VDriveColors.SurfaceHigh,
    onSurfaceVariant = VDriveColors.TextSecondary,
    outline = VDriveColors.Outline,
)

private val typography = Typography(
    headlineMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 34.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp),
)

/** Cifre a larghezza fissa, così i numeri non ballano quando cambiano. */
val MetricNumber = TextStyle(
    fontWeight = FontWeight.Bold,
    fontSize = 26.sp,
    lineHeight = 30.sp,
    fontFeatureSettings = "tnum",
)

@Composable
fun VDriveTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = typography, content = content)
}
