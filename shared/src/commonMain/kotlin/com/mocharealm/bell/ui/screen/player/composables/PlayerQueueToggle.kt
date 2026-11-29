// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.composables

import androidx.compose.animation.core.copy
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.copy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.utils.musicPlus

@Composable
internal fun PlayerQueueToggle(
    icon: String,
    label: String,
    active: Boolean,
    modifier: Modifier,
    click: () -> Unit,
) {
    Box(
        modifier
            .height(38.dp)
            .musicPlus()
            .clip(CircleShape)
            .background(Color.White.copy(alpha = if (active) .45f else .10f))
            .clickable(onClick = click)
            .semantics {
                contentDescription = label
                selected = active
            },
        contentAlignment = Alignment.Center,
    ) {
        MusicIcon(
            icon,
            Color.White.copy(alpha = if (active) 1f else .65f),
            20.dp,
            modifier =
                if (active) Modifier.graphicsLayer { blendMode = BlendMode.DstOut } else Modifier,
        )
    }
}
