// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kyant.shapes.RoundedRectangle
import com.mocharealm.bell.ui.utils.musicTypography
import com.mocharealm.bell.ui.nav.LocalBellDesktopSidebarMaterial
import com.mocharealm.bell.ui.nav.LocalBellDefaultWindowBackdrop
import com.mocharealm.bell.ui.glass.bellPrivateWindowOpticsValues
import io.github.neoruaa.glasmio.core.LocalGlassAppearance
import io.github.neoruaa.glasmio.scaffold.LocalGlasmioDefaultWindowBackdrop
import io.github.neoruaa.glasmio.core.GlasmioTheme
import io.github.neoruaa.glasmio.core.LocalGlassColors
import io.github.neoruaa.glasmio.core.defaultGlassColors
import io.github.neoruaa.glasmio.core.glasmioColorScheme
import io.github.neoruaa.glasmio.core.glasmioTypography
import io.github.neoruaa.glasmio.glass.GlasmioBackdropHost
import io.github.neoruaa.glasmio.icons.GlasmioIconProvider

@Composable
actual fun BellTheme(dark: Boolean, content: @Composable () -> Unit) {
    val family = bellUiFontFamily()
    GlasmioTheme(
        isDark = dark,
        typography = glasmioTypography(family).musicTypography(family),
        colorScheme = glasmioColorScheme(dark).copy(primary = MusicAccent),
        colors = defaultGlassColors(dark, MusicAccent),
    ) {
        val showSystemBackdrop = LocalBellDefaultWindowBackdrop.current &&
            !LocalGlassAppearance.current.reduceTransparency
        CompositionLocalProvider(
            LocalMusicDark provides dark,
            LocalBellDefaultWindowBackdrop provides showSystemBackdrop,
            *bellPrivateWindowOpticsValues(showSystemBackdrop),
            LocalGlasmioDefaultWindowBackdrop provides showSystemBackdrop,
        ) {
            GlasmioIconProvider {
                GlasmioBackdropHost(
                    sampledColor =
                        if (showSystemBackdrop || LocalBellDesktopSidebarMaterial.current.active) Color.Transparent
                        else LocalGlassColors.current.groupedBackground,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    content()
                }
            }
        }
    }
}


actual fun artworkShape(): androidx.compose.ui.graphics.Shape = RoundedRectangle(16.dp)
