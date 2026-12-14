// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.mesh

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntSize
import com.mocharealm.bell.domain.playback.MusicSpectrum
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

internal class MeshAlbum(
    val shader: SceneShader,
    val tone: FengArtwork,
    val grid: FengGrid = FengGrid.generate(),
)

internal class FengFrame(
    val texture: ImageBitmap,
    val geometry: MeshGeometry,
    val mix: Float,
    val lyrics: Float,
    val wave: Float,
    val moving: Boolean,
)

/** All scene state and scratch buffers are confined to a serial dispatcher. */
internal class FengScene {
    private var current: MeshAlbum? = null
    private var previous: MeshAlbum? = null
    private lateinit var geometry: MeshGeometry
    private var fade = 1f
    private var phase = 0.0
    private var lastTime = 0L
    private val easing = CubicBezierEasing(.42f, 0f, .58f, 1f)
    private var start = 0f
    private var target = 0f
    private var progress = 1f
    private var lyric = 0f
    private var blur = 80f
    private var audioMix = 0f
    private val transform = CoverTransforms()
    private val fadePaint = Paint()
    private val basePaint = Paint().apply { color = Color(0xFF181818) }
    private var buffer: SceneBuffer? = null

    fun render(
        album: MeshAlbum,
        size: IntSize,
        time: Long,
        playing: Boolean,
        showLyrics: Boolean,
        spectrum: MusicSpectrum,
        reactive: Boolean,
        resetClock: Boolean,
        mixProgress: Float? = null,
    ): FengFrame {
        val dt =
            if (resetClock || lastTime == 0L) 0f else ((time - lastTime) / 1e9f).coerceIn(0f, .1f)
        lastTime = time
        if (current !== album) {
            geometry = MeshGeometry(current?.grid ?: album.grid, album.grid)
            previous = current
            current = album
            fade = if (previous == null) 1f else 0f
        }
        fade = if (mixProgress != null && previous != null) mixProgress
            else fade + (1f - fade) * (dt / .3f)
        if (fade >= .999f) {
            previous = null
            fade = 1f
        }
        val width = size.width.toFloat()
        val height = size.height.toFloat()
        val wide = width >= 1024 && width >= height * 1.3f
        if (playing) phase += dt * if (wide) 130.0 else 91.0
        val mode = if (showLyrics) 1f else 0f
        if (mode != target) {
            start = lyric
            target = mode
            progress = 0f
        }
        progress = minOf(1f, progress + dt / .4f)
        lyric = start + (target - start) * easing.transform(progress)
        val blurTarget =
            when {
                showLyrics && wide -> 60f
                showLyrics -> if (width > 1024 || height > 1200) 47.5f else 42.5f
                wide -> 100f
                else -> 80f
            }
        blur += (blurTarget - blur).coerceIn(-30f * dt, 30f * dt)
        // Feng uses a linear 400 ms audio ramp independently of the eased grid.
        // MusicSpectrum already contains the four-sample attack and peak decay.
        val drive = if (reactive && playing && showLyrics) 1f else 0f
        audioMix += (drive - audioMix).coerceIn(-2.5f * dt, 2.5f * dt)
        val low = spectrum.low * audioMix
        val mid = spectrum.mid * audioMix
        val high = spectrum.high * audioMix
        val bass = .9f * low + .1f * mid
        val zoom = (1f + .33f * bass * bass) * (1.25f - .25f * lyric)
        val density =
            if (wide) minOf(width / 1366f, height / 1024f) else minOf(width / 645f, height / 1398f)
        val scale = .07f / ((maxOf(1f, density) * 20f).roundToInt() * .05f)
        val w = (width * scale * .5f).roundToInt().coerceIn(12, 160)
        val h = (height * scale * .5f).roundToInt().coerceIn(12, 160)
        val buf =
            buffer?.takeIf { it.w == w && it.h == h } ?: SceneBuffer(w, h).also { buffer = it }
        val angle = phase * PI / 30
        val longest = maxOf(width, height)
        val old = previous
        val scrim =
            album.tone.scrim +
                ((old?.tone?.scrim ?: album.tone.scrim) - album.tone.scrim) * (1f - fade)
        val sat =
            album.tone.saturation +
                ((old?.tone?.saturation ?: album.tone.saturation) - album.tone.saturation) *
                    (1f - fade)
        val saturation =
            sat * (if (width < 1024) 1.8f else 2.4f) + high * .166f + (1f - lyric) * .5f
        transform.update(width / longest * 2 / zoom, -height / longest * 2 / zoom, angle)
        fun draw(cover: MeshAlbum) {
            buf.canvas.drawRect(buf.bounds, basePaint)
            cover.shader.draw(
                buf.canvas,
                buf.bounds,
                transform,
                scrim,
                saturation,
                1f + low * .076f,
            )
        }
        if (old == null) draw(album)
        else {
            draw(old)
            if (fade > 0f) {
                fadePaint.alpha = fade
                buf.canvas.saveLayer(buf.bounds, fadePaint)
                try {
                    draw(album)
                } finally {
                    buf.canvas.restore()
                }
            }
        }
        val triangle =
            acos(sin(phase * PI * (if (wide) .0015 else .00075)).coerceIn(-1.0, 1.0)) / PI
        val wave = smooth((smooth(triangle.toFloat()) / .78f).coerceIn(0f, 1f))
        return FengFrame(
            buf.finish(blur * .07f),
            geometry,
            smooth(fade),
            lyric,
            wave,
            playing || old != null || progress < 1f || abs(blurTarget - blur) > .001f,
        )
    }

    private fun smooth(x: Float) = x * x * (3f - 2f * x)
}

/** Rasterize above the blur resolution. Only the small, immutable result crosses to HWUI. */
private class SceneBuffer(val w: Int, val h: Int) {
    private val scene = ImageBitmap(w * 4, h * 4)
    val canvas = Canvas(scene)
    val bounds = Rect(0f, 0f, 4f * w, 4f * h)
    private val pixels = IntArray(w * h * 16)
    private val rgb = FloatArray(w * h * 3)
    private val temp = FloatArray(rgb.size)
    // Keep sub-byte gradients until the final filtered and dithered draw.
    private val rgba = ByteBuffer.allocate(w * h * 8).order(ByteOrder.nativeOrder())
    private val half = rgba.asShortBuffer()
    private val weights = FloatArray(32)
    private var lastSigma = 0f

    fun finish(sigma: Float): ImageBitmap {
        scene.readPixels(pixels)
        for (y in 0 until h) for (x in 0 until w) {
            // Every kernel has a sigma of at least 2.97 texels at this level.
            // Fuse the two box reductions before the separable Gaussian.
            var rb = 0
            var green = 0
            for (dy in 0..3) {
                val row = (4 * y + dy) * 4 * w + x * 4
                for (dx in 0..3) {
                    val pixel = pixels[row + dx]
                    rb += pixel and 0xff00ff
                    green += pixel shr 8 and 255
                }
            }
            val dst = (y * w + x) * 3
            rgb[dst] = (rb ushr 16) / 16f
            rgb[dst + 1] = green / 16f
            rgb[dst + 2] = (rb and 65535) / 16f
        }
        if (sigma != lastSigma) {
            for (i in weights.indices) weights[i] = exp(-i * i / (2f * sigma * sigma))
            lastSigma = sigma
        }
        val radius = minOf(31, (sigma * 4).roundToInt())
        blur(rgb, temp, w, h, radius)
        blur(temp, rgb, h, w, radius)
        half.clear()
        for (i in rgb.indices step 3) {
            half.put(sceneHalf(rgb[i] / 255f))
            half.put(sceneHalf(rgb[i + 1] / 255f))
            half.put(sceneHalf(rgb[i + 2] / 255f))
            half.put(0x3c00) // 1.0 in binary16
        }
        rgba.rewind()
        return sceneTexture(rgba, w, h)
    }

    // Transpose each pass for contiguous reads. Renormalize at the image boundary.
    private fun blur(src: FloatArray, dst: FloatArray, width: Int, height: Int, radius: Int) {
        for (y in 0 until height) for (x in 0 until width) {
            var r = 0f
            var g = 0f
            var b = 0f
            var total = 0f
            for (i in maxOf(0, x - radius)..minOf(width - 1, x + radius)) {
                val k = weights[abs(i - x)]
                val j = (y * width + i) * 3
                r += k * src[j]
                g += k * src[j + 1]
                b += k * src[j + 2]
                total += k
            }
            val offset = (x * height + y) * 3
            dst[offset] = r / total
            dst[offset + 1] = g / total
            dst[offset + 2] = b / total
        }
    }
}
