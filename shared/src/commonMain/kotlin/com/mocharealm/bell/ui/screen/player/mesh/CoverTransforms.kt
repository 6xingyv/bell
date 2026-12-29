// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.mesh

import androidx.compose.ui.geometry.Offset
import kotlin.math.cos
import kotlin.math.sin

/** Each basis stores (cos, sin) divided by the size of that copy of the cover. */
internal class CoverTransforms {
    var scale = Offset.Zero
        private set

    var center = Offset.Zero
        private set

    var orbit = Offset.Zero
        private set

    var base = Offset.Zero
        private set

    var inset = Offset.Zero
        private set

    fun update(sx: Float, sy: Float, angle: Double) {
        scale = Offset(sx, sy)
        center = Offset(.1f + cos(angle / 140).toFloat(), -sin(angle / 140).toFloat())
        orbit = basis(angle / 70, 1.4f)
        base = basis(angle / 120, 2.8f)
        inset = basis(angle / 90, -1.4f)
    }

    private fun basis(angle: Double, size: Float) =
        Offset(cos(angle).toFloat() / size, sin(angle).toFloat() / size)
}
