package ru.raspis.app.ui

import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Монохромная палитра: чёрный с белой подсветкой (тёмная тема) и её зеркало (светлая). */
@Immutable
data class Mono(
    val dark: Boolean,
    val bgTop: Color,
    val bgBottom: Color,
    val glow: Color,
    val card: Color,
    val cardTop: Color,
    val border: Color,
    val text: Color,
    val dim: Color,
    val faint: Color,
    /** Акцент — белый в тёмной теме, чёрный в светлой. */
    val accent: Color,
    val onAccent: Color,
    val heroColors: List<Color>,
    val heroText: Color,
    val heroDim: Color,
)

val DarkMono = Mono(
    dark = true,
    bgTop = Color(0xFF141414), bgBottom = Color(0xFF050505), glow = Color(0x1FFFFFFF),
    card = Color(0xFF0D0D0D), cardTop = Color(0xFF171717), border = Color(0x17FFFFFF),
    text = Color(0xFFF5F5F5), dim = Color(0xFF8A8A8A), faint = Color(0xFF4A4A4A),
    accent = Color.White, onAccent = Color(0xFF0A0A0A),
    heroColors = listOf(Color(0xFFFFFFFF), Color(0xFFBDBDBD), Color(0xFF6E6E6E)),
    heroText = Color(0xFF0A0A0A), heroDim = Color(0xFF2E2E2E),
)

val LightMono = Mono(
    dark = false,
    bgTop = Color(0xFFFFFFFF), bgBottom = Color(0xFFEDEDED), glow = Color(0x0D000000),
    card = Color(0xFFFFFFFF), cardTop = Color(0xFFFAFAFA), border = Color(0x14000000),
    text = Color(0xFF0A0A0A), dim = Color(0xFF6B6B6B), faint = Color(0xFFB0B0B0),
    accent = Color(0xFF0A0A0A), onAccent = Color.White,
    heroColors = listOf(Color(0xFF0A0A0A), Color(0xFF2E2E2E), Color(0xFF6E6E6E)),
    heroText = Color.White, heroDim = Color(0xFFCFCFCF),
)

val LocalMono = staticCompositionLocalOf { DarkMono }

private val AppTypography = Typography().let { t ->
    t.copy(
        headlineLarge = t.headlineLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.Medium),
    )
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val m = if (dark) DarkMono else LightMono
    val scheme = if (dark) darkColorScheme(
        primary = Color.White, onPrimary = Color(0xFF0A0A0A),
        primaryContainer = Color(0xFF262626), onPrimaryContainer = Color.White,
        secondary = Color(0xFFBDBDBD), onSecondary = Color.Black,
        secondaryContainer = Color(0xFF1F1F1F), onSecondaryContainer = Color.White,
        tertiary = Color(0xFFE0E0E0), onTertiary = Color.Black,
        tertiaryContainer = Color(0xFF1A1A1A), onTertiaryContainer = Color(0xFFEDEDED),
        background = Color(0xFF050505), onBackground = Color(0xFFF5F5F5),
        surface = Color(0xFF0B0B0B), onSurface = Color(0xFFF5F5F5),
        surfaceVariant = Color(0xFF1C1C1C), onSurfaceVariant = Color(0xFF8A8A8A),
        surfaceContainerLowest = Color(0xFF060606), surfaceContainerLow = Color(0xFF0E0E0E),
        surfaceContainer = Color(0xFF121212), surfaceContainerHigh = Color(0xFF171717),
        surfaceContainerHighest = Color(0xFF1E1E1E),
        outline = Color(0xFF333333), outlineVariant = Color(0xFF222222),
        error = Color(0xFFFF8A80),
    ) else lightColorScheme(
        primary = Color(0xFF0A0A0A), onPrimary = Color.White,
        primaryContainer = Color(0xFFE6E6E6), onPrimaryContainer = Color(0xFF0A0A0A),
        secondary = Color(0xFF4A4A4A), onSecondary = Color.White,
        secondaryContainer = Color(0xFFEDEDED), onSecondaryContainer = Color(0xFF0A0A0A),
        tertiary = Color(0xFF2E2E2E), onTertiary = Color.White,
        tertiaryContainer = Color(0xFFF0F0F0), onTertiaryContainer = Color(0xFF0A0A0A),
        background = Color(0xFFF5F5F5), onBackground = Color(0xFF0A0A0A),
        surface = Color.White, onSurface = Color(0xFF0A0A0A),
        surfaceVariant = Color(0xFFEFEFEF), onSurfaceVariant = Color(0xFF6B6B6B),
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFAFAFA),
        surfaceContainer = Color(0xFFF4F4F4), surfaceContainerHigh = Color(0xFFEEEEEE),
        surfaceContainerHighest = Color(0xFFE6E6E6),
        outline = Color(0xFFCFCFCF), outlineVariant = Color(0xFFE3E3E3),
        error = Color(0xFFC62828),
    )
    CompositionLocalProvider(LocalMono provides m) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography, content = content)
    }
}

/** Фон: вертикальный градиент и мягкое свечение сверху. */
@Composable
fun MonoBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val m = LocalMono.current
    Box(
        modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(m.bgTop, m.bgBottom)))
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(m.glow, Color.Transparent),
                        center = Offset(size.width * 0.5f, -size.width * 0.15f),
                        radius = size.width * 0.95f,
                    ),
                    radius = size.width * 0.95f,
                    center = Offset(size.width * 0.5f, -size.width * 0.15f),
                )
            },
    ) {
        CompositionLocalProvider(LocalContentColor provides m.text) { content() }
    }
}

/** Карточка: тонкая светящаяся рамка, лёгкий градиент. */
@Composable
fun MonoCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val m = LocalMono.current
    Column(
        modifier
            .clip(shape)
            .background(Brush.verticalGradient(listOf(m.cardTop, m.card)))
            .border(1.dp, m.border, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        CompositionLocalProvider(LocalContentColor provides m.text) { content() }
    }
}

/** Главная карточка «сейчас»: перелив бело-серого градиента и мягкое свечение. */
@Composable
fun HeroCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val m = LocalMono.current
    val shape = RoundedCornerShape(28.dp)
    val t = rememberInfiniteTransition(label = "sheen")
    val shift by t.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(7000, easing = LinearEasing), RepeatMode.Reverse),
        label = "shift",
    )
    val glow = if (m.dark) Color.White.copy(alpha = 0.55f) else Color.Black.copy(alpha = 0.45f)
    Column(
        modifier
            .then(
                if (Build.VERSION.SDK_INT >= 28) Modifier.shadow(28.dp, shape, ambientColor = glow, spotColor = glow)
                else Modifier,
            )
            .clip(shape)
            .drawBehind {
                val w = size.width; val h = size.height
                val dx = w * 0.6f * shift
                drawRect(
                    Brush.linearGradient(
                        m.heroColors,
                        start = Offset(-w * 0.3f + dx, 0f),
                        end = Offset(w * 0.9f + dx, h * 1.4f),
                    ),
                )
                // блик
                drawCircle(
                    Brush.radialGradient(
                        listOf(Color.White.copy(alpha = if (m.dark) 0.6f else 0.12f), Color.Transparent),
                        center = Offset(w * (0.15f + 0.5f * shift), 0f), radius = w * 0.6f,
                    ),
                    radius = w * 0.6f, center = Offset(w * (0.15f + 0.5f * shift), 0f),
                )
            }
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        content = content,
    )
}

/** Текст с градиентом (белый → серый). */
@Composable
fun GradientText(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    val m = LocalMono.current
    val brush = Brush.linearGradient(
        if (m.dark) listOf(Color.White, Color(0xFF9A9A9A)) else listOf(Color(0xFF0A0A0A), Color(0xFF6E6E6E)),
    )
    Text(text, modifier = modifier, style = style.copy(brush = brush))
}

/** Маленькая светящаяся точка (цвет предмета / маркер ДЗ). */
@Composable
fun GlowDot(color: Color, size: Dp = 8.dp) {
    Box(
        Modifier
            .size(size)
            .then(if (Build.VERSION.SDK_INT >= 28) Modifier.shadow(6.dp, CircleShape, ambientColor = color, spotColor = color) else Modifier)
            .clip(CircleShape)
            .background(color),
    )
}

/** Пилюля-кнопка: активная — залита акцентом, неактивная — прозрачная с рамкой. */
@Composable
fun MonoPill(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val m = LocalMono.current
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .clip(shape)
            .background(if (selected) m.accent else Color.Transparent)
            .border(1.dp, if (selected) m.accent else m.border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (selected) m.onAccent else m.text, style = MaterialTheme.typography.labelLarge)
    }
}

/** Плавающая нижняя панель. */
@Composable
fun MonoNavBar(tab: Int, onTab: (Int) -> Unit, modifier: Modifier = Modifier) {
    val m = LocalMono.current
    val items = listOf(
        Triple(Icons.Filled.DateRange, "Расписание", 0),
        Triple(Icons.Filled.List, "Дневник", 4),
        Triple(Icons.Filled.Edit, "Домашка", 1),
        Triple(Icons.Filled.Star, "Оценки", 2),
        Triple(Icons.Filled.Settings, "Настройки", 3),
    )
    val shape = RoundedCornerShape(32.dp)
    Row(
        modifier
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .fillMaxWidth()
            .height(64.dp)
            .clip(shape)
            .background(if (m.dark) Color(0xF2121212) else Color(0xF2FFFFFF))
            .border(1.dp, m.border, shape)
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((icon, label, i) in items) NavItem(icon, label, tab == i, Modifier.weight(if (tab == i) 2.8f else 1f)) { onTab(i) }
    }
}

@Composable
private fun NavItem(icon: ImageVector, label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val m = LocalMono.current
    val shape = RoundedCornerShape(26.dp)
    Row(
        modifier
            .fillMaxSize()
            .clip(shape)
            .background(if (selected) m.accent else Color.Transparent)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, label, tint = if (selected) m.onAccent else m.dim, modifier = Modifier.size(20.dp))
        if (selected) {
            Text(
                label, color = m.onAccent, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 6.dp), maxLines = 1, softWrap = false,
            )
        }
    }
}

/** Заголовок раздела. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.2.sp),
        color = LocalMono.current.dim,
        modifier = modifier.fillMaxWidth().padding(start = 6.dp, top = 22.dp, bottom = 8.dp),
    )
}
