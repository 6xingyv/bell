// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidedValue
import androidx.compose.ui.graphics.Color
import io.github.neoruaa.glasmio.scaffold.LocalGlasmioPageEdgeTint
import io.github.neoruaa.glasmio.glass.LocalGlasmioPrivateWindowOptics
import io.github.neoruaa.glasmio.glass.rememberPrivateWindowOpticsBehind
import io.github.neoruaa.glasmio.glass.render.Backdrop

@Composable
internal fun bellPrivateWindowOpticsValues(enabled: Boolean): Array<ProvidedValue<*>> =
    arrayOf(
        LocalGlasmioPrivateWindowOptics provides
            LocalGlasmioPrivateWindowOptics.current.takeIf { enabled }
    )

internal actual fun bellPageEdgeTintValues(color: Color): Array<ProvidedValue<*>> =
    arrayOf(LocalGlasmioPageEdgeTint provides color)

@Composable
internal fun rememberBellWindowOpticsBehind(app: Backdrop): Backdrop =
    rememberPrivateWindowOpticsBehind(app)
