// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.close
import com.mocharealm.bell.resources.create
import com.mocharealm.bell.ui.utils.LocalMusicPlayerPlus
import com.mocharealm.bell.ui.glass.LocalBellGlassColors
import com.mocharealm.bell.ui.glass.bellGlassColors
import com.mocharealm.bell.ui.glass.LocalBellBlurBackdrop
import com.mocharealm.bell.ui.glass.BellSheet
import com.mocharealm.bell.ui.glass.BellSheetToolbarButton
import com.mocharealm.bell.ui.glass.BellSheetToolbarButton
import com.mocharealm.bell.ui.glass.BellSheetTopBar
import com.mocharealm.bell.ui.glass.LocalBellSheetPadding
import com.mocharealm.bell.ui.glass.rememberBellSheetState
import com.mocharealm.bell.ui.glass.bellKeepMenuRecording
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun PlaylistEditorSheet(
    title: String,
    enabled: Boolean,
    dismiss: () -> Unit,
    submit: () -> Unit,
    content: @Composable (Boolean) -> Unit,
) {
    bellKeepMenuRecording()
    val dark = LocalMusicDark.current
    val colors = bellGlassColors(dark, MusicAccent)
    val sheet = rememberBellSheetState()
    val close = stringResource(Res.string.close)
    val done = stringResource(Res.string.create)
    CompositionLocalProvider(
        LocalBellGlassColors provides colors,
        LocalMusicDark provides dark,
        LocalMusicPlayerPlus provides false,
    ) {
        BellSheet(
            onDismissRequest = dismiss,
            title = title,
            sheetState = sheet,
            backdrop = LocalBellBlurBackdrop.current,
            contentWindowInsets = { WindowInsets.statusBars },
            topBar = {
                BellSheetTopBar(
                    title,
                    navigation = {
                        BellSheetToolbarButton(onClick = dismiss) {
                            MusicIcon("xmark", colors.content, 23.dp, close)
                        }
                    },
                    actions = {
                        BellSheetToolbarButton(
                            onClick = submit,
                            enabled = enabled,
                            navigationSurfaceColor = MusicAccent,
                        ) {
                            MusicIcon("checkmark", Color.White, 23.dp, done)
                        }
                    },
                )
            },
        ) {
            val padding = LocalBellSheetPadding.current
            val keyboard = WindowInsets.ime.asPaddingValues().calculateBottomPadding() > 0.dp
            Column(
                Modifier.fillMaxWidth()
                    .weight(1f)
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        top = padding.calculateTopPadding(),
                        bottom = if (keyboard) 0.dp else padding.calculateBottomPadding(),
                    )
            ) {
                content(sheet.isLarge)
            }
        }
    }
}
