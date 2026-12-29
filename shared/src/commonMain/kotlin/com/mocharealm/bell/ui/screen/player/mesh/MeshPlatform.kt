// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.mesh

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer

internal expect fun prepareCover(bytes: ByteArray): MeshAlbum?

internal expect class SceneShader {
    fun draw(canvas: Canvas, bounds: Rect, transform: CoverTransforms, dim: Float, sat: Float, contrast: Float)
}

internal expect class SceneTexture(w: Int, h: Int) {
    fun upload(rgb: FloatArray): ImageBitmap
}

internal expect class MeshGradientRenderer() {
    @Composable fun observeGpu(enabled: Boolean)
    fun detachLayer(layer: GraphicsLayer)
    fun draw(scope: DrawScope, layer: GraphicsLayer, frame: MeshFrame)
}
