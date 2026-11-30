// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.volume
import com.mocharealm.bell.ui.screen.player.composables.MusicProgress
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun RemoteOutputVolume(value: Float, color: Color, change: (Float) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MusicIcon("speaker", color, 14.dp)
        MusicProgress(
            value,
            change,
            {},
            Modifier.weight(1f),
            color = color,
            track = color.copy(alpha = .2f),
            label = stringResource(Res.string.volume),
            animateValueChanges = true,
        )
        MusicIcon("volume", color, 18.dp)
    }
}
