// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import io.github.neoruaa.glasmio.glass.render.Backdrop
import androidx.compose.ui.platform.LocalDensity

@Composable
internal actual fun playerWindowCorners(): PlayerWindowCorners {
    val view = androidx.compose.ui.platform.LocalView.current
    val density = LocalDensity.current
    fun radius(position: Int) =
        with(density) { (view.rootWindowInsets?.getRoundedCorner(position)?.radius ?: 0).toDp() }
    return PlayerWindowCorners(
        radius(android.view.RoundedCorner.POSITION_TOP_LEFT),
        radius(android.view.RoundedCorner.POSITION_TOP_RIGHT),
        radius(android.view.RoundedCorner.POSITION_BOTTOM_RIGHT),
        radius(android.view.RoundedCorner.POSITION_BOTTOM_LEFT),
    )
}

// HWUI handles accelerated corner clipping through the Android outline.
internal actual val usePlayerCanvasClip: Boolean = Build.VERSION.SDK_INT >= 35

internal const val useFullResolutionPlayerGlass: Boolean = false

@Composable
internal fun PlacePlayerGlass(
    modifier: Modifier,
    backdrop: Backdrop,
    logicalDensity: Density,
    reduceOutput: Boolean,
    material: @Composable (Modifier, Backdrop) -> Unit,
) {
    material(
        if (!reduceOutput) modifier else modifier.layout { measurable, constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val placeable = measurable.measure(Constraints.fixed((width + 1) / 2, (height + 1) / 2))
            layout(width, height) {
                placeable.placeWithLayer(0, 0) {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = width / placeable.width.coerceAtLeast(1).toFloat()
                    scaleY = height / placeable.height.coerceAtLeast(1).toFloat()
                    compositingStrategy = CompositingStrategy.Offscreen
                }
            }
        },
        backdrop,
    )
}
