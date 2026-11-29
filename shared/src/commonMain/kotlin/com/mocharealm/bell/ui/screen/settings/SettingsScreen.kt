// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mocharealm.accompanist.lyrics.core.model.SyncedLyrics
import com.mocharealm.accompanist.lyrics.core.model.synced.SyncedLine
import com.mocharealm.accompanist.lyrics.ui.composable.list.rememberLyricsLazyListState
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.KaraokeLyricsView
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.LyricsAnchor
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.LyricsFade
import com.mocharealm.bell.domain.repository.LocalStorageUsage
import com.mocharealm.bell.resources.*
import com.mocharealm.bell.ui.BellState
import com.mocharealm.bell.ui.BellStore
import com.mocharealm.bell.ui.composables.AmbientArtwork
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.LocalMusicGroupedPage
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.composables.MusicMenuAction
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.composables.MusicTextMenu
import com.mocharealm.bell.ui.composables.isVibrantPlusSupported
import com.mocharealm.bell.ui.nav.MusicPage
import com.mocharealm.bell.ui.nav.Routes
import com.mocharealm.bell.ui.screen.player.composables.DefaultLyricsContentSize
import com.mocharealm.bell.ui.screen.player.composables.DefaultLyricsPronunciationSize
import com.mocharealm.bell.ui.screen.player.composables.DefaultLyricsTranslationSize
import com.mocharealm.bell.ui.screen.player.composables.rememberMusicLyricsTypography
import com.mocharealm.bell.ui.utils.musicPlus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SettingsScreen(
    model: BellStore,
    state: BellState,
    route: String,
    navigate: (String) -> Unit,
) {
    val preferences by model.clientPreferences.collectAsState()
    val session = state.session
    val name = session?.user?.name.orEmpty()
    val server = session?.server.orEmpty()
    val serverName = session?.serverName?.takeIf(String::isNotBlank) ?: serverLabel(server)
    LaunchedEffect(route, session?.server, session?.token, session?.serverName) {
        if (session != null && session.serverName.isBlank()) model.refreshServerName()
    }
    val avatarUrl = session?.let { model.repository.avatar(it, state.userImageTag) }
    val userAvatar = stringResource(Res.string.user_avatar)
    val dark = LocalMusicDark.current
    val foreground = if (dark) Color.White else Color.Black
    val secondary = if (dark) Color(0xFF98989D) else Color(0xFF8E8E93)
    val groupColor = if (dark) Color(0xFF1C1C1E) else Color.White
    val navigateTo: (String) -> Unit = navigate
    val localePickerRoute = Routes.settingsLocalePickerRoute(route)
    val displayLocaleTag = preferences["general.language"] ?: "system"

    SettingsAppearance(dark) {
        CompositionLocalProvider(
            LocalMusicGroupedPage provides true,
            LocalSettingsNavigation provides SettingsNavigationContext(route, navigateTo),
        ) {
            when {
                Routes.settingsPreferenceKey(route) == "lyrics.style" ->
                    LyricsStyleSettings(
                        model,
                        state,
                        preferences,
                        model::setClientPreference,
                        secondary,
                        groupColor,
                        dark,
                    )
                Routes.settingsPreferenceKey(route) in
                    setOf("general.language", "lyrics.translationLanguage") ->
                    LocalePickerSettings(
                        parentRoute = Routes.settingsPreferenceParent(route).orEmpty(),
                        preferenceKey = Routes.settingsPreferenceKey(route).orEmpty(),
                        languageCode = null,
                        scriptCode = null,
                        value =
                            preferences[Routes.settingsPreferenceKey(route).orEmpty()] ?: "system",
                        displayLocaleTag = displayLocaleTag,
                        groupColor = groupColor,
                        dark = dark,
                        setPreference = model::setClientPreference,
                        navigate = navigateTo,
                    )
                localePickerRoute != null ->
                    LocalePickerSettings(
                        parentRoute = localePickerRoute.parent,
                        preferenceKey = localePickerRoute.preferenceKey,
                        languageCode = localePickerRoute.language,
                        scriptCode = localePickerRoute.script,
                        value = preferences[localePickerRoute.preferenceKey] ?: "system",
                        displayLocaleTag = displayLocaleTag,
                        groupColor = groupColor,
                        dark = dark,
                        setPreference = model::setClientPreference,
                        navigate = navigateTo,
                    )
                Routes.settingsPreferenceKey(route) != null ->
                    SettingsPreferenceSettings(
                        preferenceKey = Routes.settingsPreferenceKey(route).orEmpty(),
                        parentRoute = Routes.settingsPreferenceParent(route).orEmpty(),
                        preferences = preferences,
                        fallbackValue =
                            if (
                                Routes.settingsPreferenceKey(route) == "audio.transitions" &&
                                    state.autoMix
                            ) {
                                "crossfade"
                            } else {
                                null
                            },
                        foreground = foreground,
                        secondary = secondary,
                        setPreference = model::setClientPreference,
                        navigate = navigateTo,
                    )
                Routes.settingsInfoId(route) != null ->
                    SettingsInfoSettings(
                        id = Routes.settingsInfoId(route).orEmpty(),
                        serverName = serverName,
                        server = server,
                    )
                else ->
                    when (route) {
                        Routes.Settings ->
                            SettingsRoot(
                                name,
                                serverName,
                                avatarUrl,
                                userAvatar,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                                navigateTo,
                            )
                        Routes.SettingsAccount ->
                            AccountSettings(
                                model,
                                state,
                                name,
                                serverName,
                                server,
                                avatarUrl,
                                userAvatar,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                                navigateTo,
                            )
                        Routes.SettingsPersonalInformation ->
                            PersonalInformationSettings(
                                name,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                                navigateTo,
                            )
                        Routes.SettingsAudio ->
                            AudioSettings(
                                state,
                                preferences,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                                navigateTo,
                            )
                        Routes.SettingsData ->
                            DataSettings(
                                model,
                                state,
                                preferences,
                                model::setClientPreference,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                            )
                        Routes.SettingsGeneral ->
                            GeneralSettings(
                                preferences,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                            )
                        Routes.SettingsNowPlaying ->
                            NowPlayingSettings(
                                preferences,
                                model::setClientPreference,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                            )
                        Routes.SettingsSoundCheck ->
                            SoundCheckSettings(
                                preferences,
                                model::setClientPreference,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                            )
                        Routes.SettingsAbout ->
                            AboutSettings(
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                                preferences["general.language"] ?: "system",
                            )
                        else ->
                            SettingsRoot(
                                name,
                                serverName,
                                avatarUrl,
                                userAvatar,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                                navigateTo,
                            )
                    }
            }
        }
    }
}

@Composable
internal fun settingsRouteTitle(
    route: String,
    displayLocaleTag: String = "system",
): String? {
    settingsLocalePickerTitle(route, displayLocaleTag)?.let {
        return it
    }
    Routes.settingsPreferenceKey(route)?.let { key ->
        when (key) {
            "lyrics.style" -> return stringResource(Res.string.settings_lyrics_style)
            "general.language" -> return stringResource(Res.string.settings_language)
            "lyrics.translationLanguage" ->
                return stringResource(Res.string.settings_translation_language)
        }
        return settingsPreferenceDefinition(key)?.title
    }
    Routes.settingsInfoId(route)?.let { id ->
        return settingsInfoTitle(id)
    }
    return null
}

internal fun settingsLocalePickerTitle(route: String, displayLocaleTag: String): String? {
    val picker = Routes.settingsLocalePickerRoute(route) ?: return null
    val language =
        availableLocaleLanguages(displayLocaleTag).firstOrNull {
            it.code.equals(picker.language, ignoreCase = true)
        } ?: return null
    return if (picker.script == null) language.name.localized
    else
        language.scripts
            .firstOrNull { it.code.equals(picker.script, ignoreCase = true) }
            ?.name
            ?.localized ?: language.name.localized
}

private data class SettingsPreferenceDefinition(
    val title: String,
    val defaultValue: String,
    val options: List<Pair<String, String>>,
)

@Composable
private fun settingsPreferenceDefinition(key: String): SettingsPreferenceDefinition? {
    val off = stringResource(Res.string.settings_off)
    val high = stringResource(Res.string.settings_high_quality)
    val original = stringResource(Res.string.settings_original_quality)
    val home = stringResource(Res.string.home)
    val library = stringResource(Res.string.library)
    val system = stringResource(Res.string.settings_system)
    val light = stringResource(Res.string.settings_light)
    val dark = stringResource(Res.string.settings_dark)
    val automatic = stringResource(Res.string.settings_automatic)
    val always = stringResource(Res.string.settings_always)
    val wifiOnly = stringResource(Res.string.settings_wifi_only)
    val cache = listOf("256 MB", "512 MB", "1 GB", "2 GB")
    return when (key) {
        "audio.transitions" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_song_transitions),
                "off",
                listOf(off to "off", stringResource(Res.string.settings_crossfade) to "crossfade"),
            )
        "data.cellularQuality" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_cellular_streaming),
                "high",
                listOf(high to "high", original to "original"),
            )
        "data.wifiQuality" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_wifi_streaming),
                "original",
                listOf(high to "high", original to "original"),
            )
        "data.downloadQuality" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_downloads),
                "original",
                listOf(high to "high", original to "original"),
            )
        "data.artworkCache" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_artworks),
                "1 GB",
                cache.map { it to it },
            )
        "data.streamingCache" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_streaming_music),
                "3 GB",
                listOf("512 MB", "1 GB", "2 GB", "3 GB", "5 GB").map { it to it },
            )
        "general.firstScreen" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_first_screen),
                "library",
                listOf(library to "library", home to "home"),
            )
        "general.theme" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_theme),
                "system",
                listOf(system to "system", light to "light", dark to "dark"),
            )
        "general.language" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_language),
                "system",
                emptyList(),
            )
        "general.animatedArtWifi" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_animated_art),
                "true",
                listOf(wifiOnly to "true", always to "false"),
            )
        "player.plusEffect" ->
            if (!isVibrantPlusSupported()) null
            else
                SettingsPreferenceDefinition(
                    stringResource(Res.string.settings_plus_effect),
                    "plus",
                    listOf(
                        stringResource(Res.string.settings_plus) to "plus",
                        stringResource(Res.string.settings_vibrant) to "vibrant",
                    ),
                )
        "lyrics.translationLanguage" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_translation_language),
                "system",
                emptyList(),
            )
        "lyrics.phonetics" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_phonetics_preference),
                "automatic",
                listOf(automatic to "automatic", off to "off", always to "always"),
            )
        else -> null
    }
}

@Composable
private fun SettingsPreferenceSettings(
    preferenceKey: String,
    parentRoute: String,
    preferences: Map<String, String>,
    fallbackValue: String?,
    foreground: Color,
    secondary: Color,
    setPreference: (String, String) -> Unit,
    navigate: (String) -> Unit,
) {
    val definition = settingsPreferenceDefinition(preferenceKey) ?: return
    val selected = preferences[preferenceKey] ?: fallbackValue ?: definition.defaultValue
    MusicPage(
        definition.title,
        largeTitle = false,
        horizontalInset = 20.dp,
        alwaysShowTopBarTitle = true,
    ) {
        item(key = "settings-preference-$preferenceKey") {
            SettingsGroup(if (LocalMusicDark.current) Color(0xFF1C1C1E) else Color.White) {
                definition.options.forEach { (label, value) ->
                    SettingsSelectionRow(
                        title = label,
                        selected = value == selected,
                        showTopSeparator = value != definition.options.firstOrNull()?.second,
                    ) {
                        setPreference(preferenceKey, value)
                        navigate(parentRoute)
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalePickerSettings(
    parentRoute: String,
    preferenceKey: String,
    languageCode: String?,
    scriptCode: String?,
    value: String,
    displayLocaleTag: String,
    groupColor: Color,
    dark: Boolean,
    setPreference: (String, String) -> Unit,
    navigate: (String) -> Unit,
) {
    val isBellLanguage = preferenceKey == "general.language"
    val languages = rememberAvailableLocaleLanguages(displayLocaleTag)
    val language = languages.firstOrNull { it.code.equals(languageCode, ignoreCase = true) }
    val script = language?.scripts?.firstOrNull { it.code.equals(scriptCode, ignoreCase = true) }
    val title =
        when {
            languageCode == null && isBellLanguage -> stringResource(Res.string.settings_language)
            languageCode == null -> stringResource(Res.string.settings_translation_language)
            scriptCode == null -> language?.name?.localized.orEmpty()
            else -> script?.name?.localized.orEmpty()
        }
    val system = stringResource(Res.string.settings_system)

    fun selectLocale(localeTag: String) {
        setPreference(preferenceKey, localeTag)
        navigate(parentRoute)
    }

    fun selectScript(selectedLanguage: Language, selectedScript: Script) {
        when (selectedScript.regions.size) {
            0 -> Unit
            1 -> selectLocale(selectedScript.regions.single().locale)
            else ->
                navigate(
                    Routes.settingsLocalePicker(
                        parentRoute,
                        preferenceKey,
                        selectedLanguage.code,
                        selectedScript.code,
                    )
                )
        }
    }

    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        if (languageCode == null) {
            item(key = "locale-picker-system-$preferenceKey") {
                SettingsGroup(groupColor) {
                    SettingsSelectionRow(
                        title = system,
                        selected = value == "system",
                        showTopSeparator = false,
                    ) {
                        selectLocale("system")
                    }
                }
            }
            item(key = "locale-picker-group-spacing-$preferenceKey") {
                Spacer(Modifier.height(24.dp))
            }
            item(key = "locale-picker-languages-$preferenceKey") {
                SettingsGroup(groupColor) {
                    languages.forEachIndexed { index, item ->
                        SettingsSelectionRow(
                            title = item.name.native,
                            subtitle = item.name.localized.takeUnless { it == item.name.native },
                            selected = localeLanguage(value) == item.code,
                            showTopSeparator = index > 0,
                            showDisclosure =
                                item.scripts.size > 1 ||
                                    (item.scripts.singleOrNull()?.regions?.size ?: 0) > 1,
                        ) {
                            when (item.scripts.size) {
                                0 -> Unit
                                1 -> selectScript(item, item.scripts.single())
                                else ->
                                    navigate(
                                        Routes.settingsLocalePicker(
                                            parentRoute,
                                            preferenceKey,
                                            item.code,
                                        )
                                    )
                            }
                        }
                    }
                }
            }
        } else if (scriptCode == null && language != null) {
            item(key = "locale-picker-scripts-$preferenceKey-$languageCode") {
                SettingsGroup(groupColor) {
                    language.scripts.forEachIndexed { index, item ->
                        SettingsSelectionRow(
                            title = item.name.native,
                            subtitle = item.name.localized.takeUnless { it == item.name.native },
                            selected =
                                item.regions.any { localeMatchesSelection(value, it.locale) },
                            showTopSeparator = index > 0,
                            showDisclosure = item.regions.size > 1,
                        ) {
                            selectScript(language, item)
                        }
                    }
                }
            }
        } else if (script != null) {
            item(key = "locale-picker-regions-$preferenceKey-$languageCode-$scriptCode") {
                SettingsGroup(groupColor) {
                    script.regions.forEachIndexed { index, item ->
                        SettingsSelectionRow(
                            title = item.name.native,
                            subtitle = item.name.localized.takeUnless { it == item.name.native },
                            selected = localeMatchesSelection(value, item.locale),
                            showTopSeparator = index > 0,
                        ) {
                            selectLocale(item.locale)
                        }
                    }
                }
            }
        }
    }
}

private data class LocaleTagParts(
    val language: String,
    val script: String?,
    val region: String?,
)

private fun localeLanguage(localeTag: String): String? =
    localeTag.takeUnless { it == "system" }?.let(::localeTagParts)?.language

private fun localeMatchesSelection(selectedTag: String, candidateTag: String): Boolean {
    if (selectedTag == "system") return false
    val selected = localeTagParts(selectedTag)
    val candidate = localeTagParts(candidateTag)
    if (selected.language != candidate.language) return false
    if (selected.script != null && selected.script != candidate.script) return false
    if (selected.region != null && selected.region != candidate.region) return false
    return selected.script != null || selected.region != null
}

private fun localeTagParts(tag: String): LocaleTagParts {
    val parts = tag.replace('_', '-').split('-')
    val language = parts.firstOrNull().orEmpty().lowercase()
    val script = parts.drop(1).firstOrNull { it.length == 4 && it.all(Char::isLetter) }
    val region =
        parts.drop(1).firstOrNull {
            (it.length == 2 && it.all(Char::isLetter)) || (it.length == 3 && it.all(Char::isDigit))
        }
    return LocaleTagParts(language, script?.replaceFirstChar(Char::uppercase), region?.uppercase())
}

@Composable
private fun LyricsStyleSettings(
    model: BellStore,
    state: BellState,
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
                LyricsStylePreview(model, state, preferences)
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
    model: BellStore,
    state: BellState,
    preferences: Map<String, String>,
) {
    val before = stringResource(Res.string.settings_lyrics_preview_before)
    val original = stringResource(Res.string.settings_lyrics_preview_original)
    val translation = stringResource(Res.string.settings_lyrics_preview_translation)
    val pronunciation = stringResource(Res.string.settings_lyrics_preview_pronunciation)
    val after = stringResource(Res.string.settings_lyrics_preview_after)
    val currentItem = state.current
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
                model,
                state,
                currentItem,
                player = true,
                audioReactive = false,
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
            MusicTextMenu(
                actions =
                    weights.map { (label, value) ->
                        MusicMenuAction(
                            title = label,
                            icon = "",
                            selected = value == selectedWeight.second,
                        ) {
                            setPreference("$keyPrefix.weight", value)
                        }
                    },
                modifier = Modifier.fillMaxWidth(),
            ) {
                SettingsListRow(
                    title = textWeight,
                    detail = selectedWeight.first,
                    showTopSeparator = true,
                    showDisclosure = false,
                    trailing = { MusicIcon("chevron.up.chevron.down", secondary, 17.dp) },
                )
            }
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

@Composable
private fun settingsInfoTitle(id: String): String =
    when (id) {
        "quick-connect" -> stringResource(Res.string.settings_quick_connect)
        "devices" -> stringResource(Res.string.settings_devices)
        "change-avatar" -> stringResource(Res.string.settings_change_avatar)
        "change-password" -> stringResource(Res.string.settings_change_password)
        "server-name" -> stringResource(Res.string.settings_server)
        "server-address" -> stringResource(Res.string.settings_addresses)
        "equalizer" -> stringResource(Res.string.settings_equalizer)
        "decoder" -> stringResource(Res.string.settings_decoder)
        "spatial-audio" -> stringResource(Res.string.settings_spatial_audio)
        "output" -> stringResource(Res.string.settings_output)
        else -> ""
    }

@Composable
private fun SettingsInfoSettings(
    id: String,
    serverName: String,
    server: String,
) {
    val title = settingsInfoTitle(id)
    val description =
        when (id) {
            "quick-connect" -> stringResource(Res.string.settings_quick_connect_hint)
            "devices" -> stringResource(Res.string.settings_devices_hint)
            "change-avatar" -> stringResource(Res.string.settings_change_avatar_hint)
            "change-password" -> stringResource(Res.string.settings_password_server_hint)
            "server-name" -> serverName
            "server-address" -> server
            "equalizer" -> stringResource(Res.string.settings_off)
            "decoder" -> stringResource(Res.string.settings_ffmpeg)
            "spatial-audio" -> stringResource(Res.string.settings_on)
            "output" -> stringResource(Res.string.settings_oboe)
            else -> ""
        }
    MusicPage(
        title,
        largeTitle = false,
        horizontalInset = 20.dp,
        alwaysShowTopBarTitle = true,
    ) {
        item(key = "settings-info-$id") {
            SettingsGroup(if (LocalMusicDark.current) Color(0xFF1C1C1E) else Color.White) {
                Box(Modifier.fillMaxWidth().padding(16.dp)) {
                    MusicText(
                        description,
                        17,
                        if (LocalMusicDark.current) Color.White else Color.Black,
                        lines = 6,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsRoot(
    name: String,
    server: String,
    avatarUrl: String?,
    avatarDescription: String,
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
    navigate: (String) -> Unit,
) {
    val title = stringResource(Res.string.settings)
    val audio = stringResource(Res.string.settings_audio)
    val data = stringResource(Res.string.settings_data)
    val general = stringResource(Res.string.settings_general)
    val nowPlaying = stringResource(Res.string.settings_now_playing)
    val about = stringResource(Res.string.about_bell)

    MusicPage(title, largeTitle = true, horizontalInset = 20.dp) {
        item(key = "settings-root-content") {
            Column(verticalArrangement = Arrangement.spacedBy(28.dp)) {
                SettingsProfileCard(
                    name,
                    server,
                    avatarUrl,
                    avatarDescription,
                    groupColor,
                    foreground,
                    secondary,
                    onClick = { navigate(Routes.SettingsAccount) },
                )
                SettingsGroup(groupColor) {
                    SettingsNavigationRow(
                        audio,
                        "speaker.wave.2.fill",
                        Color(0xFFFF2D55),
                        foreground,
                        secondary,
                        showTopSeparator = false,
                    ) {
                        navigate(Routes.SettingsAudio)
                    }
                    SettingsDivider(dark)
                    SettingsNavigationRow(
                        data,
                        "externaldrive.fill",
                        Color(0xFF007AFF),
                        foreground,
                        secondary,
                    ) {
                        navigate(Routes.SettingsData)
                    }
                }
                SettingsGroup(groupColor) {
                    SettingsNavigationRow(
                        general,
                        "gearshape.fill",
                        Color(0xFF8E8E93),
                        foreground,
                        secondary,
                        showTopSeparator = false,
                    ) {
                        navigate(Routes.SettingsGeneral)
                    }
                    SettingsDivider(dark)
                    SettingsNavigationRow(
                        nowPlaying,
                        "music.note.list",
                        Color(0xFF00B8D4),
                        foreground,
                        secondary,
                    ) {
                        navigate(Routes.SettingsNowPlaying)
                    }
                }
                SettingsGroup(groupColor) {
                    SettingsNavigationRow(
                        about,
                        "info.circle.fill",
                        Color(0xFF34C759),
                        foreground,
                        secondary,
                        showTopSeparator = false,
                    ) {
                        navigate(Routes.SettingsAbout)
                    }
                }
            }
        }
        item(key = "settings-root-bottom-space") { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun AccountSettings(
    model: BellStore,
    state: BellState,
    name: String,
    serverName: String,
    server: String,
    avatarUrl: String?,
    avatarDescription: String,
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
    navigate: (String) -> Unit,
) {
    val title = stringResource(Res.string.account)
    val personalInformation = stringResource(Res.string.settings_personal_information)
    val quickConnect = stringResource(Res.string.settings_quick_connect)
    val devices = stringResource(Res.string.settings_devices)
    val serverTitle = stringResource(Res.string.settings_server)
    val addresses = stringResource(Res.string.settings_addresses)
    val signOut = stringResource(Res.string.sign_out)
    val signOutTitle = stringResource(Res.string.settings_account_sign_out_title)
    val cancel = stringResource(Res.string.cancel)
    var confirmSignOut by remember { mutableStateOf(false) }

    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "account-content") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SettingsAvatar(name, avatarUrl, avatarDescription, 128.dp)
                    Spacer(Modifier.height(10.dp))
                    MusicText(name, 34, foreground, FontWeight.Bold)
                    MusicText(serverName, 16, secondary, lines = 1)
                }
                SettingsGroup(groupColor) {
                    SettingsNavigationRow(
                        personalInformation,
                        "person.crop.circle",
                        Color(0xFF8E8E93),
                        foreground,
                        secondary,
                        showTopSeparator = false,
                    ) {
                        navigate(Routes.SettingsPersonalInformation)
                    }
                    SettingsDivider(dark)
                    SettingsNavigationRow(
                        quickConnect,
                        "qrcode",
                        Color(0xFF007AFF),
                        foreground,
                        secondary,
                    ) {
                        navigate(Routes.settingsInfo(Routes.SettingsAccount, "quick-connect"))
                    }
                    SettingsDivider(dark)
                    SettingsNavigationRow(
                        devices,
                        "laptopcomputer.and.iphone",
                        Color(0xFF8E8E93),
                        foreground,
                        secondary,
                    ) {
                        navigate(Routes.settingsInfo(Routes.SettingsAccount, "devices"))
                    }
                }
                SettingsGroup(groupColor) {
                    SettingsValueRow(
                        serverTitle,
                        serverName,
                        foreground,
                        secondary,
                        disclosure = true,
                        showTopSeparator = false,
                        onClick = {
                            navigate(Routes.settingsInfo(Routes.SettingsAccount, "server-name"))
                        },
                    )
                    SettingsDivider(dark)
                    SettingsValueRow(
                        addresses,
                        server,
                        foreground,
                        secondary,
                        multiline = true,
                        disclosure = true,
                        onClick = {
                            navigate(Routes.settingsInfo(Routes.SettingsAccount, "server-address"))
                        },
                    )
                }
                SettingsGroup(groupColor) {
                    SettingsActionRow(
                        signOut,
                        if (dark) Color(0xFFFF4245) else Color(0xFFFF383C),
                        showTopSeparator = false,
                    ) {
                        confirmSignOut = true
                    }
                }
            }
        }
    }

    SettingsAlertDialog(
        onDismissRequest = { confirmSignOut = false },
        title = signOutTitle,
        visible = confirmSignOut,
        buttons =
            listOf(
                SettingsAlertAction(
                    cancel,
                    { confirmSignOut = false },
                    SettingsAlertActionRole.Cancel,
                ),
                SettingsAlertAction(
                    signOut,
                    {
                        confirmSignOut = false
                        model.accept(com.mocharealm.bell.ui.BellIntent.Logout)
                    },
                    SettingsAlertActionRole.Destructive,
                ),
            ),
    )
}

@Composable
private fun PersonalInformationSettings(
    name: String,
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
    navigate: (String) -> Unit,
) {
    val title = stringResource(Res.string.settings_personal_information)
    val nameLabel = stringResource(Res.string.name)
    val changeAvatar = stringResource(Res.string.settings_change_avatar)
    val changePassword = stringResource(Res.string.settings_change_password)

    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "personal-information-content") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                SettingsGroup(groupColor) {
                    SettingsValueRow(
                        nameLabel,
                        name,
                        foreground,
                        secondary,
                        showTopSeparator = false,
                    )
                    SettingsDivider(dark)
                    SettingsTextActionRow(
                        changeAvatar,
                        Color(0xFF007AFF),
                    ) {
                        navigate(
                            Routes.settingsInfo(
                                Routes.SettingsPersonalInformation,
                                "change-avatar",
                            )
                        )
                    }
                }
                SettingsGroup(groupColor) {
                    SettingsTextActionRow(
                        changePassword,
                        Color(0xFF007AFF),
                        showTopSeparator = false,
                    ) {
                        navigate(
                            Routes.settingsInfo(
                                Routes.SettingsPersonalInformation,
                                "change-password",
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioSettings(
    state: BellState,
    preferences: Map<String, String>,
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
    navigate: (String) -> Unit,
) {
    val title = stringResource(Res.string.settings_audio)
    val equalizer = stringResource(Res.string.settings_equalizer)
    val soundCheck = stringResource(Res.string.sound_check)
    val transitions = stringResource(Res.string.settings_song_transitions)
    val engine = stringResource(Res.string.settings_audio_engine)
    val off = stringResource(Res.string.settings_off)
    val crossfade = stringResource(Res.string.settings_crossfade)
    val decoder = stringResource(Res.string.settings_decoder)
    val spatial = stringResource(Res.string.settings_spatial_audio)
    val output = stringResource(Res.string.settings_output)
    val on = stringResource(Res.string.settings_on)

    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "audio-settings-content") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                SettingsGroup(groupColor) {
                    SettingsValueRow(
                        equalizer,
                        off,
                        foreground,
                        secondary,
                        disclosure = true,
                        showTopSeparator = false,
                        onClick = {
                            navigate(Routes.settingsInfo(Routes.SettingsAudio, "equalizer"))
                        },
                    )
                    SettingsDivider(dark)
                    SettingsNavigationRow(
                        soundCheck,
                        null,
                        foreground,
                        foreground,
                        secondary,
                        value =
                            if (preferences["audio.soundCheck"] == "false") off
                            else stringResource(Res.string.settings_automatic),
                    ) {
                        navigate(Routes.SettingsSoundCheck)
                    }
                    SettingsDivider(dark)
                    SettingsChoiceRow(
                        title = transitions,
                        value =
                            preferences["audio.transitions"]
                                ?: if (state.autoMix) "crossfade" else "off",
                        options =
                            listOf(
                                off to "off",
                                crossfade to "crossfade",
                            ),
                        foreground = foreground,
                        secondary = secondary,
                        preferenceKey = "audio.transitions",
                    )
                }
                SettingsSection(engine, secondary) {
                    SettingsGroup(groupColor) {
                        SettingsValueRow(
                            decoder,
                            stringResource(Res.string.settings_ffmpeg),
                            foreground,
                            secondary,
                            disclosure = true,
                            showTopSeparator = false,
                            onClick = {
                                navigate(Routes.settingsInfo(Routes.SettingsAudio, "decoder"))
                            },
                        )
                        SettingsDivider(dark)
                        SettingsValueRow(
                            spatial,
                            on,
                            foreground,
                            secondary,
                            disclosure = true,
                            onClick = {
                                navigate(Routes.settingsInfo(Routes.SettingsAudio, "spatial-audio"))
                            },
                        )
                        SettingsDivider(dark)
                        SettingsValueRow(
                            output,
                            stringResource(Res.string.settings_oboe),
                            foreground,
                            secondary,
                            disclosure = true,
                            onClick = {
                                navigate(Routes.settingsInfo(Routes.SettingsAudio, "output"))
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DataSettings(
    model: BellStore,
    state: BellState,
    preferences: Map<String, String>,
    setPreference: (String, String) -> Unit,
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
) {
    val title = stringResource(Res.string.settings_data)
    val bell = stringResource(Res.string.app_name)
    val used = stringResource(Res.string.settings_used)
    val downloadedMusic = stringResource(Res.string.settings_downloaded_music)
    val cachedStreaming = stringResource(Res.string.settings_cached_streaming)
    val cachedArtwork = stringResource(Res.string.settings_cached_artwork)
    val other = stringResource(Res.string.settings_other)
    val audioQuality = stringResource(Res.string.settings_audio_quality)
    val cellular = stringResource(Res.string.settings_cellular_streaming)
    val wifi = stringResource(Res.string.settings_wifi_streaming)
    val downloads = stringResource(Res.string.settings_downloads)
    val highQuality = stringResource(Res.string.settings_high_quality)
    val original = stringResource(Res.string.settings_original_quality)
    val cacheLimit = stringResource(Res.string.settings_cache_limit)
    val artworks = stringResource(Res.string.settings_artworks)
    val streaming = stringResource(Res.string.settings_streaming_music)
    val cellularDownloading = stringResource(Res.string.settings_cellular_downloading)
    val downloadPins = stringResource(Res.string.settings_download_pins)
    val optimize = stringResource(Res.string.settings_optimize_storage)
    val optimizeHelp = stringResource(Res.string.settings_optimize_storage_help)
    val cacheHelp = stringResource(Res.string.settings_cache_limit_help)
    val usage by
        produceState(LocalStorageUsage(), state.session, state.mediaRevision) {
            val session = state.session ?: return@produceState
            value = withContext(Dispatchers.IO) { model.media.storageUsage(session) }
        }
    val totalBytes =
        usage.downloadedBytes +
            usage.streamingCacheBytes +
            usage.artworkCacheBytes +
            usage.otherBytes

    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "data-settings-content") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                SettingsGroup(groupColor) {
                    StorageUsageCard(
                        bell = bell,
                        total = "${formatStorageBytes(totalBytes, decimalPlaces = 2)} $used",
                        usage = usage,
                        downloadedMusic = downloadedMusic,
                        cachedStreaming = cachedStreaming,
                        cachedArtwork = cachedArtwork,
                        other = other,
                    )
                }
                SettingsSection(audioQuality, secondary) {
                    SettingsGroup(groupColor) {
                        SettingsChoiceRow(
                            title = cellular,
                            value = preferences["data.cellularQuality"] ?: "high",
                            options = listOf(highQuality to "high", original to "original"),
                            foreground = foreground,
                            secondary = secondary,
                            preferenceKey = "data.cellularQuality",
                            showTopSeparator = false,
                        )
                        SettingsDivider(dark)
                        SettingsChoiceRow(
                            title = wifi,
                            value = preferences["data.wifiQuality"] ?: "original",
                            options = listOf(highQuality to "high", original to "original"),
                            foreground = foreground,
                            secondary = secondary,
                            preferenceKey = "data.wifiQuality",
                        )
                        SettingsDivider(dark)
                        SettingsChoiceRow(
                            title = downloads,
                            value = preferences["data.downloadQuality"] ?: "original",
                            options = listOf(highQuality to "high", original to "original"),
                            foreground = foreground,
                            secondary = secondary,
                            preferenceKey = "data.downloadQuality",
                        )
                    }
                }
                SettingsSection(cacheLimit, secondary) {
                    SettingsGroup(groupColor) {
                        SettingsChoiceRow(
                            title = artworks,
                            value = preferences["data.artworkCache"] ?: "1 GB",
                            options = listOf("256 MB", "512 MB", "1 GB", "2 GB").map { it to it },
                            foreground = foreground,
                            secondary = secondary,
                            preferenceKey = "data.artworkCache",
                            showTopSeparator = false,
                        )
                        SettingsDivider(dark)
                        SettingsChoiceRow(
                            title = streaming,
                            value = preferences["data.streamingCache"] ?: "3 GB",
                            options =
                                listOf("512 MB", "1 GB", "2 GB", "3 GB", "5 GB").map { it to it },
                            foreground = foreground,
                            secondary = secondary,
                            preferenceKey = "data.streamingCache",
                        )
                    }
                    SettingsFooter(cacheHelp)
                }
                SettingsSection(downloads, secondary) {
                    SettingsGroup(groupColor) {
                        SettingsListRow(
                            title = downloadedMusic,
                            detail = formatStorageBytes(usage.downloadedBytes),
                            showTopSeparator = false,
                        )
                        SettingsDivider(dark)
                        SettingsToggleRow(
                            cellularDownloading,
                            preferences["data.cellularDownloading"] != "false",
                            foreground,
                            secondary,
                        ) {
                            setPreference("data.cellularDownloading", it.toString())
                        }
                        SettingsDivider(dark)
                        SettingsToggleRow(
                            downloadPins,
                            preferences["data.downloadPins"] == "true",
                            foreground,
                            secondary,
                        ) {
                            setPreference("data.downloadPins", it.toString())
                        }
                        SettingsDivider(dark)
                        SettingsToggleRow(
                            optimize,
                            preferences["data.optimizeStorage"] == "true",
                            foreground,
                            secondary,
                        ) {
                            setPreference("data.optimizeStorage", it.toString())
                        }
                    }
                    SettingsFooter(optimizeHelp)
                }
            }
        }
    }
}

@Composable
private fun GeneralSettings(
    preferences: Map<String, String>,
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
) {
    val title = stringResource(Res.string.settings_general)
    val firstScreen = stringResource(Res.string.settings_first_screen)
    val theme = stringResource(Res.string.settings_theme)
    val language = stringResource(Res.string.settings_language)
    val animatedArt = stringResource(Res.string.settings_animated_art)
    val animatedArtHelp = stringResource(Res.string.settings_animated_art_help)
    val home = stringResource(Res.string.home)
    val library = stringResource(Res.string.library)
    val system = stringResource(Res.string.settings_system)
    val light = stringResource(Res.string.settings_light)
    val darkLabel = stringResource(Res.string.settings_dark)
    val always = stringResource(Res.string.settings_always)
    val wifiOnly = stringResource(Res.string.settings_wifi_only)

    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "general-settings-content") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                SettingsGroup(groupColor) {
                    SettingsChoiceRow(
                        title = firstScreen,
                        value = preferences["general.firstScreen"] ?: "library",
                        options = listOf(library to "library", home to "home"),
                        foreground = foreground,
                        secondary = secondary,
                        preferenceKey = "general.firstScreen",
                        showTopSeparator = false,
                    )
                }
                SettingsGroup(groupColor) {
                    SettingsDivider(dark)
                    SettingsChoiceRow(
                        title = theme,
                        value = preferences["general.theme"] ?: "system",
                        options = listOf(system to "system", light to "light", darkLabel to "dark"),
                        foreground = foreground,
                        secondary = secondary,
                        preferenceKey = "general.theme",
                        showTopSeparator = false,
                    )
                    SettingsDivider(dark)
                    SettingsLocaleChoiceRow(
                        title = language,
                        value = preferences["general.language"] ?: "system",
                        displayLocaleTag = preferences["general.language"] ?: "system",
                        preferenceKey = "general.language",
                    )
                }
                Column {
                    SettingsGroup(groupColor) {
                        SettingsDivider(dark)
                        SettingsChoiceRow(
                            title = animatedArt,
                            value = preferences["general.animatedArtWifi"] ?: "true",
                            options = listOf(wifiOnly to "true", always to "false"),
                            foreground = foreground,
                            secondary = secondary,
                            preferenceKey = "general.animatedArtWifi",
                            showTopSeparator = false,
                        )
                    }
                    SettingsFooter(animatedArtHelp)
                }
            }
        }
    }
}

@Composable
private fun NowPlayingSettings(
    preferences: Map<String, String>,
    setPreference: (String, String) -> Unit,
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
) {
    val title = stringResource(Res.string.settings_now_playing)
    val plus = stringResource(Res.string.settings_plus_effect)
    val plusLabel = stringResource(Res.string.settings_plus)
    val vibrant = stringResource(Res.string.settings_vibrant)
    val lyrics = stringResource(Res.string.settings_lyrics)
    val style = stringResource(Res.string.settings_lyrics_style)
    val karaoke = stringResource(Res.string.settings_karaoke_lyrics)
    val blur = stringResource(Res.string.settings_blur_effect)
    val translationLanguage = stringResource(Res.string.settings_translation_language)
    val phonetics = stringResource(Res.string.settings_phonetics_preference)
    val automatic = stringResource(Res.string.settings_automatic)
    val always = stringResource(Res.string.settings_always)
    val off = stringResource(Res.string.settings_off)
    val smartPhonetics = stringResource(Res.string.settings_smart_phonetics)
    val background = stringResource(Res.string.settings_background)
    val dynamicBackground = stringResource(Res.string.settings_dynamic_background)
    val audioReactive = stringResource(Res.string.settings_audio_reactive_background)
    val audioReactiveHelp = stringResource(Res.string.settings_audio_reactive_help)

    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "now-playing-settings-content") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                if (isVibrantPlusSupported())
                    SettingsGroup(groupColor) {
                        SettingsChoiceRow(
                            title = plus,
                            value =
                                if (preferences["player.plusEffect"] == "vibrant") "vibrant"
                                else "plus",
                            options = listOf(plusLabel to "plus", vibrant to "vibrant"),
                            foreground = foreground,
                            secondary = secondary,
                            preferenceKey = "player.plusEffect",
                            showTopSeparator = false,
                        )
                    }
                SettingsSection(lyrics, secondary) {
                    SettingsGroup(groupColor) {
                        val navigation = LocalSettingsNavigation.current
                        SettingsListRow(
                            title = style,
                            onClick = {
                                navigation.navigate(
                                    Routes.settingsPreference(navigation.route, "lyrics.style")
                                )
                            },
                            showDisclosure = true,
                            showTopSeparator = false,
                        )
                        SettingsDivider(dark)
                        SettingsToggleRow(
                            karaoke,
                            preferences["lyrics.karaokeWhenAvailable"] != "false",
                            foreground,
                            secondary,
                        ) {
                            setPreference("lyrics.karaokeWhenAvailable", it.toString())
                        }
                        SettingsDivider(dark)
                        SettingsToggleRow(
                            blur,
                            preferences["lyrics.blurEffect"] != "false",
                            foreground,
                            secondary,
                        ) {
                            setPreference("lyrics.blurEffect", it.toString())
                        }
                        SettingsDivider(dark)
                        SettingsLocaleChoiceRow(
                            title = translationLanguage,
                            value = preferences["lyrics.translationLanguage"] ?: "system",
                            displayLocaleTag = preferences["general.language"] ?: "system",
                            preferenceKey = "lyrics.translationLanguage",
                        )
                        SettingsDivider(dark)
                        SettingsChoiceRow(
                            title = phonetics,
                            value = preferences["lyrics.phonetics"] ?: "automatic",
                            options =
                                listOf(
                                    automatic to "automatic",
                                    off to "off",
                                    always to "always",
                                ),
                            foreground = foreground,
                            secondary = secondary,
                            preferenceKey = "lyrics.phonetics",
                        )
                        SettingsDivider(dark)
                        SettingsToggleRow(
                            smartPhonetics,
                            preferences["lyrics.smartPhonetics"] != "false",
                            foreground,
                            secondary,
                        ) {
                            setPreference("lyrics.smartPhonetics", it.toString())
                        }
                    }
                }
                SettingsSection(background, secondary) {
                    SettingsGroup(groupColor) {
                        SettingsToggleRow(
                            dynamicBackground,
                            preferences["player.dynamicBackground"] != "false",
                            foreground,
                            secondary,
                            showTopSeparator = false,
                        ) {
                            setPreference("player.dynamicBackground", it.toString())
                        }
                        SettingsDivider(dark)
                        SettingsToggleRow(
                            audioReactive,
                            preferences["player.audioReactiveBackground"] == "true",
                            foreground,
                            secondary,
                        ) {
                            setPreference("player.audioReactiveBackground", it.toString())
                        }
                    }
                    SettingsFooter(audioReactiveHelp)
                }
            }
        }
    }
}

@Composable
private fun SoundCheckSettings(
    preferences: Map<String, String>,
    setPreference: (String, String) -> Unit,
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
) {
    val title = stringResource(Res.string.sound_check)
    val description = stringResource(Res.string.settings_sound_check_description)
    val mode = stringResource(Res.string.settings_normalization_mode)
    val automatic = stringResource(Res.string.settings_automatic)
    val album = stringResource(Res.string.settings_album)
    val track = stringResource(Res.string.settings_track)
    val decideByQueue = stringResource(Res.string.settings_decide_by_playback_queue)
    val albumDescription = stringResource(Res.string.settings_album_normalization_description)
    val trackDescription = stringResource(Res.string.settings_track_normalization_description)

    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "sound-check-content") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                Column {
                    SettingsGroup(groupColor) {
                        SettingsToggleRow(
                            title,
                            preferences["audio.soundCheck"] != "false",
                            foreground,
                            secondary,
                            showTopSeparator = false,
                        ) {
                            setPreference("audio.soundCheck", it.toString())
                        }
                    }
                    SettingsFooter(description)
                }
                if (preferences["audio.soundCheck"] != "false") {
                    Column {
                        SettingsSection(mode, secondary) {
                            SettingsGroup(groupColor) {
                                SettingsSelectionRow(
                                    title = automatic,
                                    subtitle = decideByQueue,
                                    selected =
                                        (preferences["audio.soundCheckMode"] ?: "automatic") ==
                                            "automatic",
                                    showTopSeparator = false,
                                ) {
                                    setPreference("audio.soundCheckMode", "automatic")
                                }
                                SettingsDivider(dark)
                                SettingsSelectionRow(
                                    title = album,
                                    subtitle = albumDescription,
                                    selected = preferences["audio.soundCheckMode"] == "album",
                                ) {
                                    setPreference("audio.soundCheckMode", "album")
                                }
                                SettingsDivider(dark)
                                SettingsSelectionRow(
                                    title = track,
                                    subtitle = trackDescription,
                                    selected = preferences["audio.soundCheckMode"] == "track",
                                ) {
                                    setPreference("audio.soundCheckMode", "track")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutSettings(
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
    appLanguage: String,
) {
    val title = stringResource(Res.string.about_bell)
    val appName = stringResource(Res.string.app_name)
    val version = stringResource(Res.string.settings_version, "0.1.3")
    val contributors = stringResource(Res.string.settings_contributors)
    val contributorsFooter = stringResource(Res.string.settings_contributors_footer)
    val developer = stringResource(Res.string.settings_developer)
    val donateFooter = stringResource(Res.string.settings_donate_footer)
    val translatorSubtitle = stringResource(Res.string.settings_translator_for_language)
    val translatorLocale = appLanguage.localeForTranslatorList()
    val translators =
        GeneratedTranslationContributors.byLocale[translatorLocale]
            ?: GeneratedTranslationContributors.byLocale["en"].orEmpty()
    val telegram = stringResource(Res.string.settings_telegram)
    val source = stringResource(Res.string.settings_source_code)
    val donate = stringResource(Res.string.settings_donate)
    val licenses = stringResource(Res.string.settings_third_party_licenses)
    val uriHandler = LocalUriHandler.current
    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "about-settings-content") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Image(
                        painter = painterResource(Res.drawable.bell_icon),
                        contentDescription = appName,
                        modifier = Modifier.size(128.dp).clip(CircleShape),
                        contentScale = ContentScale.Crop,
                    )
                    Spacer(Modifier.height(12.dp))
                    MusicText(appName, 34, foreground, FontWeight.Bold)
                    MusicText(version, 16, secondary)
                }
                Column {
                    SettingsSection(contributors, secondary) {
                        SettingsGroup(groupColor) {
                            SettingsContributorRow(
                                "6xingyv",
                                developer,
                                showTopSeparator = false,
                                onClick = { uriHandler.openUri("https://github.com/6xingyv") },
                            )
                            translators.forEach { name ->
                                SettingsContributorRow(
                                    name,
                                    translatorSubtitle,
                                    showTopSeparator = true,
                                    onClick = {
                                        uriHandler.openUri("https://github.com/$name")
                                    },
                                )
                            }
                        }
                    }
                    SettingsFooter(contributorsFooter)
                }
                Column {
                    SettingsGroup(groupColor) {
                        SettingsAboutRow(
                            telegram,
                            "paperplane.fill",
                            Color(0xFF229ED9),
                            showTopSeparator = false,
                            onClick = { uriHandler.openUri("https://t.me/mocha_pot") },
                        )
                        SettingsDivider(dark)
                        SettingsAboutRow(
                            source,
                            "chevron.left.forwardslash.chevron.right",
                            Color(0xFF8E8E93),
                            onClick = { uriHandler.openUri("https://github.com/6xingyv/bell") },
                        )
                        SettingsDivider(dark)
                        SettingsAboutRow(
                            donate,
                            "heart.fill",
                            Color(0xFFFF3B30),
                            onClick = { uriHandler.openUri("https://ko-fi.com/6xingyv") },
                        )
                    }
                    SettingsFooter(donateFooter)
                }
                SettingsGroup(groupColor) {
                    SettingsAboutRow(
                        licenses,
                        "doc.text",
                        Color(0xFF8E8E93),
                        showTopSeparator = false,
                    )
                }
            }
        }
    }
}

private fun String.localeForTranslatorList(): String {
    val locale = if (this == "system") systemLanguageTag() else this
    val normalized = locale.replace('_', '-')
    return when {
        normalized.startsWith("pt", ignoreCase = true) -> "pt-BR"
        normalized.startsWith("zh", ignoreCase = true) -> "zh"
        else -> normalized.substringBefore('-')
    }
}

@Composable
private fun SettingsProfileCard(
    name: String,
    server: String,
    avatarUrl: String?,
    avatarDescription: String,
    groupColor: Color,
    foreground: Color,
    secondary: Color,
    onClick: () -> Unit,
) {
    SettingsGroupedList {
        Row(
            Modifier.fillMaxWidth()
                .height(80.dp)
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingsAvatar(name, avatarUrl, avatarDescription, 48.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                MusicText(name, 18, foreground, FontWeight.SemiBold)
                MusicText(serverLabel(server), 15, secondary, lines = 1)
            }
            MusicIcon("chevron", secondary.copy(alpha = .55f), 20.dp)
        }
    }
}

@Composable
private fun SettingsAvatar(
    name: String,
    avatarUrl: String?,
    description: String,
    size: androidx.compose.ui.unit.Dp,
) {
    Box(
        Modifier.size(size).clip(CircleShape).background(Color(0xFF879CC4)),
        contentAlignment = Alignment.Center,
    ) {
        MusicText(name.take(1), if (size < 60.dp) 20 else 34, Color.White, FontWeight.SemiBold)
        if (avatarUrl != null) {
            AsyncImage(
                model = avatarUrl,
                contentDescription = description,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun SettingsGroup(
    @Suppress("UNUSED_PARAMETER") color: Color,
    content: @Composable ColumnScope.() -> Unit,
) {
    SettingsGroupedList(modifier = Modifier.fillMaxWidth(), content = content)
}

@Composable
private fun SettingsSection(
    title: String,
    titleColor: Color,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        content = {
            SettingsSectionLabel(title, titleColor)
            content()
        }
    )
}

@Composable
private fun StorageUsageCard(
    bell: String,
    total: String,
    usage: LocalStorageUsage,
    downloadedMusic: String,
    cachedStreaming: String,
    cachedArtwork: String,
    other: String,
) {
    val dark = LocalMusicDark.current
    val foreground = if (dark) Color.White else Color.Black
    val secondary = if (dark) Color(0xFF98989D) else Color(0xFF8E8E93)
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MusicText(bell, 17, foreground)
            Spacer(Modifier.weight(1f))
            MusicText(total, 17, secondary)
        }
        Spacer(Modifier.height(16.dp))
        StorageUsageBar(usage)
        Spacer(Modifier.height(10.dp))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            StorageLegendItem(downloadedMusic, Color(0xFFFF3B30))
            StorageLegendItem(cachedStreaming, Color(0xFFFF8F1F))
            StorageLegendItem(cachedArtwork, Color(0xFFFFCC00))
            StorageLegendItem(other, Color(0xFF34C759))
        }
    }
}

@Composable
private fun StorageUsageBar(usage: LocalStorageUsage) {
    val segments =
        listOf(
            usage.downloadedBytes to Color(0xFFFF3B30),
            usage.streamingCacheBytes to Color(0xFFFF8F1F),
            usage.artworkCacheBytes to Color(0xFFFFCC00),
            usage.otherBytes to Color(0xFF34C759),
        )
    val track = if (LocalMusicDark.current) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)
    Row(Modifier.fillMaxWidth().height(22.dp).clip(RoundedCornerShape(4.dp)).background(track)) {
        segments
            .filter { it.first > 0L }
            .forEachIndexed { index, (size, color) ->
                if (index > 0) Spacer(Modifier.width(1.dp))
                Box(
                    Modifier.weight(size.toFloat().coerceAtLeast(0.001f))
                        .fillMaxHeight()
                        .background(color)
                )
            }
    }
}

@Composable
private fun StorageLegendItem(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(4.dp))
        MusicText(
            label,
            13,
            if (LocalMusicDark.current) Color.White else Color.Black,
        )
    }
}

@Composable
private fun SettingsNavigationRow(
    title: String,
    symbol: String?,
    tileColor: Color,
    foreground: Color,
    secondary: Color,
    value: String? = null,
    showTopSeparator: Boolean = true,
    onClick: () -> Unit,
) {
    val hasTile = symbol != null && tileColor != foreground
    SettingsListRow(
        title = title,
        systemName = null,
        leading =
            if (symbol == null) null
            else {
                {
                    if (hasTile) {
                        Box(
                            Modifier.size(30.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(tileColor),
                            contentAlignment = Alignment.Center,
                        ) {
                            MusicIcon(symbol, Color.White, 17.dp)
                        }
                    } else {
                        MusicIcon(symbol, foreground, 21.dp)
                    }
                }
            },
        detail = value,
        onClick = onClick,
        showTopSeparator = showTopSeparator,
        showDisclosure = true,
    )
}

@Composable
private fun SettingsValueRow(
    title: String,
    value: String,
    @Suppress("UNUSED_PARAMETER") foreground: Color,
    @Suppress("UNUSED_PARAMETER") secondary: Color,
    @Suppress("UNUSED_PARAMETER") multiline: Boolean = false,
    disclosure: Boolean = false,
    showTopSeparator: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    SettingsListRow(
        title = title,
        detail = value,
        onClick = onClick,
        showTopSeparator = showTopSeparator,
        showDisclosure = disclosure,
    )
}

@Composable
private fun SettingsChoiceRow(
    title: String,
    value: String,
    options: List<Pair<String, String>>,
    @Suppress("UNUSED_PARAMETER") foreground: Color,
    @Suppress("UNUSED_PARAMETER") secondary: Color,
    preferenceKey: String,
    showTopSeparator: Boolean = true,
) {
    val selectedLabel = options.firstOrNull { it.second == value }?.first ?: value
    val navigation = LocalSettingsNavigation.current
    SettingsListRow(
        title = title,
        detail = selectedLabel,
        showTopSeparator = showTopSeparator,
        onClick = {
            navigation.navigate(Routes.settingsPreference(navigation.route, preferenceKey))
        },
    )
}

@Composable
private fun SettingsLocaleChoiceRow(
    title: String,
    value: String,
    displayLocaleTag: String,
    preferenceKey: String,
    showTopSeparator: Boolean = true,
) {
    val system = stringResource(Res.string.settings_system)
    val selectedLabel =
        remember(value, displayLocaleTag, system) {
            if (value == "system") system else localeDisplayName(value, displayLocaleTag).localized
        }
    val navigation = LocalSettingsNavigation.current
    SettingsListRow(
        title = title,
        detail = selectedLabel,
        onClick = {
            navigation.navigate(Routes.settingsPreference(navigation.route, preferenceKey))
        },
        showTopSeparator = showTopSeparator,
    )
}

@Composable
private fun SettingsToggleRow(
    title: String,
    checked: Boolean,
    @Suppress("UNUSED_PARAMETER") foreground: Color,
    @Suppress("UNUSED_PARAMETER") secondary: Color,
    subtitle: String? = null,
    showTopSeparator: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    SettingsListRow(
        title = title,
        subtitle = subtitle,
        showTopSeparator = showTopSeparator,
        onClick = { onChange(!checked) },
        trailing = { SettingsNativeSwitch(checked, onChange) },
        showDisclosure = false,
    )
}

@Composable
private fun SettingsActionRow(
    title: String,
    color: Color,
    showTopSeparator: Boolean = true,
    onClick: () -> Unit,
) {
    SettingsListRow(
        title = title,
        titleAlignment = androidx.compose.ui.text.style.TextAlign.Center,
        titleColor = color,
        onClick = onClick,
        showTopSeparator = showTopSeparator,
        showDisclosure = false,
    )
}

@Composable
private fun SettingsTextActionRow(
    title: String,
    color: Color,
    showTopSeparator: Boolean = true,
    onClick: () -> Unit,
) {
    SettingsListRow(
        title = title,
        titleColor = color,
        onClick = onClick,
        showTopSeparator = showTopSeparator,
        showDisclosure = false,
    )
}

@Composable
private fun SettingsContributorRow(
    name: String,
    role: String,
    showTopSeparator: Boolean = true,
    onClick: () -> Unit,
) {
    SettingsListRow(
        title = name,
        subtitle = role,
        onClick = onClick,
        showTopSeparator = showTopSeparator,
        showDisclosure = true,
    )
}

@Composable
private fun SettingsAboutRow(
    title: String,
    symbol: String,
    tileColor: Color,
    showTopSeparator: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    SettingsListRow(
        title = title,
        leading = {
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(tileColor),
                contentAlignment = Alignment.Center,
            ) {
                MusicIcon(symbol, Color.White, 16.dp)
            }
        },
        onClick = onClick,
        showTopSeparator = showTopSeparator,
        showDisclosure = onClick != null,
    )
}

@Composable
private fun SettingsSectionLabel(title: String, @Suppress("UNUSED_PARAMETER") color: Color) {
    SettingsSectionTitle(title)
}

@Composable
private fun SettingsDivider(@Suppress("UNUSED_PARAMETER") dark: Boolean) {
    // Platform-native list rows draw separators at the platform's inset.
}

@Composable
private fun SettingsFooter(text: String) {
    SettingsTableFooter(text)
}

@Composable
private fun SettingsSelectionRow(
    title: String,
    subtitle: String? = null,
    selected: Boolean,
    showTopSeparator: Boolean = true,
    showDisclosure: Boolean = false,
    onClick: () -> Unit,
) {
    SettingsListRow(
        title = title,
        subtitle = subtitle,
        showTopSeparator = showTopSeparator,
        onClick = onClick,
        showDisclosure = showDisclosure,
        trailing =
            if (selected) {
                {
                    MusicIcon("checkmark", Color(0xFF007AFF), 22.dp)
                }
            } else null,
    )
}

private fun serverLabel(address: String): String =
    address.removePrefix("https://").removePrefix("http://").trimEnd('/')

private fun formatStorageBytes(bytes: Long, decimalPlaces: Int = 1): String {
    val value = bytes.coerceAtLeast(0)
    val gigabyte = 1024L * 1024 * 1024
    val megabyte = 1024L * 1024
    val kilobyte = 1024L
    val (unit, suffix) =
        when {
            value >= gigabyte -> gigabyte to "GB"
            value >= megabyte -> megabyte to "MB"
            value >= kilobyte -> kilobyte to "KB"
            else -> 1L to "B"
        }
    val whole = value / unit
    if (decimalPlaces <= 0 || unit == 1L) return "$whole $suffix"
    val scale = if (decimalPlaces == 1) 10L else 100L
    val decimal = ((value % unit) * scale / unit).toString().padStart(decimalPlaces, '0')
    return "$whole.$decimal $suffix"
}
