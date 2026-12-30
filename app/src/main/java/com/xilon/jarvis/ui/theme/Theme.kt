package com.xilon.jarvis.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.xilon.jarvis.R

val VoidObsidian = Color(0xFF070B14)
val DeepSlate = Color(0xFF0E1626)
val ElevatedPanel = Color(0xFF152238)
val PanelBorder = Color(0xFF223554)
val ElectricCyan = Color(0xFF00E5FF)
val CyanMuted = Color(0xFF0E4B5C)
val SkyTelemetry = Color(0xFF38BDF8)
val NominalGreen = Color(0xFF10B981)
val ThermalAmber = Color(0xFFF59E0B)
val AlertRed = Color(0xFFEF4444)
val InkPrimary = Color(0xFFEBF4FF)
val InkSecondary = Color(0xFF94A3B8)

val SpaceGroteskFamily = FontFamily(
    Font(R.font.space_grotesk, FontWeight.Normal),
    Font(R.font.space_grotesk, FontWeight.Medium),
    Font(R.font.space_grotesk, FontWeight.SemiBold),
    Font(R.font.space_grotesk, FontWeight.Bold),
)

val InterFamily = FontFamily(
    Font(R.font.inter, FontWeight.Normal),
    Font(R.font.inter, FontWeight.Medium),
    Font(R.font.inter, FontWeight.SemiBold),
)

val JetBrainsMonoFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
    Font(R.font.jetbrains_mono, FontWeight.Medium),
)

private val XilonDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = VoidObsidian,
    primaryContainer = CyanMuted,
    onPrimaryContainer = InkPrimary,
    secondary = SkyTelemetry,
    onSecondary = VoidObsidian,
    secondaryContainer = ElevatedPanel,
    onSecondaryContainer = InkPrimary,
    tertiary = NominalGreen,
    onTertiary = VoidObsidian,
    background = VoidObsidian,
    onBackground = InkPrimary,
    surface = DeepSlate,
    onSurface = InkPrimary,
    surfaceVariant = ElevatedPanel,
    onSurfaceVariant = InkSecondary,
    outline = PanelBorder,
    error = AlertRed,
    onError = Color.White,
    errorContainer = Color(0xFF3B1219),
    onErrorContainer = Color(0xFFFCA5A5),
)

val XilonTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = 0.5.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.2.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.2.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = InterFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = InterFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = InterFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = JetBrainsMonoFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = JetBrainsMonoFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 10.5.sp,
        lineHeight = 14.sp,
    ),
)

val XilonShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
)

@Composable
fun XilonJarvisTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = XilonDarkColorScheme,
        typography = XilonTypography,
        shapes = XilonShapes,
        content = content,
    )
}
