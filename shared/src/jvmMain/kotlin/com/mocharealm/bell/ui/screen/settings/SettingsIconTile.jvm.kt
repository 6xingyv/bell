// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import com.mocharealm.bell.ui.composables.MusicIcon

@Composable
internal actual fun SettingsIconGlyph(symbol: String, color: Color, size: Dp) {
    MusicIcon(
        symbol,
        color.copy(alpha = 1f),
        size,
        modifier = Modifier.settingsGlyphGradient(color),
    )
}
