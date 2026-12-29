// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.more
import com.mocharealm.bell.ui.glass.BellBackdrop
import com.mocharealm.bell.ui.glass.BellMenuAnchor
import com.mocharealm.bell.ui.glass.LocalBellBlurBackdrop
import com.mocharealm.bell.ui.glass.LocalBellGlassColors
import com.mocharealm.bell.ui.glass.bellGlassColors
import com.mocharealm.bell.ui.utils.musicKnockout
import com.mocharealm.bell.ui.utils.musicPlus
import org.jetbrains.compose.resources.stringResource

@Composable
internal expect fun rememberBellMenuAnchor(): BellMenuAnchor

@Composable
internal expect fun Modifier.bellMenuAnchor(anchor: BellMenuAnchor, transferForeground: Boolean = true): Modifier

@Composable
internal expect fun MusicNativeMenu(
    actions: List<MusicMenuAction>,
    anchor: BellMenuAnchor,
    backdrop: BellBackdrop,
    title: String = stringResource(Res.string.more),
    onTriggerAlphaChanged: ((Float) -> Unit)? = null,
    dismiss: () -> Unit,
)

@Composable
fun MusicMenu(
    actions: List<MusicMenuAction> = emptyList(),
    modifier: Modifier = Modifier,
    style: MusicMenuStyle = MusicMenuStyle.Glass,
    anchorIcon: String = "ellipsis",
    anchorLabel: String = stringResource(Res.string.more),
    anchorActive: Boolean = false,
    anchorIconSize: Dp = 22.dp,
    expandedActions: (@Composable () -> List<MusicMenuAction>)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    var triggerAlpha by remember { mutableFloatStateOf(1f) }
    val updateTriggerAlpha = remember { { alpha: Float -> triggerAlpha = alpha } }
    val anchor = rememberBellMenuAnchor()
    val colors = bellGlassColors(LocalMusicDark.current, MusicAccent)
    val foreground = colors.content
    CompositionLocalProvider(
        LocalBellGlassColors provides colors,
        LocalContentColor provides foreground,
    ) {
        Box {
            Box(
                Modifier.bellMenuAnchor(
                    anchor,
                    transferForeground = style == MusicMenuStyle.Glass,
                )
            ) {
                if (style == MusicMenuStyle.Lyrics)
                    LyricsMenuAnchor(modifier, anchorIcon, anchorIconSize, anchorLabel, anchorActive) {
                        expanded = true
                    }
                else if (style == MusicMenuStyle.Glass)
                    MusicGlass(
                        modifier.size(44.dp).semantics { contentDescription = anchorLabel },
                        22.dp,
                        { expanded = true },
                    ) {
                        MusicIcon(anchorIcon, foreground, anchorIconSize)
                    }
                else
                    Box(
                        modifier
                            .then(
                                if (style == MusicMenuStyle.Player)
                                    Modifier.musicPlus { triggerAlpha }
                                else Modifier.graphicsLayer { alpha = triggerAlpha }
                            )
                            .size(if (style == MusicMenuStyle.Player) 32.dp else 44.dp)
                            .semantics {
                                contentDescription = anchorLabel
                                selected = anchorActive
                            }
                            .clip(CircleShape)
                            .background(
                                if (style == MusicMenuStyle.Player) {
                                    if (anchorActive) Color.White
                                    else Color.White.copy(alpha = .12f)
                                } else Color.Transparent
                            )
                            .clickable { expanded = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        MusicIcon(
                            anchorIcon,
                            if (style == MusicMenuStyle.Player && anchorActive) Color.Black
                            else foreground,
                            anchorIconSize,
                            modifier =
                                if (style == MusicMenuStyle.Player && anchorActive)
                                    Modifier.musicKnockout()
                                else Modifier,
                        )
                    }
            }
            // An open popup must not contribute a second measurable to the caller's Row.
            if (expanded) {
                Box(Modifier.matchParentSize()) {
                    MusicNativeMenu(
                        expandedActions?.invoke() ?: actions,
                        anchor,
                        LocalBellBlurBackdrop.current,
                        anchorLabel,
                        onTriggerAlphaChanged =
                            updateTriggerAlpha.takeIf {
                                style == MusicMenuStyle.Player || style == MusicMenuStyle.Plain
                            },
                    ) {
                        triggerAlpha = 1f
                        expanded = false
                    }
                }
            }
        }
    }
}

@Composable
fun MusicTextMenu(
    actions: List<MusicMenuAction>,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val anchor = rememberBellMenuAnchor()
    val colors = bellGlassColors(LocalMusicDark.current, MusicAccent)
    CompositionLocalProvider(
        LocalBellGlassColors provides colors,
        LocalContentColor provides colors.content,
    ) {
        Box(
            modifier.bellMenuAnchor(anchor).clickable(enabled = actions.isNotEmpty()) {
                expanded = true
            }
        ) {
            content()
        }
        if (expanded)
            MusicNativeMenu(actions, anchor, LocalBellBlurBackdrop.current) { expanded = false }
    }
}
