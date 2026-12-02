// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.nav.groupedMusicPageBackground

private const val SettingsGlyphBottomAlpha = .95f

@Composable
internal fun SettingsIconTile(symbol: String, baseColor: Color, glyphSize: Dp) {
    val dark = LocalMusicDark.current
    val backgroundColor = if (dark) groupedMusicPageBackground(dark) else baseColor
    val foregroundColor = if (dark) baseColor else Color.White
    val background =
        remember(backgroundColor) {
            val (start, end) = settingsIconGradientStops(backgroundColor)
            Brush.verticalGradient(listOf(start.copy(alpha = 1f), end.copy(alpha = 1f)))
        }
    Box(
        Modifier.size(30.dp).background(background, SettingsIconShape),
        contentAlignment = Alignment.Center,
    ) {
        SettingsIconGlyph(symbol, foregroundColor, glyphSize)
    }
}

@Composable internal expect fun SettingsIconGlyph(symbol: String, color: Color, size: Dp)

private object SettingsIconShape : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val radius = with(density) { 9.dp.toPx() }.coerceAtMost(size.minDimension / 2f)
        val width = size.width
        val height = size.height
        val path = Path()
        fun corner(x: Float, y: Float, dx: Offset, dy: Offset) {
            fun point(u: Float, v: Float) = Offset(x, y) + (dx * u + dy * v) * radius
            fun curve(a: Offset, b: Offset, c: Offset) = path.cubicTo(a.x, a.y, b.x, b.y, c.x, c.y)
            curve(point(.30f, 0f), point(.56f, 0f), point(.78f, .22f))
            curve(point(1f, .44f), point(1f, .70f), point(1f, 1f))
        }
        // Each curve joins its straight edge with zero curvature and is symmetric at the midpoint.
        path.moveTo(radius, 0f)
        path.lineTo(width - radius, 0f)
        corner(width - radius, 0f, Offset(1f, 0f), Offset(0f, 1f))
        path.lineTo(width, height - radius)
        corner(width, height - radius, Offset(0f, 1f), Offset(-1f, 0f))
        path.lineTo(radius, height)
        corner(radius, height, Offset(-1f, 0f), Offset(0f, -1f))
        path.lineTo(0f, radius)
        corner(0f, radius, Offset(0f, -1f), Offset(1f, 0f))
        path.close()
        return Outline.Generic(path)
    }
}

internal fun Modifier.settingsGlyphGradient(color: Color): Modifier = graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
}
    .drawWithCache {
        val (start, end) = settingsIconGradientStops(color)
        val brush =
            Brush.verticalGradient(
                listOf(start, end.copy(alpha = color.alpha * SettingsGlyphBottomAlpha))
            )
        onDrawWithContent {
            drawContent()
            drawRect(brush, blendMode = BlendMode.SrcIn)
        }
    }

internal fun DrawScope.drawSettingsIconPath(path: Path, baseColor: Color) {
    val bounds = path.getBounds()
    val (startColor, endColor) = settingsIconGradientStops(baseColor)
    val edge = .35.dp.toPx()

    fun shifted(offset: Offset) = Path().apply { addPath(path, offset) }
    fun directionalEdge(offset: Offset) =
        Path.combine(PathOperation.Difference, path, shifted(offset))
    fun edges(offset: Offset) =
        Path.combine(
            PathOperation.Union,
            directionalEdge(offset),
            directionalEdge(-offset),
        )

    drawPath(shifted(Offset(0f, .55.dp.toPx())), Color.Black.copy(alpha = .24f), style = Fill)
    drawPath(
        path,
        Brush.verticalGradient(
            listOf(startColor, endColor.copy(alpha = baseColor.alpha * SettingsGlyphBottomAlpha)),
            startY = bounds.top,
            endY = bounds.bottom,
        ),
    )
    drawPath(path, Color.White.copy(alpha = .16f), style = Stroke(.3.dp.toPx()))
    drawPath(
        edges(Offset(0f, edge)),
        Brush.verticalGradient(
            listOf(Color.White.copy(alpha = .34f), Color.White.copy(alpha = .18f)),
            startY = bounds.top,
            endY = bounds.bottom,
        ),
    )
    drawPath(
        edges(Offset(edge, 0f)),
        Brush.verticalGradient(
            listOf(Color.Black.copy(alpha = .10f), Color.Black.copy(alpha = .16f)),
            startY = bounds.top,
            endY = bounds.bottom,
        ),
    )
}

private fun settingsIconGradientStops(base: Color): Pair<Color, Color> {
    val srgb = base.convert(ColorSpaces.Srgb)
    val lab = srgb.convert(ColorSpaces.CieLab)
    val lightness = (lab.red / 100f).coerceIn(0f, 1f)

    val r = srgb.red
    val g = srgb.green
    val b = srgb.blue
    fun saturationLimit(component: Float): Float {
        val difference = component - lightness
        if (difference == 0f) return .20f
        val boundary = if (difference > 0f) 1f - component else -component
        return (boundary / difference).coerceIn(0f, .20f)
    }
    val saturation = minOf(saturationLimit(minOf(r, g, b)), saturationLimit(maxOf(r, g, b)))
    val blend =
        when {
            lightness <= .25f -> .20f
            lightness <= .70f -> .25f
            lightness <= .82f -> .34f
            else -> -.11f
        }
    fun component(value: Float): Float {
        val saturated = value + (value - lightness) * saturation
        return (saturated + blend * if (blend < 0f) saturated else 1f - saturated).coerceIn(0f, 1f)
    }

    val modified = Color(component(r), component(g), component(b), srgb.alpha, ColorSpaces.Srgb)
    return if (lightness <= .82f) modified to srgb else srgb to modified
}
