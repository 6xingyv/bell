// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import coil3.Image

internal val HomeRecommendationReflectionBlur = 48.dp

internal fun Modifier.originalHomeRecommendationReflectionFilter(saturation: ColorFilter): Modifier =
    graphicsLayer {
        scaleY = -1f
        colorFilter = saturation
    }.blur(HomeRecommendationReflectionBlur)

@Composable
internal expect fun Modifier.homeRecommendationReflectionFilter(saturation: ColorFilter): Modifier

@Composable
internal expect fun Modifier.homeRecommendationReflectionCache(artwork: Image?): Modifier
