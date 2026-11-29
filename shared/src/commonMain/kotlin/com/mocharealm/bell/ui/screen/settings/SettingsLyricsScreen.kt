// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import com.mocharealm.accompanist.lyrics.core.model.SyncedLyrics
import com.mocharealm.accompanist.lyrics.core.model.synced.SyncedLine
import com.mocharealm.accompanist.lyrics.ui.composable.list.rememberLyricsLazyListState
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.KaraokeLyricsView
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.LyricsAnchor
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.LyricsFade
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.settings_content
import com.mocharealm.bell.resources.settings_font_bold
import com.mocharealm.bell.resources.settings_font_heavy
import com.mocharealm.bell.resources.settings_font_medium
import com.mocharealm.bell.resources.settings_font_regular
import com.mocharealm.bell.resources.settings_font_semibold
import com.mocharealm.bell.resources.settings_lyrics_preview_after
import com.mocharealm.bell.resources.settings_lyrics_preview_before
import com.mocharealm.bell.resources.settings_lyrics_preview_original
import com.mocharealm.bell.resources.settings_lyrics_preview_pronunciation
import com.mocharealm.bell.resources.settings_lyrics_preview_translation
import com.mocharealm.bell.resources.settings_lyrics_style
import com.mocharealm.bell.resources.settings_pronunciation
import com.mocharealm.bell.resources.settings_sp_format
import com.mocharealm.bell.resources.settings_text_size
import com.mocharealm.bell.resources.settings_text_weight
import com.mocharealm.bell.resources.settings_translation
import com.mocharealm.bell.ui.composables.AmbientArtwork
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.nav.MusicPage
import com.mocharealm.bell.ui.screen.player.composables.DefaultLyricsContentSize
import com.mocharealm.bell.ui.screen.player.composables.DefaultLyricsPronunciationSize
import com.mocharealm.bell.ui.screen.player.composables.DefaultLyricsTranslationSize
import com.mocharealm.bell.ui.screen.player.composables.rememberMusicLyricsTypography
import com.mocharealm.bell.ui.utils.LocalMusicOffline
import com.mocharealm.bell.ui.utils.musicPlus
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun LyricsStyleSettings(
    currentItem: Item?,
    artworkState: MusicArtworkState,
    loadArtwork: (Item, Int, Boolean) -> String?,
    loadArtworkPixels: suspend (String) -> ByteArray,
    preferences: Map<String, String>,
    setPreference: (String, String) -> Unit,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
) {
    val title = stringResource(Res.string.settings_lyrics_style)
    val contentTitle = stringResource(Res.string.settings_content)
    val translationTitle = stringResource(Res.string.settings_translation)
    val pronunciationTitle = stringResource(Res.string.settings_pronunciation)
    val textSize = stringResource(Res.string.settings_text_size)
    val textWeight = stringResource(Res.string.settings_text_weight)
    val weights = lyricFontWeights()

    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "lyrics-style-settings") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                LyricsStylePreview(
                    currentItem,
                    artworkState,
                    loadArtwork,
                    loadArtworkPixels,
                    preferences,
                )
                LyricsTypographySection(
                    contentTitle,
                    textSize,
                    textWeight,
                    "lyrics.content",
                    DefaultLyricsContentSize,
                    "bold",
                    preferences,
                    secondary,
                    groupColor,
                    dark,
                    weights,
                    setPreference,
                )
                LyricsTypographySection(
                    translationTitle,
                    textSize,
                    textWeight,
                    "lyrics.translation",
                    DefaultLyricsTranslationSize,
                    "bold",
                    preferences,
                    secondary,
                    groupColor,
                    dark,
                    weights,
                    setPreference,
                )
                LyricsTypographySection(
                    pronunciationTitle,
                    textSize,
                    textWeight,
                    "lyrics.pronunciation",
                    DefaultLyricsPronunciationSize,
                    "semibold",
                    preferences,
                    secondary,
                    groupColor,
                    dark,
                    weights,
                    setPreference,
                )
            }
        }
    }
}

@Composable
private fun LyricsStylePreview(
    currentItem: Item?,
    artworkState: MusicArtworkState,
    loadArtwork: (Item, Int, Boolean) -> String?,
    loadArtworkPixels: suspend (String) -> ByteArray,
    preferences: Map<String, String>,
) {
    val before = stringResource(Res.string.settings_lyrics_preview_before)
    val original = stringResource(Res.string.settings_lyrics_preview_original)
    val translation = stringResource(Res.string.settings_lyrics_preview_translation)
    val pronunciation = stringResource(Res.string.settings_lyrics_preview_pronunciation)
    val after = stringResource(Res.string.settings_lyrics_preview_after)
    val dark = LocalMusicDark.current
    val previewLyrics =
        remember(before, original, translation, pronunciation, after) {
            SyncedLyrics(
                listOf(
                    SyncedLine(before, null, 0, 2_000),
                    SyncedLine(original, translation, 2_000, 5_000, pronunciation, "en"),
                    SyncedLine(after, null, 5_000, 8_000),
                )
            )
        }
    val lyricsList = rememberLyricsLazyListState()
    val typography = rememberMusicLyricsTypography(preferences)

    Box(
        Modifier.fillMaxWidth()
            .aspectRatio(1.5f)
            .shadow(12.dp, RoundedCornerShape(28.dp))
            .clip(RoundedCornerShape(28.dp))
            .background(if (dark) Color(0xFF252527) else Color(0xFF77777A)),
        contentAlignment = Alignment.Center,
    ) {
        if (currentItem != null) {
            AmbientArtwork(
                artworkState,
                currentItem,
                LocalMusicOffline.current,
                loadArtwork,
                loadArtworkPixels,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .28f)))
        KaraokeLyricsView(
            listState = lyricsList,
            lyrics = previewLyrics,
            currentPosition = { 3_000 },
            onLineClicked = {},
            onLinePressed = {},
            modifier = Modifier.fillMaxSize().musicPlus(),
            normalLineTextStyle = typography.normal,
            translationTextStyle = typography.translation,
            accompanimentLineTextStyle = typography.accompaniment,
            phoneticTextStyle = typography.phonetic,
            blendMode = BlendMode.SrcOver,
            useBlurEffect = preferences["lyrics.blurEffect"] != "false",
            anchor = LyricsAnchor.Fixed(64.dp),
            bottomFade = LyricsFade.Fraction(.5f),
        )
    }
}

@Composable
private fun LyricsTypographySection(
    title: String,
    textSize: String,
    textWeight: String,
    keyPrefix: String,
    defaultSize: Int,
    defaultWeight: String,
    preferences: Map<String, String>,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
    weights: List<Pair<String, String>>,
    setPreference: (String, String) -> Unit,
) {
    val size = preferences["$keyPrefix.size"]?.toIntOrNull()?.coerceIn(12, 48) ?: defaultSize
    val weight = preferences["$keyPrefix.weight"] ?: defaultWeight
    val selectedWeight = weights.firstOrNull { it.second == weight } ?: weights.last()
    val sizeDescription = stringResource(Res.string.settings_sp_format, size)
    SettingsSection(title, secondary) {
        SettingsGroup(groupColor) {
            SettingsListRow(
                title = textSize,
                detail = sizeDescription,
                showTopSeparator = false,
                showDisclosure = false,
                trailing = {
                    LyricsSizeStepper(
                        dark,
                        decrease = {
                            setPreference(
                                "$keyPrefix.size",
                                (size - 1).coerceAtLeast(12).toString(),
                            )
                        },
                        increase = {
                            setPreference("$keyPrefix.size", (size + 1).coerceAtMost(48).toString())
                        },
                    )
                },
            )
            SettingsListRow(
                title = textWeight,
                showTopSeparator = true,
                showDisclosure = false,
                trailing = {
                    SettingsPopupSelector(
                        selected = selectedWeight.second,
                        options = weights.associate { (label, value) -> value to label },
                    ) {
                        setPreference("$keyPrefix.weight", it)
                    }
                },
            )
        }
    }
}

@Composable
private fun LyricsSizeStepper(
    dark: Boolean,
    decrease: () -> Unit,
    increase: () -> Unit,
) {
    val control = if (dark) Color(0xFF2C2C2E) else Color(0xFFF2F2F7)
    Row(
        Modifier.clip(CircleShape).background(control).height(32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(width = 44.dp, height = 32.dp).clickable(onClick = decrease),
            contentAlignment = Alignment.Center,
        ) {
            MusicIcon("minus", if (dark) Color.White else Color.Black, 17.dp)
        }
        Spacer(
            Modifier.width(.5.dp)
                .height(20.dp)
                .background(if (dark) Color(0xFF48484A) else Color(0xFFC7C7CC))
        )
        Box(
            Modifier.size(width = 44.dp, height = 32.dp).clickable(onClick = increase),
            contentAlignment = Alignment.Center,
        ) {
            MusicIcon("plus", if (dark) Color.White else Color.Black, 17.dp)
        }
    }
}

@Composable
private fun lyricFontWeights(): List<Pair<String, String>> =
    listOf(
        stringResource(Res.string.settings_font_regular) to "regular",
        stringResource(Res.string.settings_font_medium) to "medium",
        stringResource(Res.string.settings_font_semibold) to "semibold",
        stringResource(Res.string.settings_font_bold) to "bold",
        stringResource(Res.string.settings_font_heavy) to "heavy",
    )
