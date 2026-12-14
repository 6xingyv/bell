// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.mesh

import androidx.compose.ui.graphics.asSkiaBitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.VertexMode

class FengSceneTest {
    @Test
    fun finalShaderPreservesFractionalGrayWithoutBroadStripes() {
        val data = ByteBuffer.allocate(8).order(ByteOrder.nativeOrder())
        repeat(3) { data.putShort(sceneHalf(.25f)) }
        data.putShort(sceneHalf(1f))
        data.rewind()
        val side = 128
        val effect = RuntimeEffect.makeForShader(ShaderSource.FINAL)
        val builder = RuntimeShaderBuilder(effect)
        builder.uniform("resolution", 1f, 1f)
        builder.uniform("renderSize", side.toFloat(), side.toFloat())
        Image.makeFromBitmap(sceneTexture(data, 1, 1).asSkiaBitmap()).use { image ->
            image.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR)
                .use { builder.child("scene", it) }
        }
        Bitmap().use { output ->
            check(output.allocN32Pixels(side, side))
            val grid = FengGrid.generate(Random(42))
            val xy = FloatArray(FengGrid.uv.size)
            grid.project(xy, side.toFloat(), side.toFloat(), 0f, 0f)
            Canvas(output).use { canvas ->
                Paint().use { paint ->
                    builder.makeShader().use { shader ->
                        paint.shader = shader
                        canvas.drawVertices(
                            VertexMode.TRIANGLES, xy, null, FengGrid.uv,
                            FengGrid.indices, BlendMode.SRC, paint,
                        )
                    }
                }
            }
            // A quarter gray is 63.75. Each small tile must average close to it,
            // even when a single source texel covers the whole screen.
            for (y in 0 until side step 16) for (x in 0 until side step 16) {
                var sum = 0
                for (dy in 0..15) for (dx in 0..15) {
                    sum += output.getColor(x + dx, y + dy) and 255
                }
                assertEquals(63.75f, sum / 256f, .12f)
            }
        }
    }

    @Test
    fun sharedGridIsManifoldWithNoDuplicatedSeams() {
        val uv = FengGrid.uv
        val indices = FengGrid.indices
        assertEquals(65 * 65 * 2, uv.size)
        assertEquals(64 * 64 * 6, indices.size)
        val points = HashSet<Pair<Float, Float>>()
        for (i in uv.indices step 2) assertTrue(points.add(uv[i] to uv[i + 1]))
        for (i in indices.indices step 3) {
            val a = indices[i] * 2
            val b = indices[i + 1] * 2
            val c = indices[i + 2] * 2
            assertEquals(
                1f / 4096,
                (uv[b] - uv[a]) * (uv[c + 1] - uv[a + 1]) -
                    (uv[c] - uv[a]) * (uv[b + 1] - uv[a + 1]),
            )
        }
    }

    @Test
    fun projectionIsStableAndCoversTheViewport() {
        val xy = FloatArray(FengGrid.uv.size)
        for (seed in 0..6) {
            val grid = FengGrid.generate(Random(seed))
            for (wave in listOf(0f, .5f, 1f)) for (lyrics in listOf(0f, .5f, 1f)) {
                grid.project(xy, 1080f, 2400f, lyrics, wave)
                assertTrue(xy.all { it.isFinite() })
                for (i in 0..64) {
                    assertTrue(xy[130 * i] < 0 && xy[130 * i + 128] > 1080)
                    assertTrue(xy[2 * i + 1] < 0 && xy[64 * 130 + 2 * i + 1] > 2400)
                }
                if (lyrics == 0f) {
                    assertEquals(540f, xy[4224], .001f)
                    assertEquals(1200f, xy[4225], .001f)
                }
            }
        }
    }

    @Test
    fun scrimAndSaturationRespondToArtwork() {
        val dim = FengArtwork.analyze(intArrayOf(0xff151515.toInt()))
        val light = FengArtwork.analyze(intArrayOf(-1))
        val red = FengArtwork.analyze(intArrayOf(0xffff0000.toInt()))
        assertEquals(.35f, dim.scrim)
        assertTrue(light.scrim > dim.scrim)
        assertTrue(red.saturation < light.saturation)
    }

    @Test
    fun resolutionOnlyRespondsToMatchingGpuFramesAndRecoversSlowly() {
        val controller = MeshResolution()
        fun frame(load: Long) {
            controller.record(100)
            controller.sample(90, 50, load, 100)
        }
        repeat(40) {
            controller.sample(90, 50, 95, 100)
            frame(-1)
        }
        assertEquals(1f, controller.factor)
        repeat(5) { frame(90) }
        assertEquals(1f, controller.factor)
        frame(90)
        assertEquals(.9f, controller.factor)
        repeat(100) { frame(90) }
        assertEquals(.6f, controller.factor)
        repeat(59) { frame(20) }
        assertEquals(.6f, controller.factor)
        frame(20)
        assertTrue(abs(.7f - controller.factor) < .00001f)
    }
}
