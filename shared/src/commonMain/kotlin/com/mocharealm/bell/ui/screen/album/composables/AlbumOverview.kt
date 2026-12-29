// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.album.composables

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.visible
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.copy
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.close
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.glass.bellKeepMenuRecording
import com.mocharealm.bell.ui.utils.LocalMusicPlayerPlus
import com.mocharealm.bell.ui.utils.musicTextStyle
import com.mocharealm.bell.ui.glass.LocalBellGlassColors
import com.mocharealm.bell.ui.glass.bellGlassColors
import com.mocharealm.bell.ui.glass.LocalBellBlurBackdrop
import com.mocharealm.bell.ui.glass.bellSheetScrollEdge
import com.mocharealm.bell.ui.glass.BellSheet
import com.mocharealm.bell.ui.glass.BellSheetToolbarButton
import com.mocharealm.bell.ui.glass.BellSheetTopBar
import com.mocharealm.bell.ui.glass.LocalBellSheetPadding
import com.mocharealm.bell.ui.glass.withElevatedGroupBackground
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun AlbumOverviewSheet(
    title: String,
    overview: String,
    visible: Boolean,
    dismiss: () -> Unit,
) {
    val dark = LocalMusicDark.current
    val palette = bellGlassColors(dark, MusicAccent)
    val colors = palette.withElevatedGroupBackground()
    val list = rememberLazyListState()
    val edge = bellSheetScrollEdge(list)
    val text = remember(overview) { overviewAnnotatedText(overview) }
    val close = stringResource(Res.string.close)
    CompositionLocalProvider(
        LocalBellGlassColors provides colors,
        LocalContentColor provides colors.content,
        LocalMusicDark provides dark,
        LocalMusicPlayerPlus provides false,
    ) {
        val backdrop = LocalBellBlurBackdrop.current
        BellSheet(
            visible = visible,
            onDismissRequest = dismiss,
            title = title,
            backdrop = backdrop,
            topBarBlurProgress = edge,
            contentBackground = {
                Box(Modifier.fillMaxSize().background(colors.elevatedBackground))
            },
            topBar = {
                BellSheetTopBar(
                    title,
                    navigation = {
                        BellSheetToolbarButton(onClick = dismiss) {
                            MusicIcon("xmark", colors.content, 22.dp, description = close)
                        }
                    },
                )
            },
        ) {
            bellKeepMenuRecording(backdrop)
            val padding = LocalBellSheetPadding.current
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                state = list,
                contentPadding =
                    PaddingValues(
                        start = 20.dp,
                        end = 20.dp,
                        top = padding.calculateTopPadding() + 20.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ),
            ) {
                item {
                    Text(
                        text,
                        style =
                            MaterialTheme.typography.bodyLarge
                                .copy(
                                    fontSize = 17.sp,
                                    lineHeight = 24.sp,
                                    letterSpacing = (-.25).sp,
                                    color = colors.content,
                                )
                                .musicTextStyle(),
                    )
                }
            }
        }
    }
}
