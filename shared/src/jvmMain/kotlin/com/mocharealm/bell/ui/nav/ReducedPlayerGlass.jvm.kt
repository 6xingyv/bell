// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import io.github.neoruaa.glasmio.glass.render.Backdrop
import kotlin.math.roundToInt

/**
 * Render passive player material in a bounded half-size layer. Keep the sample coordinate space
 * at the actual sheet, and explicitly scale back to its full extent when replaying the layer.
 */
@Composable
internal fun PlacePlayerGlass(
    modifier: Modifier,
    backdrop: Backdrop,
    logicalDensity: Density,
    reduceOutput: Boolean,
    material: @Composable (Modifier, Backdrop) -> Unit,
) {
    val sheetCoordinates = remember { mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy()) }
    val reduced = remember(backdrop, logicalDensity) {
        ReducedPlayerBackdrop(backdrop, logicalDensity) { sheetCoordinates.value }
    }
    val layer = rememberGraphicsLayer()
    Layout(
        modifier = modifier.onGloballyPositioned { sheetCoordinates.value = it }
            .drawWithContent {
                if (!reduceOutput) {
                    drawContent()
                    return@drawWithContent
                }
                val logical = IntSize(size.width.roundToInt(), size.height.roundToInt())
                if (logical.width == 0 || logical.height == 0) return@drawWithContent
                val half = logical.playerHalfSize()
                if (layer.size != half || !layer.clip) {
                    layer.setRectOutline(size = half.toSize())
                    layer.clip = true
                    layer.compositingStrategy = CompositingStrategy.Offscreen
                }
                layer.record(size = half) { this@drawWithContent.drawContent() }
                clipRect(0f, 0f, size.width, size.height) {
                    scale(size.width / half.width, size.height / half.height, Offset.Zero) {
                        drawLayer(layer)
                    }
                }
            },
        content = { material(Modifier.fillMaxSize(), if (reduceOutput) reduced else backdrop) },
    ) { measurables, constraints ->
        // The animated sheet measures this surface at fixed bounds.
        val logical = IntSize(constraints.maxWidth, constraints.maxHeight)
        val capture = if (reduceOutput) logical.playerHalfSize() else logical
        val materialLayer = measurables.single().measure(Constraints.fixed(capture.width, capture.height))
        layout(logical.width, logical.height) {
            // No ancestor scale: the transform for the samples and the final draw are explicit.
            materialLayer.place(0, 0)
        }
    }
}

private fun IntSize.playerHalfSize() =
    IntSize((width ushr 1) + (width and 1), (height ushr 1) + (height and 1))

private class ReducedPlayerBackdrop(
    private val source: Backdrop,
    private val logicalDensity: Density,
    private val sheetCoordinates: () -> LayoutCoordinates?,
) : Backdrop {
    override val isCoordinatesDependent: Boolean get() = true
    override fun observeSourceChanges(observer: () -> Unit): () -> Unit =
        source.observeSourceChanges(observer)

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
    ) {
        val sheet = sheetCoordinates()?.takeIf { it.isAttached } ?: return
        val logical = sheet.size
        if (logical.width == 0 || logical.height == 0) return
        val half = logical.playerHalfSize()
        // The source callback accepts physical pixels at the sheet's full logical extent.
        // Convert from there to the half-size optical surface, not to the already reduced
        // source atlas; Glasmio manages its own capture scale and padding separately.
        scale(half.width / logical.width.toFloat(), half.height / logical.height.toFloat(), Offset.Zero) {
            val oldSize = drawContext.size
            val oldDensity = drawContext.density
            drawContext.size = logical.toSize()
            drawContext.density = logicalDensity
            try {
                // This passive surface has no independent press transform. Layout coordinates
                // already include any ancestor transform; don't infer one from the half child.
                with(source) { drawBackdrop(logicalDensity, sheet, null) }
            } finally {
                drawContext.size = oldSize
                drawContext.density = oldDensity
            }
        }
    }
}
