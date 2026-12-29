// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.visible
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.close
import com.mocharealm.bell.ui.utils.LocalMusicPlayerPlus
import com.mocharealm.bell.ui.glass.LocalBellGlassColors
import com.mocharealm.bell.ui.glass.bellGlassColors
import com.mocharealm.bell.ui.glass.LocalBellBlurBackdrop
import com.mocharealm.bell.ui.glass.bellSheetScrollEdge
import com.mocharealm.bell.ui.glass.BellSheet
import com.mocharealm.bell.ui.glass.BellSheetToolbarButton
import com.mocharealm.bell.ui.glass.BellSheetTopBar
import com.mocharealm.bell.ui.glass.LocalBellSheetPadding
import com.mocharealm.bell.ui.glass.rememberBellSheetState
import com.mocharealm.bell.ui.glass.bellKeepMenuRecording
import org.jetbrains.compose.resources.stringResource

@Composable
fun MusicListSheet(
    title: String,
    visible: Boolean,
    dismiss: () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    val dark = LocalMusicDark.current
    val colors = bellGlassColors(dark, MusicAccent)
    val sheet = rememberBellSheetState(skipPartiallyExpanded = false)
    val list = rememberLazyListState()
    val edge = bellSheetScrollEdge(list)
    val close = stringResource(Res.string.close)
    CompositionLocalProvider(
        LocalBellGlassColors provides colors,
        LocalContentColor provides colors.content,
        LocalMusicPlayerPlus provides false,
        LocalMusicDark provides dark,
    ) {
        val backdrop = LocalBellBlurBackdrop.current
        BellSheet(
            visible = visible,
            onDismissRequest = dismiss,
            title = title,
            skipPartiallyExpanded = false,
            sheetState = sheet,
            contentWindowInsets = { WindowInsets.statusBars },
            backdrop = backdrop,
            topBarBlurProgress = edge,
            topBar = {
                BellSheetTopBar(
                    title,
                    actions = {
                        BellSheetToolbarButton(onClick = dismiss) {
                            MusicIcon("xmark", colors.content, 20.dp, description = close)
                        }
                    },
                )
            },
        ) {
            bellKeepMenuRecording(backdrop)
            val padding = LocalBellSheetPadding.current
            val keyboard = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
            // The keyboard occludes the sheet; it must not move the sheet's physical bottom
            // corners.
            // Expand once when IME opens, then constrain only the scrolling viewport.
            val keyboardVisible = keyboard > 0.dp
            LaunchedEffect(visible, keyboardVisible) {
                if (visible && keyboardVisible) sheet.expand()
            }
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f).imePadding(),
                state = list,
                contentPadding =
                    PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = padding.calculateTopPadding() + 8.dp,
                        bottom =
                            if (keyboardVisible) 24.dp
                            else padding.calculateBottomPadding() + 24.dp,
                    ),
                content = content,
            )
        }
    }
}
