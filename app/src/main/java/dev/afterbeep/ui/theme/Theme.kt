package dev.afterbeep.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * J.A.R.V.I.S. Translucent Glass HUD Design System.
 * Keeps `Ab` token names so all screens inherit the frosted cyan/obsidian glass aesthetic cleanly.
 */
object Ab {
    val Ink = Color(0xFF03080E)          // Deep obsidian void backdrop
    val Surface = Color(0x66081A28)      // Frosted translucent glass panel
    val Surface2 = Color(0x880B2233)     // Elevated translucent glass
    val Surface3 = Color(0x99112F46)     // Interactive glass control fill
    val Outline = Color(0x4400E5FF)      // Hairline cyan HUD border
    val OutlineSoft = Color(0x2200E5FF)  // Subtle inner glass hairline

    val Text = Color(0xFFEAFBFF)         // Crisp ice-white text
    val Muted = Color(0xFF8AB4C6)        // Holographic slate-cyan
    val Faint = Color(0xFF4F7A8E)        // Dim telemetry label

    // Primary Jarvis Arc Reactor accents (mapped cleanly to existing tokens)
    val Cyan = Color(0xFF00E5FF)         // Signature Arc Reactor cyan
    val Ice = Color(0xFF7CEBFF)          // Glass specular highlight
    val DeepCyan = Color(0xFF0097B2)     // Deep holographic blue
    val Amber = Color(0xFFFFC145)        // Tactical amber/gold micro-accent
    val Orange = Color(0xFF00E5FF)       // Primary interactive accent (cyan)
    val Coral = Color(0xFF38B6FF)        // Secondary holographic sky-blue
    val Mint = Color(0xFF00F5A0)         // Online / secure emerald
    val Red = Color(0xFFFF4567)          // Alert / decline crimson

    val Beep = Brush.linearGradient(listOf(Cyan, Color(0xFF009DFF)))
    val BeepH = Brush.horizontalGradient(listOf(Color(0xFF00F0FF), Color(0xFF0099FF)))

    val GlassCard = Brush.verticalGradient(
        listOf(Color(0x78102B40), Color(0x52061522), Color(0x62081B2B))
    )
    val GlassCardElevated = Brush.verticalGradient(
        listOf(Color(0x9913344D), Color(0x70081B2C), Color(0x800B2235))
    )
    val GlassBorder = Brush.verticalGradient(
        listOf(Color(0x807CEBFF), Color(0x1E00E5FF), Color(0x3600B8D4))
    )
    val GlassBorderActive = Brush.verticalGradient(
        listOf(Color(0xCC9AF3FF), Color(0x5500E5FF), Color(0x8800B8FF))
    )
    val GlassNav = Brush.verticalGradient(
        listOf(Color(0xAA0C2639), Color(0x99061624))
    )

    /** Holographic avatar gradients for callers without contact photos. */
    val avatarPairs = listOf(
        Color(0xFF00E5FF) to Color(0xFF0077B6),
        Color(0xFF00F5A0) to Color(0xFF00B4D8),
        Color(0xFFFFC145) to Color(0xFFFF7B00),
        Color(0xFF7CEBFF) to Color(0xFF3A86FF),
        Color(0xFF4CC9F0) to Color(0xFF4361EE),
        Color(0xFF2EC4B6) to Color(0xFF0197F6),
    )
}

private val scheme = darkColorScheme(
    primary = Ab.Cyan,
    onPrimary = Ab.Ink,
    secondary = Ab.Coral,
    tertiary = Ab.Mint,
    background = Ab.Ink,
    onBackground = Ab.Text,
    surface = Color(0xFF081A28),
    onSurface = Ab.Text,
    surfaceVariant = Color(0xFF0C2436),
    onSurfaceVariant = Ab.Muted,
    surfaceContainer = Color(0xFF081A28),
    surfaceContainerHigh = Color(0xFF0B2233),
    surfaceContainerHighest = Color(0xFF112F46),
    outline = Ab.Outline,
    outlineVariant = Ab.OutlineSoft,
    error = Ab.Red,
)

private val f = FontFamily.SansSerif
private val m = FontFamily.Monospace
private val type = Typography(
    displaySmall = TextStyle(fontFamily = f, fontWeight = FontWeight.Black, fontSize = 32.sp, letterSpacing = (-0.8).sp),
    headlineMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, letterSpacing = (-0.5).sp),
    headlineSmall = TextStyle(fontFamily = f, fontWeight = FontWeight.Bold, fontSize = 21.sp, letterSpacing = (-0.2).sp),
    titleLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.Bold, fontSize = 18.sp, letterSpacing = (-0.1).sp),
    titleMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.SemiBold, fontSize = 15.5.sp),
    titleSmall = TextStyle(fontFamily = f, fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
    bodyLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.Normal, fontSize = 15.5.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.Normal, fontSize = 13.5.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontFamily = f, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, letterSpacing = 0.2.sp),
    labelMedium = TextStyle(fontFamily = m, fontWeight = FontWeight.SemiBold, fontSize = 11.5.sp, letterSpacing = 0.4.sp),
    labelSmall = TextStyle(fontFamily = m, fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 1.1.sp),
)

@Composable
fun AfterbeepTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = scheme, typography = type, content = content)
