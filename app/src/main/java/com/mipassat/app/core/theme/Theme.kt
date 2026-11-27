package com.mipassat.app.core.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.mipassat.app.domain.Status

/** Paleta HUD: fondo casi negro azulado, cian de instrumentación, ámbar para el combustible. */
object Hud {
    val Background = Color(0xFF070B10)
    val BackgroundTop = Color(0xFF0C1622)
    val Surface = Color(0x14FFFFFF)        // cristal: blanco al 8 %
    val SurfaceStrong = Color(0x22FFFFFF)
    val Stroke = Color(0x2639D0FF)
    val Cyan = Color(0xFF39D0FF)
    val CyanDim = Color(0xFF1B6F8F)
    val Text = Color(0xFFE7F1F8)
    val TextMuted = Color(0xFF8BA0B2)
    val Amber = Color(0xFFFFB547)
    val AmberDeep = Color(0xFFFF8A1F)
    val Green = Color(0xFF3DDC97)
    val Red = Color(0xFFFF5A5F)

    fun status(s: Status): Color = when (s) {
        Status.OK -> Green
        Status.SOON -> Amber
        Status.OVERDUE -> Red
        Status.UNKNOWN -> TextMuted
    }
}

private val scheme = darkColorScheme(
    primary = Hud.Cyan,
    onPrimary = Hud.Background,
    secondary = Hud.Amber,
    onSecondary = Hud.Background,
    background = Hud.Background,
    onBackground = Hud.Text,
    surface = Hud.Background,
    onSurface = Hud.Text,
    surfaceVariant = Color(0xFF111B26),
    onSurfaceVariant = Hud.TextMuted,
    outline = Hud.Stroke,
    error = Hud.Red,
)

private val base = FontFamily.SansSerif
private val typography = Typography(
    displaySmall = TextStyle(fontFamily = base, fontWeight = FontWeight.Light, fontSize = 34.sp, letterSpacing = (-0.5).sp),
    headlineSmall = TextStyle(fontFamily = base, fontWeight = FontWeight.SemiBold, fontSize = 22.sp),
    titleMedium = TextStyle(fontFamily = base, fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    bodyMedium = TextStyle(fontFamily = base, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = base, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = base, fontWeight = FontWeight.Medium, fontSize = 10.sp, letterSpacing = 1.4.sp),
    labelMedium = TextStyle(fontFamily = base, fontWeight = FontWeight.Medium, fontSize = 12.sp, letterSpacing = 0.8.sp),
)

/** Modo oscuro siempre: es la estética de la app. */
@Composable
fun MiPassatTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
