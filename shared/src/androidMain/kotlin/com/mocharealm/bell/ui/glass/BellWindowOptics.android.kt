// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidedValue
import androidx.compose.ui.graphics.Color
import io.github.neoruaa.glasmio.glass.render.Backdrop

// Android already paints its app backdrop; there is no private Windows underlay.
@Composable
internal fun bellPrivateWindowOpticsValues(@Suppress("UNUSED_PARAMETER") enabled: Boolean):
    Array<ProvidedValue<*>> = emptyArray()

internal actual fun bellPageEdgeTintValues(@Suppress("UNUSED_PARAMETER") color: Color):
    Array<ProvidedValue<*>> = emptyArray()

@Composable
internal fun rememberBellWindowOpticsBehind(app: Backdrop): Backdrop = app
