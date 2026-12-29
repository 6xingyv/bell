// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.composables

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import com.mocharealm.accompanist.lyrics.core.model.ISyncedLine
import com.mocharealm.accompanist.lyrics.core.model.SyncedLyrics
import com.mocharealm.accompanist.lyrics.ui.composable.list.LyricsLazyListState
import com.mocharealm.accompanist.lyrics.ui.composable.list.LyricsScrollChain
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.KaraokeLyricsView
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.LyricsAnchor
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.LyricsFade

@Composable
internal fun BellTimedLyrics(
    listState: LyricsLazyListState,
    lyrics: SyncedLyrics,
    currentPosition: () -> Int,
    onLineClicked: (ISyncedLine) -> Unit,
    onLinePressed: (ISyncedLine) -> Unit,
    modifier: Modifier,
    anchor: LyricsAnchor,
    bottomFade: LyricsFade,
    typography: MusicLyricsTypography,
    useBlurEffect: Boolean,
    showTranslation: Boolean = true,
    showPhonetic: Boolean = true,
    scrollChain: LyricsScrollChain = LyricsScrollChain(),
) {
    KaraokeLyricsView(
        listState = listState,
        lyrics = lyrics,
        currentPosition = currentPosition,
        onLineClicked = onLineClicked,
        onLinePressed = onLinePressed,
        modifier = modifier,
        anchor = anchor,
        bottomFade = bottomFade,
        normalLineTextStyle = typography.normal,
        accompanimentLineTextStyle = typography.accompaniment,
        translationTextStyle = typography.translation,
        phoneticTextStyle = typography.phonetic,
        blendMode = BlendMode.SrcOver,
        useBlurEffect = useBlurEffect,
        showTranslation = showTranslation,
        showPhonetic = showPhonetic,
        scrollChain = scrollChain,
    )
}
