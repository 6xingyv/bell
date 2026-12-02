// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.mocharealm.bell.ui.composables.musicSymbolName
import io.github.neoruaa.glasmio.icons.LocalGlasmioSymbolTypeface
import io.github.neoruaa.glasmio.icons.SfIcon
import io.github.neoruaa.glasmio.icons.SfSymbolCatalog

@Composable
internal actual fun SettingsIconGlyph(symbol: String, color: Color, size: Dp) {
    val name = musicSymbolName(symbol)
    val typeface = LocalGlasmioSymbolTypeface.current
    val density = LocalDensity.current
    val pixels = with(density) { size.toPx() }
    val textPixels = with(density) { size.value.sp.toPx() }
    val outline =
        remember(typeface, name, pixels, textPixels) {
            typeface?.let { settingsSymbolOutline(it, name, pixels, textPixels) }
        }
    if (outline == null) {
        SfIcon(
            name,
            null,
            modifier = Modifier.settingsGlyphGradient(color),
            tint = color.copy(alpha = 1f),
            size = size,
        )
    } else {
        Canvas(Modifier.size(size)) { drawSettingsIconPath(outline, color) }
    }
}

private fun settingsSymbolOutline(
    typeface: Typeface,
    name: String,
    pixels: Float,
    textPixels: Float,
): Path? {
    val codePoint = SfSymbolCatalog.codePointOrNull(name) ?: return null
    val glyph = String(Character.toChars(codePoint))
    val paint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.typeface = Typeface.create(typeface, 400, false)
            textSize = textPixels
            textAlign = Paint.Align.LEFT
            fontFeatureSettings = "'ss16' 1"
        }
    if (!paint.hasGlyph(glyph)) return null

    val bounds = Rect()
    paint.getTextBounds(glyph, 0, glyph.length, bounds)
    val maxInkSize = maxOf(bounds.width(), bounds.height(), 1)
    val fittedSize = pixels * .88f
    if (maxInkSize > fittedSize) {
        paint.textSize *= fittedSize / maxInkSize
        paint.getTextBounds(glyph, 0, glyph.length, bounds)
    }
    return android.graphics
        .Path()
        .also {
            paint.getTextPath(
                glyph,
                0,
                glyph.length,
                (pixels - bounds.left - bounds.right) / 2f,
                (pixels - bounds.top - bounds.bottom) / 2f,
                it,
            )
        }
        .asComposePath()
        .takeUnless { it.isEmpty }
}
