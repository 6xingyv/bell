// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.ui.Modifier

internal actual fun Modifier.bellUiTrace(label: String): Modifier = this

internal actual fun isBellUiTraceEnabled(): Boolean = false

internal actual fun beginBellUiTrace(label: String) = Unit

internal actual fun endBellUiTrace() = Unit
