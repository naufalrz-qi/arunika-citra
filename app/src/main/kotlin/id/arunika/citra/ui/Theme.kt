package id.arunika.citra.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import id.arunika.citra.core.LayerType

/**
 * Abu-abu di sekitar gambar sengaja netral, tanpa rona, supaya mata tidak salah menilai warna video.
 * Tempat bekerja (preview dan timeline) paling gelap, tempat tombol lebih terang. Karena semuanya gelap, batasnya dipertegas garis tipis.
 * Warna hanya dipakai untuk memberi tahu jenis layer, dan jaraknya dibuat sejauh mungkin supaya tidak tertukar.
 */
object Citra {
    val Surround = Color(0xFF080808)
    val Base = Color(0xFF161616)
    val Raised = Color(0xFF2A2A2A)
    val Control = Color(0xFF4E4E4E)
    val Bright = Color(0xFFF6F6F4)
    val Dim = Color(0xFFB8B8B6)
    val Sun = Color(0xFFF7D070)
    val OnColor = Color(0xFF1C1C1C)
    val Alert = Color(0xFFFF8A80)

    fun of(type: LayerType): Color = when (type) {
        LayerType.VIDEO -> Color(0xFF74AEF5)
        LayerType.IMAGE -> Color(0xFF4CCBC4)
        LayerType.AUDIO -> Color(0xFF7CC96F)
        LayerType.TEXT -> Color(0xFFF79C52)
        LayerType.SHAPE, LayerType.LINE -> Color(0xFFF284B6)
        LayerType.ADJUSTMENT -> Color(0xFFB893FA)
        LayerType.COMPOSITION -> Color(0xFFC6CF72)
    }
}

/** Huruf ramping bawaan Android: label alat dan nama klip muat tanpa dipotong di layar sempit. */
val Condensed = FontFamily(
    Font(DeviceFontFamilyName("sans-serif-condensed"), FontWeight.Normal),
    Font(DeviceFontFamilyName("sans-serif-condensed-medium"), FontWeight.Medium),
    Font(DeviceFontFamilyName("sans-serif-condensed"), FontWeight.Bold),
)

private const val TABULAR = "tnum"

private val type = Typography(
    headlineMedium = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.Medium, fontSize = 30.sp, lineHeight = 34.sp),
    titleLarge = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.Medium, fontSize = 22.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.Medium, fontSize = 18.sp, lineHeight = 24.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontFeatureSettings = TABULAR),
    labelLarge = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = Condensed, fontSize = 14.sp, lineHeight = 18.sp, fontFeatureSettings = TABULAR),
    labelSmall = TextStyle(fontFamily = Condensed, fontSize = 12.sp, lineHeight = 15.sp, fontFeatureSettings = TABULAR),
)

@Composable
fun CitraTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Citra.Sun, onPrimary = Citra.OnColor,
        primaryContainer = Citra.Control, onPrimaryContainer = Citra.Bright,
        secondary = Citra.Bright, onSecondary = Citra.OnColor,
        secondaryContainer = Citra.Control, onSecondaryContainer = Citra.Bright,
        background = Citra.Base, onBackground = Citra.Bright,
        surface = Citra.Base, onSurface = Citra.Bright,
        surfaceVariant = Citra.Raised, onSurfaceVariant = Citra.Dim,
        surfaceContainerLowest = Citra.Surround, surfaceContainerLow = Citra.Raised,
        surfaceContainer = Citra.Raised, surfaceContainerHigh = Citra.Raised, surfaceContainerHighest = Citra.Control,
        outline = Color(0xFF8A8A8A), outlineVariant = Citra.Control,
        error = Citra.Alert, onError = Citra.OnColor,
    ),
    typography = type,
    content = content,
)
