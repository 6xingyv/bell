// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

@Composable
internal actual fun installedBellVersion(): String? =
    remember { System.getProperty("jellify.version")?.takeIf(String::isNotBlank) }
