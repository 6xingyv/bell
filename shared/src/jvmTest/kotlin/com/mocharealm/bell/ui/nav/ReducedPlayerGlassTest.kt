// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.kyant.shapes.UnevenRoundedRectangle
import com.mocharealm.bell.ui.composables.NativeMusicPlayerBackdrop
import io.github.neoruaa.glasmio.glass.render.Backdrop
import io.github.neoruaa.glasmio.glass.render.backdrops.layerBackdrop
import io.github.neoruaa.glasmio.glass.render.backdrops.rememberLayerBackdrop
import io.github.neoruaa.glasmio.glass.rememberSharedGlassBackdrop
import io.github.neoruaa.glasmio.glass.trackBackdropPosition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap

class ReducedPlayerGlassTest {
    @Test fun halfTargetReplaysToAllEdgesAndSamplesInLogicalCoordinates() {
        for (scale in listOf(1f, 1.5f)) {
            val density = Density(scale)
            val frame = mutableIntStateOf(0)
            val positions = listOf(IntRect(31, 15, 404, 254), IntRect(87, 47, 368, 264))
            var half = Size.Zero
            var sourceSize = Size.Zero
            var sourceOrigin = Offset.Zero
            var sourceDensity = 0f
            val scene = ImageComposeScene(width = 462, height = 290, density = density) {
                val backdrop = remember {
                    object : Backdrop {
                        override val isCoordinatesDependent = true
                        override fun DrawScope.drawBackdrop(
                            density: Density,
                            coordinates: LayoutCoordinates?,
                            layerBlock: (GraphicsLayerScope.() -> Unit)?,
                        ) {
                            val sheet = checkNotNull(coordinates)
                            check(sheet.isAttached)
                            sourceSize = size
                            sourceOrigin = sheet.localToRoot(Offset.Zero)
                            sourceDensity = density.density
                            drawRect(Color.Red)
                            drawRect(Color.Blue, Offset(size.width * .62f, 0f), Size(size.width * .38f, size.height))
                            drawRect(Color.Green, Offset(0f, size.height * .74f), Size(size.width, size.height * .26f))
                            // A narrow yellow marker is anchored to the full sample x coordinate.
                            drawRect(Color.Yellow, Offset(size.width * .39f, 0f), Size(14f, size.height * .50f))
                        }
                    }
                }
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    PlacedPanel(positions[frame.intValue]) {
                        PlacePlayerGlass(Modifier.fillMaxSize(), backdrop, density, reduceOutput = true) { modifier, sampled ->
                            Canvas(modifier) {
                                half = size
                                with(sampled) { drawBackdrop(density, null) }
                            }
                        }
                    }
                }
            }
            try {
                for ((i, panel) in positions.withIndex()) {
                    frame.intValue = i
                    scene.readFrame(i) { bitmap ->
                        val w = panel.width
                        val h = panel.height
                        assertEquals(Size(((w + 1) / 2).toFloat(), ((h + 1) / 2).toFloat()), half)
                        assertEquals(IntSize(w, h).toSize(), sourceSize)
                        assertEquals(Offset(panel.left.toFloat(), panel.top.toFloat()), sourceOrigin)
                        assertEquals(scale, sourceDensity)
                        assertEquals(0xffff0000.toInt(), bitmap.getColor(panel.left + 8, panel.top + 15))
                        assertEquals(0xffffff00.toInt(), bitmap.getColor(panel.left + (w * .39f).toInt() + 6, panel.top + 15))
                        assertEquals(0xff0000ff.toInt(), bitmap.getColor(panel.right - 2, panel.top + 15))
                        assertEquals(0xff00ff00.toInt(), bitmap.getColor(panel.right - 2, panel.bottom - 2))
                        assertEquals(0xff000000.toInt(), bitmap.getColor(panel.right + 1, panel.bottom - 2))
                        assertEquals(0xff000000.toInt(), bitmap.getColor(panel.right - 2, panel.bottom + 1))
                    }
                }
            } finally { scene.close() }
        }
    }

    @Test fun movingPlayerMaterialKeepsSamplingAcrossResizeAndSettling() {
        val viewport = IntSize(917, 659)
        val positions = listOf(
            IntRect(31, 312, 876, 609),
            IntRect(39, 254, 860, 603),
            IntRect(45, 217, 872, 614),
            IntRect(0, 0, viewport.width, viewport.height),
            IntRect(0, 0, viewport.width, viewport.height),
        )
        val progress = listOf(0f, .42f, .52f, .85f, 1f)
        for (scale in listOf(1f, 1.5f)) {
            val density = Density(scale)
            val frame = mutableIntStateOf(0)
            val scene = ImageComposeScene(width = viewport.width, height = viewport.height, density = density) {
                val i = frame.intValue
                val position = positions[i]
                val p = progress[i]
                val source = rememberLayerBackdrop()
                val shared = rememberSharedGlassBackdrop(source, source)
                val art = rememberGraphicsLayer()
                val shape = UnevenRoundedRectangle(21.dp, 21.dp, 21.dp, 21.dp)
                val playerSource = if (useFullResolutionPlayerGlass) source else shared
                val host = remember(playerSource) {
                    MusicPlayerBackdropHost().apply { this.source = NativeMusicPlayerBackdrop(playerSource) }
                }
                Box(Modifier.fillMaxSize()) {
                    Canvas(
                        Modifier.fillMaxSize().graphicsLayer {
                            scaleX = 1f - p * .05f
                            scaleY = scaleX
                        }.layerBackdrop(source, reuseContent = true).trackBackdropPosition(source),
                    ) {
                        drawRect(if (i % 2 == 0) Color.Red else Color.Blue)
                    }
                    Canvas(Modifier.fillMaxSize().drawWithContent {
                        if (p == 1f) drawContent() else if (p > 0f) art.record { this@drawWithContent.drawContent() }
                    }) {
                        if (p == 1f) drawRect(Color.Yellow)
                        drawRect(Color.Yellow.copy(alpha = .7f),
                            Offset(size.width * .13f, size.height * .15f), Size(size.width * .16f, size.height * .66f))
                    }
                    if (p > 0f && p < 1f) {
                        PlacedPanel(position) {
                            Box(Modifier.fillMaxSize()
                                .graphicsLayer { this.shape = shape; clip = true }
                                .drawWithContent {
                                    // Prevent the underlying original from satisfying the sampled-color assertion.
                                    drawRect(Color(0xff222222))
                                    drawContent()
                                    if (art.size.width > 0) {
                                        val scale = size.width / art.size.width
                                        withTransform({ scale(scale, scale, Offset.Zero) }) { drawLayer(art) }
                                    }
                                }) {
                                CompositionLocalProvider(LocalMusicPlayerBackdropHost provides host) {
                                    MusicPlayerGlassLayer(Modifier.fillMaxSize(), shape, halfResolution = p > .45f)
                                }
                            }
                        }
                    }
                }
            }
            try {
                for ((i, pos) in positions.withIndex()) {
                    frame.intValue = i
                    scene.readFrame(i) { bitmap ->
                        for (x in listOf(pos.left + 29, pos.left + pos.width / 2, pos.right - 31)) {
                            for (y in listOf(pos.top + 44, pos.bottom - 24)) {
                                val color = bitmap.getColor(x, y)
                                val redMinusBlue = ((color ushr 16) and 255) - (color and 255)
                                assertTrue(
                                    if (i == progress.lastIndex) color == 0xffffff00.toInt()
                                    else if (i % 2 == 0) redMinusBlue > 40 else redMinusBlue < -40,
                                    "dpi=$scale stage=${progress[i]} at $x,$y color=${color.toUInt().toString(16)}",
                                )
                            }
                        }
                    }
                }
            } finally { scene.close() }
        }
    }

    @Composable
    private fun PlacedPanel(bounds: IntRect, content: @Composable () -> Unit) {
        Layout(modifier = Modifier.fillMaxSize(), content = content) { children, constraints ->
            val contentLayer = children.single().measure(Constraints.fixed(bounds.width, bounds.height))
            layout(constraints.maxWidth, constraints.maxHeight) {
                contentLayer.place(bounds.left, bounds.top)
            }
        }
    }

    private fun ImageComposeScene.readFrame(index: Int, probe: (Bitmap) -> Unit) {
        repeat(2) { render((index * 3 + it).toLong() * 16_666_667L).close() }
        render((index * 3 + 2).toLong() * 16_666_667L).use { image ->
            Bitmap().use { bitmap ->
                check(bitmap.allocN32Pixels(image.width, image.height))
                check(image.readPixels(bitmap))
                probe(bitmap)
            }
        }
    }
}
