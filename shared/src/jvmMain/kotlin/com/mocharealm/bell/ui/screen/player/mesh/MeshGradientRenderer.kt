// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.mesh

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.skiaPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.VertexMode

internal fun prepareCover(bytes: ByteArray): MeshAlbum? {
    val decoded = ImageIO.read(ByteArrayInputStream(bytes)) ?: return null
    val scaled = BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB)
    val graphics = scaled.createGraphics()
    try {
        graphics.setRenderingHint(
            RenderingHints.KEY_INTERPOLATION,
            RenderingHints.VALUE_INTERPOLATION_BILINEAR,
        )
        graphics.drawImage(decoded, 0, 0, 128, 128, null)
    } finally {
        graphics.dispose()
    }
    val pixels = scaled.getRGB(0, 0, 128, 128, null, 0, 128)
    return MeshAlbum(
        SceneShader(sceneImage(pixels, 128, 128).asSkiaBitmap()),
        FengArtwork.analyze(pixels),
    )
}

internal fun sceneImage(pixels: IntArray, w: Int, h: Int) =
    Bitmap()
        .apply {
            val data = ByteBuffer.allocate(w * h * 4).order(ByteOrder.nativeOrder())
            data.asIntBuffer().put(pixels, 0, w * h)
            check(installPixels(ImageInfo.makeN32Premul(w, h), data.array(), w * 4))
            setImmutable()
        }
        .asComposeImageBitmap()

internal fun sceneHalf(value: Float): Short = java.lang.Float.floatToFloat16(value)

internal fun sceneTexture(data: ByteBuffer, w: Int, h: Int) =
    Bitmap()
        .apply {
            val info = ImageInfo(w, h, ColorType.RGBA_F16, ColorAlphaType.PREMUL)
            check(installPixels(info, data.array(), w * 8))
            setImmutable()
        }
        .asComposeImageBitmap()

internal class SceneShader(bitmap: Bitmap) {
    private val paint = Paint()
    private val builder =
        RuntimeShaderBuilder(RuntimeEffect.makeForShader(ShaderSource.SCENE)).apply {
            Image.makeFromBitmap(bitmap).use {
                it.makeShader(FilterTileMode.MIRROR, FilterTileMode.MIRROR, SamplingMode.LINEAR)
                    .use { s -> child("art", s) }
            }
        }

    fun draw(
        canvas: Canvas,
        bounds: Rect,
        transform: CoverTransforms,
        dim: Float,
        sat: Float,
        contrast: Float,
    ) {
        builder.uniform(
            "viewport",
            1f / bounds.width,
            1f / bounds.height,
            transform.scale.x,
            transform.scale.y,
        )
        builder.uniform(
            "orbit",
            transform.center.x,
            transform.center.y,
            transform.orbit.x,
            transform.orbit.y,
        )
        builder.uniform(
            "layers",
            transform.base.x,
            transform.base.y,
            transform.inset.x,
            transform.inset.y,
        )
        builder.uniform("tone", dim, sat, contrast)
        builder.makeShader().use { paint.skiaPaint.shader = it }
        canvas.drawRect(bounds, paint)
    }
}

internal class MeshGradientRenderer {
    private val builder = RuntimeShaderBuilder(RuntimeEffect.makeForShader(ShaderSource.FINAL))

    @Composable fun observeGpu(enabled: Boolean) {}

    fun detachLayer(layer: GraphicsLayer) {}

    fun draw(scope: DrawScope, layer: GraphicsLayer, frame: FengFrame) =
        with(scope) {
            val image = frame.texture.asSkiaBitmap()
            builder.uniform("resolution", image.width.toFloat(), image.height.toFloat())
            builder.uniform("renderSize", size.width, size.height)
            Image.makeFromBitmap(image).use {
                it.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR)
                    .use { s -> builder.child("scene", s) }
            }
            builder.makeShader().use { shader ->
                org.jetbrains.skia.Paint().use { paint ->
                    paint.shader = shader
                    val xy = frame.geometry.project(size.width, size.height, frame)
                    drawIntoCanvas {
                        it.nativeCanvas.drawVertices(
                            VertexMode.TRIANGLES,
                            xy,
                            null,
                            FengGrid.uv,
                            FengGrid.indices,
                            BlendMode.SRC,
                            paint,
                        )
                    }
                }
            }
        }
}
