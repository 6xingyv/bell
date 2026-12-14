// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import android.os.Build
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import com.kyant.shapes.UnevenRoundedRectangle
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.NativeMusicPlayerBackdrop
import io.github.neoruaa.glasmio.core.LocalGlassColors
import io.github.neoruaa.glasmio.core.defaultGlassColors
import io.github.neoruaa.glasmio.glass.GlassSurface
import io.github.neoruaa.glasmio.glass.GlassSurfaceStyle
import io.github.neoruaa.glasmio.glass.LocalBottomControlContact
import io.github.neoruaa.glasmio.glass.LocalIosToolbarActionGroup

@Composable
internal actual fun MusicPlayerGlassLayer(
    modifier: Modifier,
    shape: Shape,
    halfResolution: Boolean,
) {
    val source =
        LocalMusicPlayerBackdropHost.current?.source as? NativeMusicPlayerBackdrop ?: return
    val density = LocalDensity.current
    val glassDensity =
        remember(density, halfResolution) {
            if (halfResolution) Density(density.density * .5f, density.fontScale) else density
        }
    val glassModifier = if (halfResolution) modifier.halfResolutionGlassLayer() else modifier
    CompositionLocalProvider(
        LocalGlassColors provides defaultGlassColors(source.dark, MusicAccent),
        LocalBottomControlContact provides null,
        LocalIosToolbarActionGroup provides null,
        LocalDensity provides glassDensity,
    ) {
        GlassSurface(
            modifier = glassModifier,
            shape = shape,
            style = GlassSurfaceStyle.Navigation,
            backdrop = source.backdrop,
            // Large panels already capture at quarter scale. Keep that source resolution
            // while reducing the optical output and its full-resolution intermediate layers.
            backdropSamplingScale = if (halfResolution) .5f else null,
        ) {}
    }
}

private fun Modifier.halfResolutionGlassLayer(): Modifier = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val placeable = measurable.measure(Constraints.fixed((width + 1) / 2, (height + 1) / 2))
    layout(width, height) {
        placeable.placeWithLayer(0, 0) {
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = width / placeable.width.coerceAtLeast(1).toFloat()
            scaleY = height / placeable.height.coerceAtLeast(1).toFloat()
            compositingStrategy = CompositingStrategy.Offscreen
        }
    }
}

@Composable
internal actual fun playerWindowCorners(): PlayerWindowCorners {
    val view = androidx.compose.ui.platform.LocalView.current
    val density = LocalDensity.current
    fun radius(position: Int) =
        with(density) { (view.rootWindowInsets?.getRoundedCorner(position)?.radius ?: 0).toDp() }
    return PlayerWindowCorners(
        radius(android.view.RoundedCorner.POSITION_TOP_LEFT),
        radius(android.view.RoundedCorner.POSITION_TOP_RIGHT),
        radius(android.view.RoundedCorner.POSITION_BOTTOM_RIGHT),
        radius(android.view.RoundedCorner.POSITION_BOTTOM_LEFT),
    )
}

internal actual fun playerPanelShape(
    progress: Float,
    corners: PlayerWindowCorners,
    layoutDirection: LayoutDirection,
): Shape {
    fun corner(end: Dp) = 24.dp + (end - 24.dp) * progress
    val ltr = layoutDirection == LayoutDirection.Ltr
    return UnevenRoundedRectangle(
        topStart = corner(if (ltr) corners.topLeft else corners.topRight),
        topEnd = corner(if (ltr) corners.topRight else corners.topLeft),
        bottomEnd = corner(if (ltr) corners.bottomRight else corners.bottomLeft),
        bottomStart = corner(if (ltr) corners.bottomLeft else corners.bottomRight),
    )
}

// HWUI's native Outline bypasses Compose Canvas and its accelerated corner clipping.
internal actual val usePlayerCanvasClip: Boolean = Build.VERSION.SDK_INT >= 35

@OptIn(androidx.compose.animation.core.ExperimentalDeferredTransitionApi::class)
@Composable
actual fun musicSharedArtwork(key: String?): Modifier {
    if (key == null) return Modifier
    val shared = LocalMusicSharedScope.current ?: return Modifier
    val animated = LocalMusicAnimatedScope.current ?: return Modifier
    val config = remember {
        object : SharedTransitionScope.SharedContentConfig {
            override val permitTransformDuringDeferredTransition = true
        }
    }
    return with(shared) {
        Modifier.sharedElement(
            rememberSharedContentState(key, config),
            animated,
            boundsTransform = AlbumBoundsTransform,
            clipInOverlayDuringTransition = MusicArtworkOverlayClip,
            zIndexInOverlay = 2f,
        )
    }
}
