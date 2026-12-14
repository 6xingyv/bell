// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal val LyricsControlSize = 38.dp
internal const val LyricsControlBackgroundAlpha = .22f
internal const val LyricsControlFillAlpha = .6f

@Composable
internal fun LyricsMenuAnchor(
    modifier: Modifier,
    icon: String,
    iconSize: Dp,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val scale by
        animateFloatAsState(
            if (pressed) .94f else 1f,
            spring(stiffness = 500f),
            label = "lyrics menu press",
        )
    val fill by
        animateFloatAsState(if (active) 1f else 0f, tween(220), label = "lyrics menu selection")
    Box(
        modifier
            .size(LyricsControlSize)
            .semantics {
                contentDescription = label
                selected = active
            }
            .clickable(
                interactionSource = interactions,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                // Restrict the glyph cutout to this control, including on Desktop.
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawBehind {
                val alpha =
                    LyricsControlBackgroundAlpha +
                        (1f - LyricsControlBackgroundAlpha) * LyricsControlFillAlpha * fill
                drawCircle(Color.White.copy(alpha = alpha))
            },
        contentAlignment = Alignment.Center,
    ) {
        MusicIcon(
            icon,
            Color.White,
            iconSize,
            modifier =
                Modifier.graphicsLayer {
                    alpha = abs(1f - 2f * fill)
                    blendMode = if (fill > .5f) BlendMode.DstOut else BlendMode.SrcOver
                },
        )
    }
}
