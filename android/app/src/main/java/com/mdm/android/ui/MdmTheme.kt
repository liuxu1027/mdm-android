package com.mdm.android.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

private val MinimalistColors = darkColorScheme(
    primary = Color(0xFFFED54F),
    onPrimary = Color(0xFF202020),
    secondary = Color(0xFF75B7AF),
    onSecondary = Color(0xFF142321),
    background = Color(0xFF202020),
    onBackground = Color(0xFFF1F1F1),
    surface = Color(0xFF303030),
    onSurface = Color(0xFFF1F1F1),
    surfaceVariant = Color(0xFF252525),
    onSurfaceVariant = Color(0xFFBFC3C3),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    outline = Color(0xFF777777)
)

/**
 * 渐变主题：取自 Threads @mergerocks《10 gradients for your beautiful projects》，
 * 除 Synthwave、Supernova 外的 8 张（用户 2026-12-05 选定做成 8 个渐变主题）。
 * 每个主题 = 4 个色标的 90 度线性渐变；界面配色由色标派生
 * （主色取最饱和的中间色标；浅色主题背景取最浅色标调淡，
 * 深色主题背景取最深色标调深；浅主色配深色文字保证对比），
 * 任务进度条直接用 4 色渐变填充。
 */
data class GradientThemeDef(
    val id: String,
    val name: String,
    val stops: List<Color>,
    val scheme: ColorScheme
) {
    val brush: Brush
        get() = Brush.horizontalGradient(stops)
}

val GradientThemes = listOf(
    GradientThemeDef(
        id = "horizon",
        name = "Horizon",
        stops = listOf(Color(0xFFD9D9D9), Color(0xFFEF8A6C), Color(0xFF1E92FF), Color(0xFFB8DCFE)),
        scheme = lightColorScheme(
            primary = Color(0xFF1E92FF),
            onPrimary = Color(0xFFFFFFFF),
            secondary = Color(0xFFEF8A6C),
            onSecondary = Color(0xFFFFFFFF),
            tertiary = Color(0xFFB8DCFE),
            onTertiary = Color(0xFF0B2A44),
            background = Color(0xFFF2F7FC),
            onBackground = Color(0xFF10233A),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF10233A),
            surfaceVariant = Color(0xFFE3EDF7),
            onSurfaceVariant = Color(0xFF5A6B80),
            outline = Color(0xFFC4D3E2)
        )
    ),
    GradientThemeDef(
        id = "sorbet",
        name = "Sorbet",
        stops = listOf(Color(0xFFCF7C95), Color(0xFFF6B86F), Color(0xFFEA587F), Color(0xFF957EF3)),
        scheme = lightColorScheme(
            primary = Color(0xFFEA587F),
            onPrimary = Color(0xFFFFFFFF),
            secondary = Color(0xFF957EF3),
            onSecondary = Color(0xFFFFFFFF),
            tertiary = Color(0xFFF6B86F),
            onTertiary = Color(0xFF4A2A00),
            background = Color(0xFFFDF6F8),
            onBackground = Color(0xFF2E1A22),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF2E1A22),
            surfaceVariant = Color(0xFFF6E4EA),
            onSurfaceVariant = Color(0xFF6E5560),
            outline = Color(0xFFE3C6D2)
        )
    ),
    GradientThemeDef(
        id = "aurora",
        name = "Aurora",
        stops = listOf(Color(0xFFEB84F8), Color(0xFF8558D7), Color(0xFF59D07F), Color(0xFFA5FAD6)),
        scheme = lightColorScheme(
            primary = Color(0xFF8558D7),
            onPrimary = Color(0xFFFFFFFF),
            secondary = Color(0xFF59D07F),
            onSecondary = Color(0xFF062A18),
            tertiary = Color(0xFFA5FAD6),
            onTertiary = Color(0xFF06301F),
            background = Color(0xFFF7F4FD),
            onBackground = Color(0xFF221A33),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF221A33),
            surfaceVariant = Color(0xFFEDE6F8),
            onSurfaceVariant = Color(0xFF5D5470),
            outline = Color(0xFFD3C6EE)
        )
    ),
    GradientThemeDef(
        id = "blossom",
        name = "Blossom",
        stops = listOf(Color(0xFFFF9B9A), Color(0xFFFFDECC), Color(0xFFFEF597), Color(0xFFD898CA)),
        scheme = lightColorScheme(
            primary = Color(0xFFFF9B9A),
            onPrimary = Color(0xFF571E1E),
            secondary = Color(0xFFD898CA),
            onSecondary = Color(0xFF3A1A30),
            tertiary = Color(0xFFFEF597),
            onTertiary = Color(0xFF3A3200),
            background = Color(0xFFFFF8F4),
            onBackground = Color(0xFF331E22),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF331E22),
            surfaceVariant = Color(0xFFFBEFEA),
            onSurfaceVariant = Color(0xFF6E5550),
            outline = Color(0xFFE8CFC8)
        )
    ),
    GradientThemeDef(
        id = "opal",
        name = "Opal",
        stops = listOf(Color(0xFFFF9B9A), Color(0xFFF6C46B), Color(0xFFB88DEB), Color(0xFF8CB2F8)),
        scheme = lightColorScheme(
            primary = Color(0xFFB88DEB),
            onPrimary = Color(0xFF2E1A4D),
            secondary = Color(0xFF8CB2F8),
            onSecondary = Color(0xFF0B2447),
            tertiary = Color(0xFFF6C46B),
            onTertiary = Color(0xFF4A2A00),
            background = Color(0xFFF8F5FD),
            onBackground = Color(0xFF241A33),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF241A33),
            surfaceVariant = Color(0xFFEDE6F8),
            onSurfaceVariant = Color(0xFF5D5470),
            outline = Color(0xFFD5C9EC)
        )
    ),
    GradientThemeDef(
        id = "afterglow",
        name = "Afterglow",
        stops = listOf(Color(0xFF1653B8), Color(0xFF4A70C1), Color(0xFF7289C6), Color(0xFFE26C29)),
        scheme = darkColorScheme(
            primary = Color(0xFFE26C29),
            onPrimary = Color(0xFF2A1200),
            secondary = Color(0xFF7289C6),
            onSecondary = Color(0xFF0B1526),
            tertiary = Color(0xFF4A70C1),
            onTertiary = Color(0xFFFFFFFF),
            background = Color(0xFF0B1526),
            onBackground = Color(0xFFDCE6F5),
            surface = Color(0xFF14213A),
            onSurface = Color(0xFFDCE6F5),
            surfaceVariant = Color(0xFF1D2C47),
            onSurfaceVariant = Color(0xFF93A5C4),
            outline = Color(0xFF2C3E5A)
        )
    ),
    GradientThemeDef(
        id = "ember",
        name = "Ember",
        stops = listOf(Color(0xFF34317B), Color(0xFFD64406), Color(0xFFE79A6B), Color(0xFFFD9950)),
        scheme = darkColorScheme(
            primary = Color(0xFFFD9950),
            onPrimary = Color(0xFF3A1A00),
            secondary = Color(0xFFE79A6B),
            onSecondary = Color(0xFF3A1A00),
            tertiary = Color(0xFFD64406),
            onTertiary = Color(0xFFFFFFFF),
            background = Color(0xFF17122B),
            onBackground = Color(0xFFF0E8F5),
            surface = Color(0xFF221A3D),
            onSurface = Color(0xFFF0E8F5),
            surfaceVariant = Color(0xFF2E2547),
            onSurfaceVariant = Color(0xFFB9A8C9),
            outline = Color(0xFF463A63)
        )
    ),
    GradientThemeDef(
        id = "riviera",
        name = "Riviera",
        stops = listOf(Color(0xFFFFF2DF), Color(0xFFF8FF81), Color(0xFF3EFFF9), Color(0xFF0008ED)),
        scheme = lightColorScheme(
            primary = Color(0xFF0008ED),
            onPrimary = Color(0xFFFFFFFF),
            secondary = Color(0xFF3EFFF9),
            onSecondary = Color(0xFF003B3A),
            tertiary = Color(0xFFF8FF81),
            onTertiary = Color(0xFF3A3200),
            background = Color(0xFFF2FAFF),
            onBackground = Color(0xFF0A1A33),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF0A1A33),
            surfaceVariant = Color(0xFFE2F2FD),
            onSurfaceVariant = Color(0xFF4E6478),
            outline = Color(0xFFBFDDF2)
        )
    )
)

fun gradientThemeById(id: String): GradientThemeDef? =
    GradientThemes.firstOrNull { it.id == id }

@Composable
fun MdmTheme(
    themeStyle: String,
    content: @Composable () -> Unit
) {
    if (themeStyle == "minimalist") {
        MaterialTheme(colorScheme = MinimalistColors, content = content)
    } else {
        MaterialTheme(content = content)
    }
}
