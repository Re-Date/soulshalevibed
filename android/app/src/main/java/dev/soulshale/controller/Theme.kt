package dev.soulshale.controller

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

data class PaletteOption(val id: String, val title: String)

val PALETTES = listOf(
    PaletteOption("emerald", "Изумруд"),
    PaletteOption("ocean", "Океан"),
    PaletteOption("violet", "Лаванда"),
    PaletteOption("sunset", "Закат"),
)

private fun emeraldLight() = lightColorScheme(
    primary = Color(0xFF1B6B4F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFA4F2CA),
    onPrimaryContainer = Color(0xFF002115),
    secondary = Color(0xFF4E6357),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD0E8D8),
    onSecondaryContainer = Color(0xFF0B1F16),
    tertiary = Color(0xFF3B6470),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFBFE9F7),
    onTertiaryContainer = Color(0xFF001F27),
)

private fun emeraldDark() = darkColorScheme(
    primary = Color(0xFF88D7B0),
    onPrimary = Color(0xFF003826),
    primaryContainer = Color(0xFF00513A),
    onPrimaryContainer = Color(0xFFA4F2CA),
    secondary = Color(0xFFB5CCBD),
    onSecondary = Color(0xFF20352A),
    secondaryContainer = Color(0xFF364B40),
    onSecondaryContainer = Color(0xFFD0E8D8),
    tertiary = Color(0xFFA3CCDA),
    onTertiary = Color(0xFF033541),
    tertiaryContainer = Color(0xFF224C57),
    onTertiaryContainer = Color(0xFFBFE9F7),
)

private fun oceanLight() = lightColorScheme(
    primary = Color(0xFF245E8F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCEE5FF),
    onPrimaryContainer = Color(0xFF001D34),
    secondary = Color(0xFF526070),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6E4F6),
    onSecondaryContainer = Color(0xFF0F1D2B),
    tertiary = Color(0xFF3A6B78),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFBEEAF7),
    onTertiaryContainer = Color(0xFF001F27),
)

private fun oceanDark() = darkColorScheme(
    primary = Color(0xFF98CBFF),
    onPrimary = Color(0xFF003355),
    primaryContainer = Color(0xFF004A79),
    onPrimaryContainer = Color(0xFFCEE5FF),
    secondary = Color(0xFFBAC8DA),
    onSecondary = Color(0xFF253240),
    secondaryContainer = Color(0xFF3B4858),
    onSecondaryContainer = Color(0xFFD6E4F6),
    tertiary = Color(0xFFA2CEDB),
    onTertiary = Color(0xFF033541),
    tertiaryContainer = Color(0xFF214C58),
    onTertiaryContainer = Color(0xFFBEEAF7),
)

private fun violetLight() = lightColorScheme(
    primary = Color(0xFF65558F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE9DDFF),
    onPrimaryContainer = Color(0xFF201047),
    secondary = Color(0xFF625B71),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE8DEF8),
    onSecondaryContainer = Color(0xFF1E192B),
    tertiary = Color(0xFF7E5260),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFD9E3),
    onTertiaryContainer = Color(0xFF31101C),
)

private fun violetDark() = darkColorScheme(
    primary = Color(0xFFCFBCFF),
    onPrimary = Color(0xFF36265F),
    primaryContainer = Color(0xFF4D3D77),
    onPrimaryContainer = Color(0xFFE9DDFF),
    secondary = Color(0xFFCCC2DC),
    onSecondary = Color(0xFF332D41),
    secondaryContainer = Color(0xFF4A4458),
    onSecondaryContainer = Color(0xFFE8DEF8),
    tertiary = Color(0xFFF0B8C8),
    onTertiary = Color(0xFF4A2533),
    tertiaryContainer = Color(0xFF633B49),
    onTertiaryContainer = Color(0xFFFFD9E3),
)

private fun sunsetLight() = lightColorScheme(
    primary = Color(0xFF9A4521),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBCD),
    onPrimaryContainer = Color(0xFF360F00),
    secondary = Color(0xFF77574B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDBCD),
    onSecondaryContainer = Color(0xFF2C160C),
    tertiary = Color(0xFF6D5D2D),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF7E2A7),
    onTertiaryContainer = Color(0xFF231B00),
)

private fun sunsetDark() = darkColorScheme(
    primary = Color(0xFFFFB59A),
    onPrimary = Color(0xFF5C1D00),
    primaryContainer = Color(0xFF7E2E0A),
    onPrimaryContainer = Color(0xFFFFDBCD),
    secondary = Color(0xFFE7BEB0),
    onSecondary = Color(0xFF442A20),
    secondaryContainer = Color(0xFF5D4035),
    onSecondaryContainer = Color(0xFFFFDBCD),
    tertiary = Color(0xFFDAC68D),
    onTertiary = Color(0xFF3B2F05),
    tertiaryContainer = Color(0xFF534619),
    onTertiaryContainer = Color(0xFFF7E2A7),
)

private fun staticScheme(palette: String, dark: Boolean) = when (palette) {
    "ocean" -> if (dark) oceanDark() else oceanLight()
    "violet" -> if (dark) violetDark() else violetLight()
    "sunset" -> if (dark) sunsetDark() else sunsetLight()
    else -> if (dark) emeraldDark() else emeraldLight()
}

@Composable
fun SoulshaleTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    palette: String = "emerald",
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        else -> staticScheme(palette, darkTheme)
    }
    MaterialTheme(colorScheme = colorScheme, content = content)
}
