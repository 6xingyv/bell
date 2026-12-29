// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asSkiaColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.skiaImageFilter
import androidx.compose.ui.platform.LocalDensity
import org.jetbrains.skia.ImageFilter

private val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

@Composable
internal actual fun Modifier.homeRecommendationReflectionFilter(saturation: ColorFilter): Modifier {
    if (!windows) return originalHomeRecommendationReflectionFilter(saturation)
    val radius = with(LocalDensity.current) { HomeRecommendationReflectionBlur.toPx() }
    if (radius <= 0f) return originalHomeRecommendationReflectionFilter(saturation)

    // Skiko RenderNodes retain draw commands and replay every saveLayer. One
    // shared filter graph applies the same clamped Gaussian, then the same
    // saturation transform, without a second authored offscreen for the flip.
    val effect = remember(saturation, radius) {
        val blur = BlurEffect(radius, radius, TileMode.Clamp).skiaImageFilter
        ImageFilter.makeColorFilter(saturation.asSkiaColorFilter(), blur, null).asComposeRenderEffect()
    }
    return graphicsLayer {
        scaleY = -1f
        clip = true
        renderEffect = effect
    }
}
