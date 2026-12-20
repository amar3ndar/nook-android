package dev.nezha.nook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.nezha.nook.sidebar.SpaceTheme
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Desktop Zen stores selectable icons as this chrome URL; kept verbatim so import is a pass-through. */
const val ZEN_ICON_PREFIX = "chrome://browser/skin/zen-icons/selectable/"

fun zenIconKey(name: String) = "$ZEN_ICON_PREFIX$name.svg"

fun zenIconName(icon: String?): String? =
    icon?.takeIf { it.startsWith(ZEN_ICON_PREFIX) }?.removePrefix(ZEN_ICON_PREFIX)?.removeSuffix(".svg")?.takeIf { it in ZEN_ICON_PATHS }

private val vectors = HashMap<String, ImageVector>()

fun zenIconVector(name: String): ImageVector = vectors.getOrPut(name) { pathIcon(ZEN_ICON_PATHS.getValue(name), 512f) }

/** Single-path icon from SVG path data on a square [viewport]; tinted by Icon(). */
fun pathIcon(d: String, viewport: Float): ImageVector =
    ImageVector.Builder("icon", 24.dp, 24.dp, viewport, viewport)
        .addPath(addPathNodes(d), fill = SolidColor(Color.Black))
        .build()

/** Zen icon key, emoji, or (when empty) the first letter of [fallback]. */
@Composable
fun SpaceIcon(icon: String?, fallback: String, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        val name = zenIconName(icon)
        when {
            name != null -> Icon(zenIconVector(name), contentDescription = null, Modifier.size(size * 0.85f))
            !icon.isNullOrBlank() -> Text(icon, fontSize = (size.value * 0.7f).sp, maxLines = 1)
            else -> Text(fallback.take(1).uppercase(), fontSize = (size.value * 0.55f).sp, maxLines = 1)
        }
    }
}

val SpaceTheme?.accent: Color? get() = this?.gradientColors?.firstOrNull()?.let(::Color)

/**
 * [base] fill, then the space's linear gradient on top (CSS angle convention: 0° = up, 90° = right).
 * ponytail: gradient drawn at half [SpaceTheme.opacity] so M3 text stays readable on any stops; per-theme contrast if it isn't.
 */
fun Modifier.spaceGradient(theme: SpaceTheme?, base: Color): Modifier {
    val stops = theme?.gradientColors?.map(::Color).orEmpty()
    if (stops.isEmpty()) return background(base)
    val colors = if (stops.size == 1) stops + stops else stops
    val rad = Math.toRadians(theme!!.rotation.toDouble())
    return background(base).drawWithCache {
        val dir = Offset(sin(rad).toFloat(), -cos(rad).toFloat())
        val half = (abs(size.width * dir.x) + abs(size.height * dir.y)) / 2
        val mid = Offset(size.width / 2, size.height / 2)
        val brush = Brush.linearGradient(colors, mid - dir * half, mid + dir * half)
        onDrawBehind { drawRect(brush, alpha = (theme.opacity * 0.5f).coerceIn(0f, 1f)) }
    }
}

/** ponytail: fixed presets instead of desktop's color-wheel editor; add a picker if these aren't enough. */
val THEME_PRESETS: List<Pair<String, SpaceTheme>> = listOf(
    "Rose" to listOf(0xFFE07A9B, 0xFF8B5CF6),
    "Ocean" to listOf(0xFF3B82F6, 0xFF06B6D4),
    "Forest" to listOf(0xFF22C55E, 0xFF0F766E),
    "Sunset" to listOf(0xFFF97316, 0xFFEF4444),
    "Lavender" to listOf(0xFFA78BFA, 0xFFF0ABFC),
    "Sand" to listOf(0xFFD6B98C, 0xFF9C7A54),
    "Mint" to listOf(0xFF6EE7B7, 0xFF3B82F6),
    "Slate" to listOf(0xFF94A3B8, 0xFF334155),
).map { (name, stops) -> name to SpaceTheme(gradientColors = stops, rotation = 135f) }
