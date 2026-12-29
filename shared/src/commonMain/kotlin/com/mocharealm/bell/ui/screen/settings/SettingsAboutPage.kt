// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.about_bell
import com.mocharealm.bell.resources.app_name
import com.mocharealm.bell.resources.bell_icon
import com.mocharealm.bell.resources.name
import com.mocharealm.bell.resources.settings_contributors
import com.mocharealm.bell.resources.settings_contributors_footer
import com.mocharealm.bell.resources.settings_developer
import com.mocharealm.bell.resources.settings_donate
import com.mocharealm.bell.resources.settings_donate_footer
import com.mocharealm.bell.resources.settings_source_code
import com.mocharealm.bell.resources.settings_telegram
import com.mocharealm.bell.resources.settings_third_party_licenses
import com.mocharealm.bell.resources.settings_translator_for_language
import com.mocharealm.bell.resources.settings_version
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.nav.MusicPage
import com.mocharealm.bell.ui.nav.Routes
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

@Composable internal expect fun installedBellVersion(): String?

@Composable
internal fun AboutSettings(
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
    appLanguage: String,
    navigate: (String) -> Unit,
) {
    val title = stringResource(Res.string.about_bell)
    val appName = stringResource(Res.string.app_name)
    val version = installedBellVersion()?.let { stringResource(Res.string.settings_version, it) }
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
                        modifier = Modifier.size(128.dp),
                        contentScale = ContentScale.Crop,
                    )
                    Spacer(Modifier.height(12.dp))
                    MusicText(appName, 34, foreground, FontWeight.Bold)
                    if (version != null) MusicText(version, 16, secondary)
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
                        "text.document.fill",
                        Color(0xFF8E8E93),
                        showTopSeparator = false,
                        onClick = { navigate(Routes.SettingsLicenses) },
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
