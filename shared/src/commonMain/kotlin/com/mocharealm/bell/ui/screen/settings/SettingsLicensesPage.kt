// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.settings_full_licenses
import com.mocharealm.bell.resources.settings_license_text_unavailable
import com.mocharealm.bell.resources.settings_third_party_licenses
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.nav.MusicPage
import com.mocharealm.bell.ui.nav.Routes
import generated.thirdparty.ThirdPartyLicenses
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ThirdPartyLicenseSettings(groupColor: Color, navigate: (String) -> Unit) {
    val uriHandler = LocalUriHandler.current
    MusicPage(
        stringResource(Res.string.settings_third_party_licenses),
        largeTitle = false,
        horizontalInset = 16.dp,
        alwaysShowTopBarTitle = true,
    ) {
        item(key = Routes.SettingsFullLicenses) {
            SettingsGroup(groupColor) {
                SettingsListRow(
                    title = stringResource(Res.string.settings_full_licenses),
                    showTopSeparator = false,
                    onClick = { navigate(Routes.SettingsFullLicenses) },
                )
            }
        }
        items(ThirdPartyLicenses.projects, key = { it.id }) { project ->
            val openRepository = project.repository
                .takeIf { it.startsWith("https://") || it.startsWith("http://") }
                ?.let { url -> { uriHandler.openUri(url) } }
            val subprojects = project.modules.map { it.logicalModule }.distinct().sorted()
            Spacer(Modifier.height(32.dp))
            SettingsGroup(groupColor) {
                SettingsListRow(
                    title = project.name,
                    subtitle = project.modules.flatMap { it.licenses }.distinct().sorted()
                        .joinToString(" · ").takeIf(String::isNotBlank),
                    showTopSeparator = false,
                    onClick = openRepository,
                )
                if (subprojects.size > 1) {
                    subprojects.forEach { module ->
                        SettingsListRow(
                            title = module.substringAfter(':'),
                            onClick = openRepository,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalResourceApi::class)
@Composable
internal fun FullLicenseSettings() {
    val title = stringResource(Res.string.settings_full_licenses)
    val paragraphs by produceState<List<String>?>(null) {
        value = try {
            val notices = Res.readBytes("files/${ThirdPartyLicenses.noticesFileName}").decodeToString()
            if (notices.isBlank()) emptyList()
            else notices.lineSequence().chunked(24).map { it.joinToString("\n") }.toList()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptyList()
        }
    }

    MusicPage(title, largeTitle = false, horizontalInset = 16.dp, alwaysShowTopBarTitle = true) {
        if (paragraphs?.isEmpty() == true) {
            item { SettingsFooter(stringResource(Res.string.settings_license_text_unavailable)) }
        }
        items(paragraphs.orEmpty()) { paragraph ->
            SelectionContainer {
                MusicText(
                    paragraph,
                    size = 14,
                    lines = Int.MAX_VALUE,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
    }
}
