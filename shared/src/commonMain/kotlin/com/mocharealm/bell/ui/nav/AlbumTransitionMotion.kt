// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.FloatAnimationSpec
import androidx.compose.animation.core.FloatSpringSpec
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorizedFloatAnimationSpec
import androidx.compose.ui.geometry.Rect
import kotlin.math.PI
import kotlin.math.exp

internal const val AlbumNavigationDurationMillis = 350
internal val AlbumBoundsTransform = BoundsTransform { _, _ -> AlbumBoundsSpring }

// Glasmio's IosNavigationMotion uses a 0.3 s critical spring with a one-pixel
// settling threshold. Apply the same nanosecond curve to each edge of the bounds.
private object AlbumBoundsSpring : FiniteAnimationSpec<Rect> {
    override fun <V : AnimationVector> vectorize(
        converter: TwoWayConverter<Rect, V>
    ): VectorizedFloatAnimationSpec<V> = VectorizedFloatAnimationSpec(NavigationEdgeSpring)
}

private object NavigationEdgeSpring : FloatAnimationSpec {
    private val omega = 2.0 * PI / .3
    private val settling =
        FloatSpringSpec(
            dampingRatio = 1f,
            stiffness = (omega * omega).toFloat(),
            visibilityThreshold = 1f,
        )

    override fun getValueFromNanos(
        playTimeNanos: Long,
        initialValue: Float,
        targetValue: Float,
        initialVelocity: Float,
    ): Float {
        val time = playTimeNanos.coerceAtLeast(0) / 1e9
        val displacement = initialValue.toDouble() - targetValue
        val coefficient = initialVelocity + omega * displacement
        return (targetValue + (displacement + coefficient * time) * exp(-omega * time)).toFloat()
    }

    override fun getVelocityFromNanos(
        playTimeNanos: Long,
        initialValue: Float,
        targetValue: Float,
        initialVelocity: Float,
    ): Float {
        val time = playTimeNanos.coerceAtLeast(0) / 1e9
        val coefficient = initialVelocity + omega * (initialValue.toDouble() - targetValue)
        return ((initialVelocity - omega * coefficient * time) * exp(-omega * time)).toFloat()
    }

    override fun getDurationNanos(initialValue: Float, targetValue: Float, initialVelocity: Float) =
        settling.getDurationNanos(initialValue, targetValue, initialVelocity)

    override fun getEndVelocity(initialValue: Float, targetValue: Float, initialVelocity: Float) =
        0f
}
