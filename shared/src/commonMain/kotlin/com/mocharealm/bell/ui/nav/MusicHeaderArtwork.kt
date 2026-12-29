// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mocharealm.bell.ui.composables.MusicText

@Composable
internal fun MusicHeaderArtwork(avatarUrl: String?, avatarInitial: String, label: String, icon: String) {
    // The scaffold reserves a 44dp button. Let the artwork cover that slot.
    if (avatarUrl != null)
        Box(
            Modifier.size(24.dp)
                .wrapContentSize(unbounded = true)
                .requiredSize(36.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFFAAC8E4), Color(0xFF7884BE))
                    )
                ),
            contentAlignment = Alignment.Center,
        ) {
            MusicText(avatarInitial, 19, Color.White, FontWeight.SemiBold)
            AsyncImage(
                avatarUrl,
                label,
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    else BellHeaderIcon(icon)
}

@Composable
internal expect fun BellHeaderIcon(icon: String)
