// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.mesh

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.util.Half
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import java.nio.ByteBuffer

internal fun prepareCover(bytes: ByteArray): MeshAlbum? {
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    val bitmap = Bitmap.createScaledBitmap(decoded, 128, 128, true)
    if (decoded !== bitmap) decoded.recycle()
    val pixels = IntArray(128 * 128)
    bitmap.getPixels(pixels, 0, 128, 0, 0, 128, 128)
    return MeshAlbum(SceneShader(bitmap), FengArtwork.analyze(pixels))
}

internal fun sceneHalf(value: Float): Short = Half.toHalf(value)

internal fun sceneTexture(data: ByteBuffer, w: Int, h: Int) =
    Bitmap.createBitmap(w, h, Bitmap.Config.RGBA_F16)
        .apply { copyPixelsFromBuffer(data) }
        .asImageBitmap()

// Android raster canvases reject RuntimeShader. Use the same affine uniforms with
// a bitmap shader and a color matrix, keeping the small prepass off the UI thread.
internal class SceneShader(bitmap: Bitmap) {
    private val texture = BitmapShader(bitmap, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR)
    private val brush = Paint(Paint.FILTER_BITMAP_FLAG).apply { shader = texture }
    private val matrix = Matrix()
    private val values = FloatArray(9).apply { this[8] = 1f }
    private val color = FloatArray(20).apply { this[18] = 1f }
    private val filters = arrayOfNulls<ColorMatrixColorFilter>(3)
    private var lastDim = -1f
    private var lastSat = -1f
    private var lastContrast = -1f

    private fun updateTone(dim: Float, sat: Float, contrast: Float) {
        if (lastDim == dim && lastSat == sat && lastContrast == contrast) return
        lastDim = dim
        lastSat = sat
        lastContrast = contrast
        for (i in 0..2) {
            val gain = .905f * contrast * (1 - dim - .0076f * i)
            for (row in 0..2) {
                val k = row * 5
                color[k] = gain * (1 - sat) * .2126f
                color[k + 1] = gain * (1 - sat) * .7152f
                color[k + 2] = gain * (1 - sat) * .0722f
                color[k + row] += gain * sat
                color[k + 4] = 255f * (.095f + .4525f * (1 - contrast))
            }
            filters[i] = ColorMatrixColorFilter(color)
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
        updateTone(dim, sat, contrast)
        val target = canvas.nativeCanvas
        val scaleX = bounds.width / transform.scale.x
        val scaleY = bounds.height / transform.scale.y
        fun layer(cx: Float, cy: Float, basis: Offset, index: Int) {
            val u = basis.x
            val v = basis.y
            val inv = -1f / ((u * u + v * v) * 128f)
            values[0] = u * inv * scaleX
            values[1] = v * inv * scaleX
            values[2] = bounds.width * .5f + cx * scaleX - 64f * (values[0] + values[1])
            values[3] = -v * inv * scaleY
            values[4] = u * inv * scaleY
            values[5] = bounds.height * .5f + cy * scaleY - 64f * (values[3] + values[4])
            matrix.setValues(values)
            brush.colorFilter = filters[index]
            val save = target.save()
            target.concat(matrix)
            target.drawRect(0f, 0f, 128f, 128f, brush)
            target.restoreToCount(save)
        }
        layer(0f, 0f, transform.base, 0)
        layer(-.25f, .15f, transform.inset, 2)
        layer(transform.center.x, transform.center.y, transform.orbit, 1)
    }
}
