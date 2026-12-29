// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mocharealm.bell.ui.glass.BellBackdrop
import com.mocharealm.bell.ui.nav.MusicPlayerBackdropSource

internal class NativeMusicPlayerBackdrop(
    val backdrop: BellBackdrop
) : MusicPlayerBackdropSource {
    var dark by mutableStateOf(false)
}
