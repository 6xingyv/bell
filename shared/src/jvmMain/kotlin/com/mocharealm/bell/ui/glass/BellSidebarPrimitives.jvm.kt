// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.glass

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.shapes.Capsule
import com.mocharealm.bell.ui.nav.LocalBellDefaultWindowBackdrop
import com.mocharealm.bell.ui.nav.SidebarMaterialForeground
import io.github.neoruaa.glasmio.core.GlasmioMotion
import io.github.neoruaa.glasmio.core.IosTypography
import io.github.neoruaa.glasmio.glass.GlassSurface
import io.github.neoruaa.glasmio.icons.SfIcon
import io.github.neoruaa.glasmio.icons.SfSymbol
import io.github.neoruaa.glasmio.scaffold.GlasmioScaffold
import io.github.neoruaa.glasmio.ui.GlasmioSidebarRow
import io.github.neoruaa.glasmio.ui.GlasmioSidebarToggleIcon
import io.github.neoruaa.glasmio.ui.GlasmioSidebarToolbar
import io.github.neoruaa.glasmio.ui.GlasmioToolbarDefaults
import io.github.neoruaa.glasmio.ui.LocalGlasmioSidebarPressReset

internal actual fun BellGlassColors.withSidebarForeground(foreground: SidebarMaterialForeground): BellGlassColors =
    copy(content = foreground.content, secondaryContent = foreground.secondary, accent = foreground.accent)

internal actual fun bellSidebarButtonSpring(): FiniteAnimationSpec<Float> = GlasmioMotion.spring()
internal actual val bellSidebarToolbarControlHeight: Dp get() = GlasmioToolbarDefaults.ControlHeight

@Composable
internal actual fun bellGlassBodyStyle(): TextStyle = IosTypography.body

@Composable
internal actual fun BellSidebarScaffold(
    topBar: @Composable () -> Unit,
    bottomBar: @Composable () -> Unit,
    content: @Composable (PaddingValues) -> Unit,
) {
    GlasmioScaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = Color.Transparent,
        edgeBlur = true,
        edgeBlurForegroundOnly = LocalBellDefaultWindowBackdrop.current,
        topBar = topBar,
        bottomBar = bottomBar,
        content = content,
    )
}

@Composable
internal actual fun BellSidebarToolbar(leading: @Composable RowScope.() -> Unit, trailing: @Composable RowScope.() -> Unit) {
    GlasmioSidebarToolbar(leading = leading, trailing = trailing)
}

@Composable
internal actual fun BellSidebarSurface(
    modifier: Modifier,
    onClick: (() -> Unit)?,
    morphProgress: State<Float>?,
    morphCaptureWidth: Dp,
    content: @Composable BoxScope.() -> Unit,
) {
    if (morphProgress == null) GlassSurface(modifier, shape = Capsule(), onClick = onClick, content = content)
    else GlassSurface(
        modifier = modifier,
        shape = Capsule(),
        morphProgress = morphProgress,
        morphCaptureWidth = morphCaptureWidth,
        pressResetKey = LocalGlasmioSidebarPressReset.current,
        onClick = onClick,
        content = content,
    )
}

@Composable
internal actual fun BellSidebarRow(
    title: String,
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier,
    leading: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
    leadingControl: @Composable () -> Unit,
    contentIndent: Dp,
) {
    GlasmioSidebarRow(title, selected, onClick, modifier, leading, trailing, leadingControl, contentIndent)
}

@Composable
internal actual fun BellSidebarToggleIcon() = GlasmioSidebarToggleIcon()

@Composable
internal actual fun BellSidebarDisclosure(color: Color, modifier: Modifier) {
    SfIcon("chevron.forward", null, size = 12.dp, tint = color, mirrored = true, modifier = modifier)
}

@Composable
internal actual fun BellSidebarHomeIcon(color: Color) {
    SfIcon(SfSymbol.PrivateHomeFilled, null, tint = color, size = 20.dp)
}
