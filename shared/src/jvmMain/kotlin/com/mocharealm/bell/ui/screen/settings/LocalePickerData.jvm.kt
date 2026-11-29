// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import com.ibm.icu.text.DisplayContext
import com.ibm.icu.text.LocaleDisplayNames
import com.ibm.icu.util.ULocale

private val languageCache = mutableMapOf<String, List<Language>>()

@Synchronized
internal actual fun availableLocaleLanguages(displayLocaleTag: String): List<Language> {
    val displayLocale = displayLocale(displayLocaleTag)
    val cacheKey = displayLocale.toLanguageTag()
    return languageCache.getOrPut(cacheKey) {
        val displayNames = names(displayLocale)
        ULocale.getAvailableLocales()
            .asSequence()
            .filter { it.language.isNotBlank() && it.country.isNotBlank() }
            .groupBy { it.language }
            .map { (language, locales) ->
                val base = ULocale(language)
                val nativeNames = names(base)
                val scripts =
                    locales
                        .groupBy { ULocale.addLikelySubtags(it).script }
                        .filterKeys(String::isNotBlank)
                        .map { (script, scriptLocales) ->
                            val scriptLocale =
                                ULocale.Builder().setLanguage(language).setScript(script).build()
                            val scriptNames = names(scriptLocale)
                            val regions =
                                scriptLocales
                                    .distinctBy { it.country }
                                    .map { locale ->
                                        val region = locale.country
                                        val regionLocale =
                                            ULocale.Builder()
                                                .setLanguage(language)
                                                .setScript(script)
                                                .setRegion(region)
                                                .build()
                                        Region(
                                            code = region,
                                            name =
                                                LocalizedName(
                                                    names(regionLocale).regionDisplayName(region),
                                                    displayNames.regionDisplayName(region),
                                                ),
                                            locale = regionLocale.toLanguageTag(),
                                        )
                                    }
                                    .sortedWith(
                                        compareBy({ it.name.native.lowercase() }, { it.code })
                                    )
                            Script(
                                code = script,
                                name =
                                    LocalizedName(
                                        scriptNames.localeDisplayName(scriptLocale),
                                        displayNames.localeDisplayName(scriptLocale),
                                    ),
                                regions = regions,
                            )
                        }
                        .sortedWith(compareBy({ it.name.native.lowercase() }, { it.code }))
                Language(
                    code = language,
                    name =
                        LocalizedName(
                            nativeNames.languageDisplayName(language),
                            displayNames.languageDisplayName(language),
                        ),
                    scripts = scripts,
                )
            }
            .filter { it.scripts.isNotEmpty() }
            .sortedWith(compareBy({ it.name.native.lowercase() }, { it.code }))
    }
}

internal actual fun localeDisplayName(
    localeTag: String,
    displayLocaleTag: String,
): LocalizedName {
    val locale = ULocale.forLanguageTag(localeTag)
    return LocalizedName(
        native = names(locale).localeDisplayName(locale),
        localized = names(displayLocale(displayLocaleTag)).localeDisplayName(locale),
    )
}

private fun displayLocale(tag: String): ULocale =
    if (tag == "system" || tag.isBlank()) ULocale.getDefault() else ULocale.forLanguageTag(tag)

private fun names(locale: ULocale): LocaleDisplayNames =
    LocaleDisplayNames.getInstance(
        locale,
        DisplayContext.DIALECT_NAMES,
        DisplayContext.CAPITALIZATION_FOR_UI_LIST_OR_MENU,
    )
