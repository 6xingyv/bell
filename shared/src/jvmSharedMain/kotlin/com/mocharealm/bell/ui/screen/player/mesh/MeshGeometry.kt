// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.mesh

internal class MeshGeometry(val from: FengGrid, val grid: FengGrid) {
    private val positions = FloatArray(FengGrid.COUNT * 2)
    private val prior = FloatArray(positions.size)

    private var flatWidth = 0f
    private var flatHeight = 0f

    fun project(width: Float, height: Float, frame: FengFrame): FloatArray {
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
