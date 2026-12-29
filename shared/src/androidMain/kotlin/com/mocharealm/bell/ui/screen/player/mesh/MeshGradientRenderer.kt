// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.mesh

import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntSize

internal actual class MeshGradientRenderer actual constructor() {
    private val resolution = MeshResolution()
    private val shader = RuntimeShader(ShaderSource.FINAL)
    private val paint =
        Paint().apply {
            shader = this@MeshGradientRenderer.shader
            blendMode = BlendMode.SRC
        }
    private var recorded: MeshFrame? = null
    private var recordedLayer: GraphicsLayer? = null

    @Composable
    actual fun observeGpu(enabled: Boolean) {
        val window = LocalActivity.current?.window
        DisposableEffect(window, enabled) {
            if (enabled && window != null) {
                val listener =
                    Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
                        if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 0L) {
                            resolution.sample(
                                metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP),
                                metrics.getMetric(FrameMetrics.TOTAL_DURATION),
                                metrics.getMetric(FrameMetrics.GPU_DURATION),
                                metrics.getMetric(FrameMetrics.DEADLINE),
                            )
                        }
                    }
                window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
                onDispose {
                    window.removeOnFrameMetricsAvailableListener(listener)
                    resolution.resetSamples()
                }
            } else onDispose {}
        }
    }

    actual fun detachLayer(layer: GraphicsLayer) {
        if (recordedLayer === layer) {
            recordedLayer = null
            recorded = null
        }
    }

    actual fun draw(scope: DrawScope, layer: GraphicsLayer, frame: MeshFrame) =
        with(scope) {
            if (size.isEmpty()) return@with
            val scale =
                minOf(.5f, 720f / size.minDimension, 1440f / size.maxDimension) * resolution.factor
            val buffer =
                IntSize(
                    (size.width * scale).toInt().coerceAtLeast(1),
                    (size.height * scale).toInt().coerceAtLeast(1),
                )
            if (recorded !== frame || recordedLayer !== layer || layer.size != buffer) {
                val image = frame.texture.asAndroidBitmap()
                shader.setInputShader(
                    "scene",
                    BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                        setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
                    },
                )
                shader.setFloatUniform("resolution", image.width.toFloat(), image.height.toFloat())
                shader.setFloatUniform("renderSize", buffer.width.toFloat(), buffer.height.toFloat())
                layer.clip = true
                layer.compositingStrategy = CompositingStrategy.Offscreen
                layer.record(buffer) {
                    drawIntoCanvas {
                        render(
                            it.nativeCanvas,
                            buffer.width.toFloat(),
                            buffer.height.toFloat(),
                            frame,
                        )
                    }
                }
                resolution.record(System.nanoTime())
                recorded = frame
                recordedLayer = layer
            }
            withTransform({
                scale(size.width / buffer.width, size.height / buffer.height, Offset.Zero)
            }) {
                drawLayer(layer)
            }
        }

    private fun render(canvas: Canvas, width: Float, height: Float, frame: MeshFrame) {
        val geometry = frame.geometry
        val xy = geometry.project(width, height, frame)
        canvas.drawVertices(
            Canvas.VertexMode.TRIANGLES,
            xy.size,
            xy,
            0,
            MeshGrid.uv,
            0,
            null,
            0,
            MeshGrid.indices,
            0,
            MeshGrid.indices.size,
            paint,
        )
    }
}
