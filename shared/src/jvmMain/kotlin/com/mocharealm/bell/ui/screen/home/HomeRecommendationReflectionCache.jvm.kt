// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import coil3.BitmapImage
import coil3.Image as CoilImage
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.nav.LocalMusicSharedScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Color
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorInfo
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Picture
import org.jetbrains.skia.PictureRecorder
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import kotlin.math.roundToInt

private val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
private val reflectionWorker = Dispatchers.Default.limitedParallelism(1)
private const val MaxReflectionPixels = 256 * 1024L

// Record at most one reflection globally until that picture has been consumed.
// Other visible cards keep their existing live draw, without queuing pictures.
private object ReflectionBakeSlot {
    private var busy by mutableStateOf(false)

    fun tryAcquire(): Boolean {
        if (busy) return false
        busy = true
        return true
    }

    fun release() { busy = false }
}

/** Cache only the intrinsic, bounded reflection image, never the card or the backdrop. */
@Composable
internal actual fun Modifier.homeRecommendationReflectionCache(artwork: CoilImage?): Modifier {
    // Coil's JVM BitmapImage is CPU pixels. Do not send a texture-backed or
    // mutable painter to the worker, or capture a scene during a shared motion.
    if (!windows || artwork !is BitmapImage || !artwork.bitmap.isImmutable ||
        LocalMusicSharedScope.current?.isTransitionActive == true
    ) return this
    val density = LocalDensity.current.density
    val dark = LocalMusicDark.current
    val scope = rememberCoroutineScope()
    val cache = remember(artwork, density, dark) { ReflectionResult(scope) }
    DisposableEffect(cache) { onDispose(cache::close) }
    return onGloballyPositioned { coordinates ->
        val bounds = coordinates.boundsInWindow(clipBounds = true)
        cache.updateVisible(bounds.width > 0f && bounds.height > 0f)
    }.drawWithContent { cache.draw(this) }
}

private class ReflectionResult(private val scope: CoroutineScope) {
    private var size: IntSize? = null
    private var result by mutableStateOf<Image?>(null)
    private var warmup: Job? = null
    private var job: Job? = null
    private var ready by mutableStateOf(false)
    private var attempted = false
    private var visible by mutableStateOf(false)
    private var closed = false

    fun updateVisible(value: Boolean) {
        if (visible == value || closed) return
        visible = value
        if (!value && result == null) reset(null)
    }

    fun draw(target: ContentDrawScope) = with(target) {
        val dimensions = IntSize(size.width.roundToInt(), size.height.roundToInt())
        if (closed || dimensions.width <= 0 || dimensions.height <= 0 ||
            dimensions.width.toLong() * dimensions.height > MaxReflectionPixels
        ) {
            if (this@ReflectionResult.size != null) reset(null)
            drawContent()
            return@with
        }
        if (!visible) {
            drawContent()
            return@with
        }
        val cached = result.takeIf { this@ReflectionResult.size == dimensions }
        if (cached != null) {
            // The same pixel dimensions and local origin as the live subtree.
            drawContext.canvas.nativeCanvas.drawImage(cached, 0f, 0f)
        } else {
            if (this@ReflectionResult.size != dimensions) reset(dimensions)
            drawContent()
            if (ready && !attempted && ReflectionBakeSlot.tryAcquire()) prepare(this, dimensions)
        }
    }

    private fun reset(dimensions: IntSize?) {
        warmup?.cancel()
        job?.cancel()
        result?.close()
        result = null
        size = dimensions
        ready = false
        attempted = false
        if (dimensions != null) {
            warmup = scope.launch {
                // Let the newly decoded cover present before making another
                // copy of its draw commands. Don't fill the first paint with
                // one Skia recording and synchronous drawable snapshot per tile.
                withFrameNanos {}
                withFrameNanos {}
                if (!closed && size == dimensions) ready = true
            }
        }
    }

    private fun prepare(target: ContentDrawScope, dimensions: IntSize) {
        attempted = true
        val picture = try {
            PictureRecorder().use { recorder ->
                val canvas = recorder.beginRecording(Rect.makeWH(dimensions.width.toFloat(), dimensions.height.toFloat()))
                val previous = target.drawContext.canvas
                target.drawContext.canvas = canvas.asComposeCanvas()
                try {
                    target.drawContent()
                } finally {
                    target.drawContext.canvas = previous
                }
                // Unlike a RenderNode's drawable, this freezes any nested
                // drawables before the worker touches it, without reading pixels.
                recorder.finishRecordingAsPicture()
            }
        } catch (_: Exception) {
            ReflectionBakeSlot.release()
            return // Keep the unaffected live rendering path on failure.
        }
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var rendered: Image? = null
            try {
                withContext(reflectionWorker) {
                    val info = ImageInfo(
                        ColorInfo(ColorType.RGBA_8888, ColorAlphaType.PREMUL, ColorSpace.sRGB),
                        dimensions.width,
                        dimensions.height,
                    )
                    Surface.makeRaster(info).use { surface ->
                        surface.canvas.clear(Color.TRANSPARENT)
                        surface.canvas.drawPicture(picture)
                        rendered = surface.makeImageSnapshot()
                    }
                }
                if (!closed && size == dimensions) {
                    result = rendered
                    rendered = null
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Keep the live draw; the next artwork or size may succeed.
            } finally {
                try {
                    picture.close()
                    rendered?.close()
                } finally {
                    ReflectionBakeSlot.release()
                }
            }
        }
    }

    fun close() {
        closed = true
        reset(null)
    }
}
