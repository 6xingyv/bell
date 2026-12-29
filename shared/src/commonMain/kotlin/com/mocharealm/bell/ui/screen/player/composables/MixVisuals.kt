// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.composables

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntSize
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.playback.normalizedPlaybackItemId
import com.mocharealm.bell.ui.composables.MusicArtwork
import com.mocharealm.bell.ui.screen.player.PlayerState
import com.mocharealm.bell.ui.screen.player.PlayerViewModel
import androidx.compose.runtime.IntState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.drawscope.translate
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

@Composable
internal fun MixingLabel(label: String) {
    val sweep = rememberInfiniteTransition(label = "Mixing").animateFloat(
        -1f, 2f, infiniteRepeatable(tween(1900, easing = LinearEasing)), label = "Sweep"
    )
    val center = sweep.value
    val brush = Brush.horizontalGradient(
        List(9) { index ->
            val intensity = (1f - kotlin.math.abs(center - index / 8f)).coerceIn(0f, 1f)
            Color.White.copy(alpha = .34f + .66f * intensity)
        }
    )
    val glow = (1f - kotlin.math.abs(center - .5f)).coerceIn(0f, 1f)
    GlowingTimelineLabel(label, brush, glow)
}

internal class MixVisual(val outgoing: Item, val incoming: Item, val progress: () -> Float)

internal val LocalMixVisual = compositionLocalOf<MixVisual?> { null }

@Composable
internal fun rememberMixVisual(state: PlayerState, current: Item, position: IntState): MixVisual? {
    state.remote?.let { remote ->
        val frame = remote.overlap ?: return null
        val incoming = frame.sample.incoming
        val clip = remote.queueItems[incoming.id.normalizedPlaybackItemId()]
            ?: state.queue.firstOrNull { it.id.normalizedPlaybackItemId() == incoming.id.normalizedPlaybackItemId() }
            ?: return null
        if (clip.id == current.id) return null
        val progress = animateFloatAsState(frame.sample.progress, tween(115, easing = LinearEasing), label = "Remote overlap")
        return remember(frame.deviceId, frame.sample.epoch, current.id, incoming.entryId) {
            MixVisual(current, clip) { progress.value }
        }
    }
    val window = state.audio.mix ?: return null
    if (!state.autoMix) return null
    val clock = rememberUpdatedState(position)
    val timing = rememberUpdatedState(window)
    return remember(window.targetKey) {
        val target = state.queue.getOrNull(state.queueKeys.indexOf(window.targetKey))
        if (target == null || target.id == current.id) null
        else MixVisual(current, target) { timing.value.progress(clock.value.intValue.toLong()) }
    }
}

// Sample one continuous gradient field. Move the sampling window instead of
// generating a new random texture on every frame.
private val cloud by lazy {
    val side = 160
    val random = Random(42)
    val gradients = Array(8) {
        Array(8) {
            val angle = random.nextDouble() * 2 * kotlin.math.PI
            Offset(cos(angle).toFloat(), sin(angle).toFloat())
        }
    }
    fun smooth(t: Float) = t * t * t * (t * (t * 6 - 15) + 10)
    fun blend(a: Float, b: Float, t: Float) = a + (b - a) * t
    fun noise(x: Float, y: Float): Float {
        val i = x.toInt()
        val j = y.toInt()
        val u = x - i
        val v = y - j
        fun dot(dx: Int, dy: Int): Float {
            val g = gradients[(i + dx) % 8][(j + dy) % 8]
            return g.x * (u - dx) + g.y * (v - dy)
        }
        return blend(
            blend(dot(0, 0), dot(1, 0), smooth(u)),
            blend(dot(0, 1), dot(1, 1), smooth(u)), smooth(v)
        )
    }
    val image = ImageBitmap(side, side)
    val canvas = Canvas(image)
    val paint = Paint().apply { strokeWidth = 1f; isAntiAlias = false }
    val points = Array(128) { mutableListOf<Offset>() }
    for (y in 0 until side) for (x in 0 until side) {
        val warp = noise(x / 32f + 3f, y / 32f + 1f)
        val u = x + 9f * warp
        val v = y + 7f * noise(x / 29f, y / 29f + 2f)
        val n = noise(u / 23f, v / 23f) +
            .44f * noise(u / 11f, v / 11f) +
            .16f * noise(u / 5f, v / 5f)
        points[(64 + 76 * n).toInt().coerceIn(0, 127)].add(Offset(x + .5f, y + .5f))
    }
    points.forEachIndexed { level, pixels ->
        paint.color = Color.White.copy(alpha = (level + .5f) / points.size)
        if (pixels.isNotEmpty()) canvas.drawPoints(PointMode.Points, pixels, paint)
    }
    image
}

@Composable
internal fun MixIncomingCover(
    state: PlayerState,
    mix: MixVisual,
    viewModel: PlayerViewModel,
    modifier: Modifier,
) {
    val matrix = remember { ColorMatrix() }
    MusicArtwork(
        state.artwork, mix.incoming,
        modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                val progress = mix.progress()
                if (progress <= 0f) return@drawWithContent
                drawContent()
                // A soft threshold lets individual patches resolve before their neighbours.
                val edge = (4f * progress * (1f - progress)).coerceIn(0f, 1f)
                val contrast = 3.2f * edge * edge
                val reveal = progress + (progress - .5f) * edge * .8f
                matrix[3, 3] = contrast
                matrix[3, 4] = (reveal - .5f * contrast) * 255f
                translate(-size.width * .13f * progress, -size.height * .09f * progress) {
                    drawImage(
                        cloud, dstSize = IntSize((size.width * 1.15f).toInt(), (size.height * 1.15f).toInt()),
                        colorFilter = ColorFilter.colorMatrix(matrix),
                        blendMode = BlendMode.DstIn, filterQuality = FilterQuality.Low,
                    )
                }
            },
        viewModel::loadArtwork, 9.dp,
    )
}
