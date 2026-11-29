// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.visible
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.play_last
import com.mocharealm.bell.resources.play_next
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun MusicQueueNotice(signalState: StateFlow<Int>, modifier: Modifier) {
    val signal by signalState.collectAsState()
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(signal) {
        if (signal != 0) {
            visible = true
            delay(1600)
            visible = false
        }
    }
    AnimatedVisibility(
        visible,
        modifier,
        enter = fadeIn() + scaleIn(initialScale = .92f),
        exit = fadeOut(),
    ) {
        Row(
            Modifier.clip(musicShape(10.dp))
                .background(Color.White.copy(alpha = .94f))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MusicIcon(
                if (signal > 0) "text.line.first.and.arrowtriangle.forward"
                else "text.line.last.and.arrowtriangle.forward",
                Color.Black,
                17.dp,
            )
            Spacer(Modifier.width(7.dp))
            MusicText(
                stringResource(if (signal > 0) Res.string.play_next else Res.string.play_last),
                13,
                Color.Black,
                FontWeight.SemiBold,
            )
        }
    }
}
