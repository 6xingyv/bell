// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeLine
import com.mocharealm.accompanist.lyrics.core.model.synced.SyncedLine
import com.mocharealm.accompanist.lyrics.core.utils.withPhonetics
import com.mocharealm.bell.domain.lyrics.lyricLanguageMatches
import com.mocharealm.bell.domain.lyrics.translationTracks
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LyricKind
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.hide_pronunciation
import com.mocharealm.bell.resources.hide_translation
import com.mocharealm.bell.resources.show_pronunciation
import com.mocharealm.bell.resources.show_translation
import com.mocharealm.bell.resources.translation_language
import com.mocharealm.bell.ui.composables.MusicMenuAction
import com.mocharealm.bell.ui.screen.settings.systemLanguageTag
import com.mocharealm.bell.ui.utils.isMusicPhoneticCaption
import com.mocharealm.bell.ui.utils.musicPhoneticsForDisplay
import com.mocharealm.bell.ui.utils.needsMusicPhonetics
import com.mocharealm.bell.ui.utils.rememberMusicPhoneticProvider
import com.mocharealm.bell.ui.utils.shouldShowAutomaticMusicPhonetics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

internal data class PlayerLyricsPresentation(
    val lyric: DisplayLyrics?,
    val hasPronunciation: Boolean,
    val showPronunciation: Boolean,
    val hasTranslations: Boolean,
    val languageMenu: List<MusicMenuAction>,
)

@Composable
internal fun rememberPlayerLyricsPresentation(
    state: PlayerState,
    item: Item,
    viewModel: PlayerViewModel,
    showTranslation: Boolean,
    showPronunciationPreference: Boolean,
): PlayerLyricsPresentation {
    val text_hide_pronunciation = stringResource(Res.string.hide_pronunciation)
    val text_show_pronunciation = stringResource(Res.string.show_pronunciation)
    val text_hide_translation = stringResource(Res.string.hide_translation)
    val text_show_translation = stringResource(Res.string.show_translation)

    val translationLanguagePreference =
        state.clientPreferences["lyrics.translationLanguage"] ?: "system"
    var language by
        remember(item.id, translationLanguagePreference) { mutableStateOf<String?>(null) }
    val systemLanguage = systemLanguageTag()
    val configuredLanguage = state.clientPreferences["general.language"] ?: "system"
    val deviceRegion =
        systemLanguage
            .replace('_', '-')
            .split('-')
            .drop(1)
            .firstOrNull { it.length == 2 && it.all(Char::isLetter) }
            ?.uppercase()
    val appLanguageTag =
        when (configuredLanguage) {
            "system" -> systemLanguage
            "zh" -> if (deviceRegion in setOf("HK", "MO", "TW")) "zh-$deviceRegion" else "zh-CN"
            else -> configuredLanguage
        }
    val translationLanguage =
        language
            ?: if (translationLanguagePreference == "system") systemLanguage
            else translationLanguagePreference
    val phoneticsPreference = state.clientPreferences["lyrics.phonetics"] ?: "automatic"
    val karaokeEnabled = state.clientPreferences["lyrics.karaokeWhenAvailable"] != "false"
    val mainLyricsTrack =
        state.lyrics.tracks.firstOrNull { it.type.equals("Main", ignoreCase = true) }
    val lyricsLanguageTag = mainLyricsTrack?.language
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val phoneticProvider = rememberMusicPhoneticProvider(appLanguageTag)
    // Keep foreground preparation even if the full player or its lyrics tab
    // is closed. Keep a completed result across STOP/START for the same
    // source; never display the previous song/account while preparing a new one.
    val lyric by key(
        state.artwork.sessionRevision,
        state.remote?.id,
        state.remote?.playingEntryId,
        state.lyrics,
        item.id,
        item.durationMs,
        translationLanguage,
        appLanguageTag,
        phoneticsPreference,
        karaokeEnabled,
    ) {
        produceState<DisplayLyrics?>(null, lifecycle, phoneticProvider) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                if (value != null) return@repeatOnLifecycle
                value =
                    withContext(Dispatchers.Default) {
                        val lyricsSourceText =
                            if (phoneticsPreference == "off") ""
                            else mainLyricsTrack?.lines?.joinToString(" ") { it.text }
                                ?: state.lyrics.legacy.joinToString(" ") { it.text }
                        val generatePhonetics =
                            when (phoneticsPreference) {
                                "off" -> false
                                "always" -> lyricsSourceText.needsMusicPhonetics()
                                else ->
                                    shouldShowAutomaticMusicPhonetics(
                                        appLanguageTag,
                                        lyricsLanguageTag,
                                        lyricsSourceText,
                                    )
                            }
                        val display = state.lyrics.display(item.durationMs, translationLanguage)
                        coroutineContext.ensureActive()
                        val enriched =
                            display.copy(
                                timed = display.timed.musicPhoneticsForDisplay(),
                                phonetics =
                                    display.lines.mapIndexed { index, row ->
                                        coroutineContext.ensureActive()
                                        display.phonetics.getOrNull(index)?.takeIf {
                                            row.first.needsMusicPhonetics() &&
                                                it.isMusicPhoneticCaption()
                                        }
                                    },
                            )
                        val supplied = if (karaokeEnabled) enriched else enriched.withoutKaraoke()
                        if (!generatePhonetics || supplied.hasPhonetics()) supplied
                        else
                            supplied
                                .copy(
                                    timed =
                                        display.timed
                                            .withPhonetics(phoneticProvider)
                                            .musicPhoneticsForDisplay(),
                                    phonetics =
                                        if (display.kind == LyricKind.Unsynced) {
                                            display.lines.map { row ->
                                                coroutineContext.ensureActive()
                                                if (row.first.needsMusicPhonetics())
                                                    phoneticProvider
                                                        .getPhonetic(row.first, lyricsLanguageTag)
                                                        .takeIf { it.isMusicPhoneticCaption() }
                                                else null
                                            }
                                        } else supplied.phonetics,
                                )
                                .let { if (karaokeEnabled) it else it.withoutKaraoke() }
                    }
            }
        }
    }
    val translationTracks =
        remember(state.lyrics) {
            state.lyrics.translationTracks().filter { track ->
                track.lines.any { line -> line.text.isNotBlank() }
            }
        }
    val hasPronunciation = phoneticsPreference != "off" && lyric?.hasPhonetics() == true
    val showPronunciation = showPronunciationPreference && hasPronunciation
    val hasTranslations = translationTracks.isNotEmpty()
    val selectedLanguage = language
    val selectedTranslationIndex =
        translationTracks
            .indexOfFirst { track ->
                when {
                    selectedLanguage == null ->
                        lyricLanguageMatches(track.language, translationLanguage)
                    selectedLanguage.isBlank() -> track.language.isNullOrBlank()
                    else -> lyricLanguageMatches(track.language, selectedLanguage)
                }
            }
            .takeIf { it >= 0 } ?: 0
    val languageMenu = buildList {
        if (phoneticsPreference != "off")
            add(
                MusicMenuAction(
                    if (showPronunciation) text_hide_pronunciation else text_show_pronunciation,
                    "pronunciation",
                    enabled = hasPronunciation,
                ) {
                    viewModel.setClientPreference(
                        "lyrics.showPronunciation",
                        (!showPronunciationPreference).toString(),
                    )
                }
            )
        add(
            MusicMenuAction(
                if (showTranslation && hasTranslations) text_hide_translation
                else text_show_translation,
                "translation",
                enabled = hasTranslations,
            ) {
                viewModel.setClientPreference(
                    "lyrics.showTranslation",
                    (!showTranslation).toString(),
                )
            }
        )
        if (translationTracks.size > 1)
            translationTracks.forEachIndexed { index, track ->
                add(
                    MusicMenuAction(
                        track.language?.takeIf(String::isNotBlank)
                            ?: stringResource(Res.string.translation_language, index + 1),
                        if (index == selectedTranslationIndex) "check" else "translation",
                        separatorBefore = index == 0,
                    ) {
                        language = track.language ?: ""
                        viewModel.setClientPreference("lyrics.showTranslation", "true")
                        track.language?.let {
                            viewModel.setClientPreference("lyrics.translationLanguage", it)
                        }
                    }
                )
            }
    }

    return PlayerLyricsPresentation(
        lyric = lyric,
        hasPronunciation = hasPronunciation,
        showPronunciation = showPronunciation,
        hasTranslations = hasTranslations,
        languageMenu = languageMenu,
    )
}

private fun DisplayLyrics.hasPhonetics(): Boolean =
    phonetics.any { !it.isNullOrBlank() } ||
        timed.lines.any { line ->
            when (line) {
                is KaraokeLine ->
                    line.hasPhonetics() ||
                        (line as? KaraokeLine.MainKaraokeLine)?.accompanimentLines.orEmpty().any {
                            it.hasPhonetics()
                        }
                is SyncedLine -> !line.phonetic.isNullOrBlank()
                else -> false
            }
        }

private fun KaraokeLine.hasPhonetics(): Boolean =
    !phonetic.isNullOrBlank() || syllables.any { !it.phonetic.isNullOrBlank() }
