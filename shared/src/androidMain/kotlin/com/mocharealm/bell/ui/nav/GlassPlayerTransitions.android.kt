// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.NativeMusicPlayerBackdrop
import io.github.neoruaa.glasmio.core.LocalGlassColors
import io.github.neoruaa.glasmio.core.defaultGlassColors
import io.github.neoruaa.glasmio.glass.GlassSurface
import io.github.neoruaa.glasmio.glass.GlassSurfaceStyle
import io.github.neoruaa.glasmio.glass.LocalBottomControlContact
import io.github.neoruaa.glasmio.glass.LocalIosToolbarActionGroup
import io.github.neoruaa.glasmio.glass.render.Backdrop

@Composable
internal actual fun MusicPlayerGlassLayer(
    modifier: Modifier,
    shape: Shape,
    halfResolution: Boolean,
) {
    val source =
        LocalMusicPlayerBackdropHost.current?.source as? NativeMusicPlayerBackdrop ?: return
    val density = LocalDensity.current
    val reduceOutput = halfResolution && !useFullResolutionPlayerGlass
    val glassDensity =
        remember(density, reduceOutput) {
            if (reduceOutput) Density(density.density * .5f, density.fontScale) else density
        }
    CompositionLocalProvider(
        LocalGlassColors provides defaultGlassColors(source.dark, MusicAccent),
        LocalBottomControlContact provides null,
        LocalIosToolbarActionGroup provides null,
        LocalDensity provides glassDensity,
    ) {
        val material: @Composable (Modifier, Backdrop) -> Unit = { placement, backdrop ->
            GlassSurface(
                modifier = placement,
                shape = shape,
                style = GlassSurfaceStyle.Navigation,
                backdrop = backdrop,
                // Keep quarter-scale source sampling while the optical pass runs at half size.
                backdropSamplingScale = when {
                    useFullResolutionPlayerGlass -> 1f
                    reduceOutput -> .5f
                    else -> null
                },
            ) {}
        }
        PlacePlayerGlass(modifier, source.backdrop, density, reduceOutput, material)
    }
}
