// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import io.github.neoruaa.glasmio.icons.SfIcon

@Composable
internal actual fun MusicSymbol(
    name: String, description: String?, modifier: Modifier, color: Color, size: Dp, mirrored: Boolean,
) {
    SfIcon(name, description, modifier = modifier, tint = color, size = size, mirrored = mirrored)
}
