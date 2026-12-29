// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.home

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asAndroidColorFilter
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import coil3.Image

@Composable
internal actual fun Modifier.homeRecommendationReflectionFilter(saturation: ColorFilter): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        return originalHomeRecommendationReflectionFilter(saturation)
    }
    val radius = with(LocalDensity.current) { HomeRecommendationReflectionBlur.toPx() }
    val effect = remember(radius, saturation) { recommendationReflectionEffect(radius, saturation) }
    // Same clamped Gaussian, rectangular clip, saturation and mirror, on one
    // retained HWUI layer instead of nesting a color-filter layer around blur.
    return graphicsLayer {
        scaleY = -1f
        clip = true
        renderEffect = effect
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private fun recommendationReflectionEffect(radius: Float, saturation: ColorFilter) =
    RenderEffect.createColorFilterEffect(
        saturation.asAndroidColorFilter(),
        RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP),
    ).asComposeRenderEffect()

@Composable
internal actual fun Modifier.homeRecommendationReflectionCache(artwork: Image?): Modifier = this
