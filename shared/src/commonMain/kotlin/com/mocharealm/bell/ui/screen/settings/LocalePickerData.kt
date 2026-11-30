// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class LocalizedName(
    val native: String,
    val localized: String,
)

internal data class Language(
    val code: String,
    val name: LocalizedName,
    val scripts: List<Script>,
)

internal data class Script(
    val code: String,
    val name: LocalizedName,
    val regions: List<Region>,
)

internal data class Region(
    val code: String,
    val name: LocalizedName,
    /** BCP-47 locale tag. */
    val locale: String,
)

internal expect fun availableLocaleLanguages(displayLocaleTag: String): List<Language>

internal expect fun localeDisplayName(localeTag: String, displayLocaleTag: String): LocalizedName

@Composable
internal fun rememberAvailableLocaleLanguages(displayLocaleTag: String): List<Language> =
    key(displayLocaleTag) {
        produceState(emptyList<Language>()) {
            value = withContext(Dispatchers.Default) { availableLocaleLanguages(displayLocaleTag) }
        }.value
    }
