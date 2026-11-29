// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.composables

import androidx.compose.animation.core.copy
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.copy
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.utils.musicPlus

@Composable
internal fun PlayerRoundIcon(
    icon: String,
    label: String,
    click: () -> Unit,
    active: Boolean = false,
) {
    Box(
        Modifier.size(32.dp)
            .musicPlus()
            .clip(CircleShape)
            .background(Color.White.copy(alpha = if (active) .25f else .12f))
            .clickable(onClick = click)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        MusicIcon(icon, Color.White, 21.dp)
    }
}
