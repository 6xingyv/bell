// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.musicSymbolName

private const val SettingsGlyphBottomAlpha = .95f
private val SettingsTileSymbolPointSize = 18.29.dp

@Composable
internal fun SettingsIconTile(symbol: String, baseColor: Color, fallbackSize: Dp) {
    val dark = LocalMusicDark.current
    val foregroundColor =
        if (dark && baseColor != Color.Black && baseColor != Color.White) baseColor else Color.White
    val (top, bottom) = remember(dark, baseColor) {
        if (dark) SettingsIconDarkTileTop to SettingsIconDarkTileBottom
        else settingsIconTileGradientStops(baseColor)
    }
    Box(
        Modifier.size(28.dp).drawWithCache {
            val outline = SettingsIconShape.createOutline(size, layoutDirection, this)
            val shader = object : ShaderBrush() {
                override fun createShader(size: Size): Shader =
                    settingsIconTileShader(top, bottom, size.height)
            }
            val software = Brush.verticalGradient(
                *Array(33) { index ->
                    val t = index / 32f
                    val eased = t * t * (3f - 2f * t)
                    t to Color(
                        top.red + (bottom.red - top.red) * eased,
                        top.green + (bottom.green - top.green) * eased,
                        top.blue + (bottom.blue - top.blue) * eased,
                        top.alpha + (bottom.alpha - top.alpha) * eased,
                        ColorSpaces.DisplayP3,
                    )
                }
            )
            onDrawBehind {
                drawOutline(outline, if (settingsIconRuntimeShaderSupported()) shader else software)
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        val name = musicSymbolName(symbol)
        val glyph = rememberSettingsSymbolMetrics(name)
        if (glyph == null) {
            SettingsSymbolFallback(name, foregroundColor, fallbackSize)
        } else {
            Spacer(
                Modifier.matchParentSize().drawWithCache {
                    val scale = SettingsTileSymbolPointSize.toPx() / glyph.unitsPerEm
                    val outline = Path().apply {
                        fillType = glyph.outline.fillType
                        addPath(glyph.outline)
                        transform(Matrix().apply {
                            // The outline is already y-down; so is the metric centre.
                            translate(
                                size.width / 2f - glyph.metricCenterX * scale,
                                size.height / 2f - glyph.metricCenterY * scale,
                            )
                            scale(scale, scale)
                        })
                    }
                    onDrawBehind { drawSettingsIconPath(outline, foregroundColor) }
                },
            )
        }
    }
}

@Composable
internal fun SettingsIconGlyph(symbol: String, color: Color, size: Dp) {
    val name = musicSymbolName(symbol)
    val source = rememberSettingsSymbolOutline(name)
    val pixels = with(LocalDensity.current) { size.toPx() }
    val outline = remember(source, pixels) {
        source?.let { path ->
            val bounds = path.getBounds()
            if (bounds.isEmpty) null else {
                val scale = pixels * .88f / maxOf(bounds.width, bounds.height)
                Path().apply {
                    // Copying only the contours would lose the fill rule of SF Symbols' cutouts.
                    fillType = path.fillType
                    addPath(path)
                    transform(Matrix().apply {
                        translate(pixels / 2f - bounds.center.x * scale, pixels / 2f - bounds.center.y * scale)
                        scale(scale, scale)
                    })
                }
            }
        }
    }
    if (outline != null) {
        Canvas(Modifier.size(size)) { drawSettingsIconPath(outline, color) }
        return
    }
    SettingsSymbolFallback(name, color, size)
}

/** Both renderers keep the catalog's metric centre instead of recentering its visible ink. */
internal data class SettingsSymbolMetrics(
    val outline: Path,
    val unitsPerEm: Float,
    val metricCenterX: Float,
    val metricCenterY: Float,
)

@Composable internal expect fun rememberSettingsSymbolMetrics(name: String): SettingsSymbolMetrics?

@Composable internal expect fun rememberSettingsSymbolOutline(name: String): Path?

@Composable internal expect fun SettingsSymbolFallback(name: String, color: Color, size: Dp)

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

    fun shifted(offset: Offset) = Path().apply {
        fillType = path.fillType
        addPath(path, offset)
    }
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

private val SettingsIconDarkTileTop = Color(.224512f, .224512f, .224512f, 1f, ColorSpaces.DisplayP3)
private val SettingsIconDarkTileBottom = Color(.1922f, .1922f, .1922f, 1f, ColorSpaces.DisplayP3)

private fun settingsIconTileGradientStops(base: Color): Pair<Color, Color> {
    val p3 = base.convert(ColorSpaces.DisplayP3)
    val y = .2126f * p3.red + .7152f * p3.green + .0722f * p3.blue
    val lightness = when {
        y <= .25f -> .04f
        y <= .50f -> .08f
        y <= .75f -> .15f
        else -> -.05f
    }
    fun adjust(component: Float): Float {
        val saturated = component + .2f * (component - y)
        return (saturated + lightness * if (lightness < 0f) saturated else 1f - saturated)
            .coerceIn(0f, 1f)
    }
    val modified = Color(adjust(p3.red), adjust(p3.green), adjust(p3.blue), p3.alpha, ColorSpaces.DisplayP3)
    return if (lightness < 0f) p3 to modified else modified to p3
}

// layout(color) converts the endpoints to the target working space before blending.
internal const val SettingsIconTileShaderSource = """
    layout(color) uniform float4 topColor;
    layout(color) uniform float4 bottomColor;
    uniform float height;

    half4 main(float2 position) {
        float t = clamp(position.y / height, 0.0, 1.0);
        float eased = t * t * (3.0 - 2.0 * t);
        float4 top = float4(topColor.rgb * topColor.a, topColor.a);
        float4 bottom = float4(bottomColor.rgb * bottomColor.a, bottomColor.a);
        return half4(mix(top, bottom, eased));
    }
"""

internal expect fun settingsIconTileShader(top: Color, bottom: Color, height: Float): Shader
internal expect fun DrawScope.settingsIconRuntimeShaderSupported(): Boolean
