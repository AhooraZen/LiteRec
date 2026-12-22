package com.ahoura.literec.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Fallback tonal palette: deep slate/charcoal dark + warm coral-red record accent
val RecordCoral = Color(0xFFEF5350)
val RecordCoralDark = Color(0xFFC62828)

private val LiteRecDarkColors = darkColorScheme(
    primary = Color(0xFFFF8A80),
    onPrimary = Color(0xFF5C0A0C),
    primaryContainer = Color(0xFF8C1D20),
    onPrimaryContainer = Color(0xFFFFDAD7),
    secondary = Color(0xFF8FC4E8),
    onSecondary = Color(0xFF00344E),
    secondaryContainer = Color(0xFF0F4C6E),
    onSecondaryContainer = Color(0xFFCBE6FF),
    tertiary = Color(0xFFB5CBB7),
    onTertiary = Color(0xFF203524),
    tertiaryContainer = Color(0xFF364C39),
    onTertiaryContainer = Color(0xFFD1E8D2),
    background = Color(0xFF0E1217),
    onBackground = Color(0xFFE5E9F0),
    surface = Color(0xFF0E1217),
    onSurface = Color(0xFFE5E9F0),
    surfaceVariant = Color(0xFF1F2630),
    onSurfaceVariant = Color(0xFFBCC4CF),
    surfaceContainerLowest = Color(0xFF090C10),
    surfaceContainerLow = Color(0xFF141920),
    surfaceContainer = Color(0xFF181E27),
    surfaceContainerHigh = Color(0xFF222934),
    surfaceContainerHighest = Color(0xFF2C3442),
    outline = Color(0xFF6B7482),
    outlineVariant = Color(0xFF333C4A),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005)
)

private val LiteRecLightColors = lightColorScheme(
    primary = Color(0xFFC63936),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDAD6),
    onPrimaryContainer = Color(0xFF410002),
    secondary = Color(0xFF1B6489),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCBE6FF),
    onSecondaryContainer = Color(0xFF001E2F),
    tertiary = Color(0xFF45644A),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC7EAC9),
    onTertiaryContainer = Color(0xFF02210B),
    background = Color(0xFFF6F7FA),
    onBackground = Color(0xFF161A20),
    surface = Color(0xFFF6F7FA),
    onSurface = Color(0xFF161A20),
    surfaceVariant = Color(0xFFE2E6ED),
    onSurfaceVariant = Color(0xFF444B56),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF0F2F6),
    surfaceContainer = Color(0xFFEAEDF3),
    surfaceContainerHigh = Color(0xFFE4E8EF),
    surfaceContainerHighest = Color(0xFFDDE2EB),
    outline = Color(0xFF747C88),
    outlineVariant = Color(0xFFC6CCD6),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF)
)

private val LiteRecShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

private val LiteRecTypography = Typography(
    displaySmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 36.sp,
        lineHeight = 42.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp
    )
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LiteRecTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> LiteRecDarkColors
        else -> LiteRecLightColors
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        shapes = LiteRecShapes,
        typography = LiteRecTypography,
        content = content
    )
}
