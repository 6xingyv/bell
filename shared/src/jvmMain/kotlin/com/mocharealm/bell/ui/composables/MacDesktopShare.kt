// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import io.github.neoruaa.glasmio.window.showMacWindowSharePicker
import java.awt.Window

internal fun openMacDesktopShare(owner: Window, text: String, isLink: Boolean): Boolean =
    showMacWindowSharePicker(owner, text, isLink)
