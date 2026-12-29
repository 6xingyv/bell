// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.composables

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.close
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.glass.bellKeepMenuRecording
import com.mocharealm.bell.ui.utils.LocalMusicPlayerPlus
import com.mocharealm.bell.ui.glass.LocalBellGlassColors
import com.mocharealm.bell.ui.glass.bellGlassColors
import com.mocharealm.bell.ui.glass.LocalBellBlurBackdrop
import com.mocharealm.bell.ui.glass.BellSheet
import com.mocharealm.bell.ui.glass.BellSheetToolbarButton
import com.mocharealm.bell.ui.glass.BellSheetTopBar
import com.mocharealm.bell.ui.glass.LocalBellSheetPadding
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun LyricsShareModal(
    title: String,
    visible: Boolean,
    dismiss: () -> Unit,
    header: @Composable () -> Unit,
    overlay: @Composable BoxScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (visible) bellKeepMenuRecording()
    val dark = LocalMusicDark.current
    val colors = bellGlassColors(dark, MusicAccent)
    val close = stringResource(Res.string.close)
    CompositionLocalProvider(
        LocalBellGlassColors provides colors,
        LocalContentColor provides colors.content,
        LocalMusicDark provides dark,
        LocalMusicPlayerPlus provides false,
    ) {
        BellSheet(
            title = title,
            visible = visible,
            onDismissRequest = dismiss,
            backdrop = LocalBellBlurBackdrop.current,
            windowOverlay = overlay,
            topBar = {
                BellSheetTopBar(
                    title = "",
                    navigation = header,
                    actions = {
                        BellSheetToolbarButton(onClick = dismiss) {
                            MusicIcon("xmark", colors.content, 20.dp, description = close)
                        }
                    },
                )
            },
        ) {
            Column(
                Modifier.fillMaxSize().padding(LocalBellSheetPadding.current),
                content = content,
            )
        }
    }
}
