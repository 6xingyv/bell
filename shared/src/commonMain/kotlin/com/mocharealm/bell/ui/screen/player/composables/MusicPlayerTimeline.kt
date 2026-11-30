// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.composables

import androidx.compose.animation.core.copy
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.copy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.buffering
import com.mocharealm.bell.resources.original_audio
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.composables.musicShape
import com.mocharealm.bell.ui.composables.musicTime
import com.mocharealm.bell.ui.utils.musicPlus
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun MusicPlayerTimeline(
    position: IntState,
    duration: Long,
    buffering: Boolean,
    seek: Float?,
    change: (Float) -> Unit,
    finished: () -> Unit,
    seekEnabled: Boolean,
    remoteStatus: String?,
) {
    val text_buffering = stringResource(Res.string.buffering)
    val text_original_audio = stringResource(Res.string.original_audio)

    val current = position.intValue
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp)) {
        MusicProgress(
            seek ?: (current.toFloat() / duration).coerceIn(0f, 1f),
            change,
            finished,
            indeterminate = buffering && seek == null,
            seekEnabled = seekEnabled,
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MusicText(
                musicTime(current.toLong()),
                12,
                Color.White.copy(alpha = .45f),
                FontWeight.Medium,
                Modifier.weight(1f),
                tabularNumbers = true,
            )
            Box(
                Modifier.musicPlus()
                    .clip(musicShape(5.dp))
                    .background(Color.White.copy(alpha = .1f))
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                MusicText(
                    if (buffering) text_buffering else remoteStatus ?: text_original_audio,
                    11,
                    Color.White.copy(alpha = .5f),
                    FontWeight.Medium,
                )
            }
            MusicText(
                "−${musicTime(duration-current)}",
                12,
                Color.White.copy(alpha = .45f),
                FontWeight.Medium,
                Modifier.weight(1f),
                align = androidx.compose.ui.text.style.TextAlign.End,
                tabularNumbers = true,
            )
        }
    }
}
