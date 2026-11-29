// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.name
import com.mocharealm.bell.resources.settings_language
import com.mocharealm.bell.resources.settings_system
import com.mocharealm.bell.resources.settings_translation_language
import com.mocharealm.bell.ui.nav.MusicPage
import com.mocharealm.bell.ui.nav.Routes
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun LocalePickerSettings(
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
    onComplete: (String) -> Unit,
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
        onComplete(parentRoute)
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
