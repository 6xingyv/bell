// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.toSvg
import androidx.compose.ui.unit.Dp
import com.mocharealm.bell.domain.model.DeviceAppearance
import com.mocharealm.bell.domain.model.DeviceAppearanceV1
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlin.math.max

// Device state drives existing locally bundled glyphs. We never render another device's SVG.
@Composable
internal fun DeviceAppearanceIcon(appearance: DeviceAppearance?, fallback: String, color: Color, size: Dp) {
    val glyph = appearance?.glyph
    if (glyph == null) MusicIcon(fallback, color, size)
    else MusicIcon(glyph.name, color, size, modifier = Modifier.rotate(glyph.rotateDegrees.toFloat()))
}

@OptIn(FlowPreview::class)
fun deviceAppearanceIconUrls(
    appearances: Flow<DeviceAppearance>,
    outline: suspend (String) -> Path?,
): Flow<String> = flow {
    // Only a few enum-derived variants occur per session; bound built SVG retention explicitly.
    val cache = linkedMapOf<DeviceAppearance.Glyph, String>()
    var first = true
    appearances.distinctUntilChanged().debounce { if (first) 0L else 225L }.collect { appearance ->
        first = false
        val glyph = appearance.glyph
        val svg = cache[glyph] ?: run {
            val path = publicOutline(glyph.name, outline) ?: publicOutline("airplay.audio", outline) ?: genericOutline()
            staticDeviceSvg(path, glyph.rotateDegrees).also {
                cache[glyph] = it
                if (cache.size > 16) cache.remove(cache.keys.first())
            }
        }
        // Oversize or unavailable catalog data use one small neutral fallback, never an empty SVG.
        val url = DeviceAppearanceV1.iconUrl(appearance, svg)
            ?: DeviceAppearanceV1.iconUrl(appearance, staticDeviceSvg(genericOutline(), glyph.rotateDegrees))
        if (url != null) emit(url)
    }
}.distinctUntilChanged()

private suspend fun publicOutline(name: String, load: suspend (String) -> Path?): Path? = try {
    load(name)?.takeIf { !it.isEmpty && !it.getBounds().isEmpty }
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

private fun staticDeviceSvg(path: Path, turns: Int): String {
    val bounds = path.getBounds()
    val edge = max(bounds.width, bounds.height) * 1.12f
    val center = bounds.center
    val fillRule = if (path.fillType == PathFillType.EvenOdd) "evenodd" else "nonzero"
    return """<svg xmlns="http://www.w3.org/2000/svg" viewBox="${center.x - edge / 2} ${center.y - edge / 2} $edge $edge" width="48" height="48"><path fill="#72727a" fill-rule="$fillRule" transform="rotate($turns ${center.x} ${center.y})" d="${path.toSvg()}"/></svg>"""
}

private fun genericOutline() = Path().apply {
    fillType = PathFillType.EvenOdd
    addRect(androidx.compose.ui.geometry.Rect(3f, 4f, 29f, 23f))
    addRect(androidx.compose.ui.geometry.Rect(6f, 7f, 26f, 20f))
    addRect(androidx.compose.ui.geometry.Rect(11f, 25f, 21f, 28f))
}
