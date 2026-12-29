// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import io.github.neoruaa.glasmio.icons.SfIcon
import io.github.neoruaa.glasmio.icons.rememberSfComposeOutlineMetrics

@Composable
internal actual fun rememberSettingsSymbolOutline(name: String): Path? =
    rememberSfComposeOutlineMetrics(name, features = "")?.outline

@Composable
internal actual fun rememberSettingsSymbolMetrics(name: String): SettingsSymbolMetrics? =
    rememberSfComposeOutlineMetrics(name, features = "")?.let {
        SettingsSymbolMetrics(it.outline, it.unitsPerEm, it.metricCenter.x, it.metricCenter.y)
    }

@Composable
internal actual fun SettingsSymbolFallback(name: String, color: Color, size: Dp) {
    SfIcon(
        name,
        null,
        modifier = Modifier.settingsGlyphGradient(color),
        tint = Color.White,
        size = size,
        fontFeatureSettings = "",
    )
}
