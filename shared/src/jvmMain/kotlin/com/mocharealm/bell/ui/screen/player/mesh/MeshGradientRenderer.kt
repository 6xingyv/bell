// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.mesh

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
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

internal actual fun prepareCover(bytes: ByteArray): MeshAlbum? {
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
        MeshArtwork.analyze(pixels),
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

internal actual class SceneShader(bitmap: Bitmap) {
    private val paint = Paint()
    private val builder =
        RuntimeShaderBuilder(RuntimeEffect.makeForShader(ShaderSource.SCENE)).apply {
            Image.makeFromBitmap(bitmap).use {
                it.makeShader(FilterTileMode.MIRROR, FilterTileMode.MIRROR, SamplingMode.LINEAR)
                    .use { s -> child("art", s) }
            }
        }

    actual fun draw(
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

internal actual class MeshGradientRenderer actual constructor() {
    private val builder = RuntimeShaderBuilder(RuntimeEffect.makeForShader(ShaderSource.FINAL))
    private var paint: org.jetbrains.skia.Paint? = null
    private var cachedTexture: ImageBitmap? = null
    private var cachedFinalShader: org.jetbrains.skia.Shader? = null
    private var cachedWidth: Float = Float.NaN
    private var cachedHeight: Float = Float.NaN
    private var cachedFrame: MeshFrame? = null
    private var cachedVertices: FloatArray? = null

    @Composable actual fun observeGpu(enabled: Boolean) {}

    actual fun detachLayer(layer: GraphicsLayer) {
        paint?.shader = null
        cachedFinalShader?.close()
        cachedFinalShader = null
        paint?.close()
        paint = null
        cachedTexture = null
        cachedFrame = null
        cachedVertices = null
        cachedWidth = Float.NaN
        cachedHeight = Float.NaN
    }

    actual fun draw(scope: DrawScope, layer: GraphicsLayer, frame: MeshFrame) =
        with(scope) {
            val width = size.width
            val height = size.height
            val textureChanged = frame.texture !== cachedTexture
            val sizeChanged = width != cachedWidth || height != cachedHeight
            if (textureChanged) {
                val image = frame.texture.asSkiaBitmap()
                builder.uniform("resolution", image.width.toFloat(), image.height.toFloat())
                Image.makeFromBitmap(image).use {
                    it.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR)
                        .use { s -> builder.child("scene", s) }
                }
                cachedTexture = frame.texture
            }
            if (sizeChanged) {
                builder.uniform("renderSize", width, height)
            }
            val activePaint = paint ?: org.jetbrains.skia.Paint().also { paint = it }
            if (textureChanged || sizeChanged || cachedFinalShader == null) {
                val nextShader = builder.makeShader()
                activePaint.shader = nextShader
                cachedFinalShader?.close()
                cachedFinalShader = nextShader
            }
            val xy =
                if (frame !== cachedFrame || sizeChanged || cachedVertices == null) {
                    frame.geometry.project(width, height, frame).also {
                        cachedFrame = frame
                        cachedVertices = it
                    }
                } else {
                    cachedVertices!!
                }
            cachedWidth = width
            cachedHeight = height
            drawIntoCanvas {
                it.nativeCanvas.drawVertices(
                    VertexMode.TRIANGLES,
                    xy,
                    null,
                    MeshGrid.uv,
                    MeshGrid.indices,
                    BlendMode.SRC,
                    activePaint,
                )
            }
        }
}

internal actual class SceneTexture actual constructor(private val w: Int, private val h: Int) {
    private val rgba = ByteBuffer.allocate(w * h * 8).order(ByteOrder.nativeOrder())
    private val half = rgba.asShortBuffer()

    actual fun upload(rgb: FloatArray): ImageBitmap {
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
}
