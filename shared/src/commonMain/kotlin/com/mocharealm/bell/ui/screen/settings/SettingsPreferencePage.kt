// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.nav.MusicPage

@Composable
internal fun SettingsPreferenceSettings(
    preferenceKey: String,
    parentRoute: String,
    preferences: Map<String, String>,
    fallbackValue: String?,
    foreground: Color,
    secondary: Color,
    setPreference: (String, String) -> Unit,
    onComplete: (String) -> Unit,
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
                        onComplete(parentRoute)
                    }
                }
            }
        }
    }
}
