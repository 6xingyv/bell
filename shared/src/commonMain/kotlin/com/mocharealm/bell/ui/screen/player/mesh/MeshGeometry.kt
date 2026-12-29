// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.mesh

import androidx.compose.ui.graphics.ImageBitmap

internal class MeshFrame(
    val texture: ImageBitmap,
    val geometry: MeshGeometry,
    val mix: Float,
    val lyrics: Float,
    val wave: Float,
    val moving: Boolean,
    val resizing: Boolean = false,
    val hasAudioReaction: Boolean = false,
)

internal class MeshGeometry(val from: MeshGrid, val grid: MeshGrid) {
    private val positions = FloatArray(MeshGrid.COUNT * 2)
    private val prior = FloatArray(positions.size)

    private var flatWidth = 0f
    private var flatHeight = 0f

    fun project(width: Float, height: Float, frame: MeshFrame): FloatArray {
        if (frame.lyrics == 0f && flatWidth == width && flatHeight == height) return positions
        flatWidth = if (frame.lyrics == 0f) width else 0f
        flatHeight = height
        grid.project(positions, width, height, frame.lyrics, frame.wave)
        if (frame.lyrics > 0f && frame.mix < 1f && from !== grid) {
            from.project(prior, width, height, frame.lyrics, frame.wave)
            for (i in positions.indices) positions[i] =
                prior[i] + (positions[i] - prior[i]) * frame.mix
        }
        return positions
    }
}
