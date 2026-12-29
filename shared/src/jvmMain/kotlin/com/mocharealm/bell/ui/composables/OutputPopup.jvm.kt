// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.collapsed
import com.mocharealm.bell.resources.expanded
import com.mocharealm.bell.ui.glass.BellMenuAnchor
import io.github.neoruaa.glasmio.core.LocalGlassColors
import io.github.neoruaa.glasmio.core.defaultGlassColors
import io.github.neoruaa.glasmio.glass.LocalBlurBackdrop
import io.github.neoruaa.glasmio.ui.GlasmioCascadingMenu
import io.github.neoruaa.glasmio.ui.GlasmioCascadingMenuItem
import org.jetbrains.compose.resources.stringResource

@Composable
internal actual fun OutputPopup(
    anchor: BellMenuAnchor,
    label: String,
    groupLabel: String,
    onGroups: (() -> Unit)?,
    centerHorizontally: Boolean,
    rowHeight: Dp,
    headerHeight: Dp,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    RequireMusicMenuRecording()
    val colors = defaultGlassColors(true, MusicAccent)
    CompositionLocalProvider(LocalGlassColors provides colors) {
        GlasmioCascadingMenu(
            anchor.bounds,
            items =
                listOfNotNull(
                    onGroups?.let {
                        GlasmioCascadingMenuItem(
                            title = groupLabel,
                            separatorBefore = true,
                            icon = { MusicIcon("shareplay", Color.White, 23.dp) },
                            onClick = it,
                        )
                    }
                ),
            title = label,
            expandedDescription = stringResource(Res.string.expanded),
            collapsedDescription = stringResource(Res.string.collapsed),
            onDismiss = onDismiss,
            backdrop = LocalBlurBackdrop.current,
            menuAnchorState = anchor,
            centerHorizontally = centerHorizontally,
            itemHeight = rowHeight,
            headerContentHeight = headerHeight,
            headerContent = { _ -> content() },
        )
    }
}
