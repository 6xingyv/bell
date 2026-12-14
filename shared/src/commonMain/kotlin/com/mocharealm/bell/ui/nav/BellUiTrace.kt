// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.ui.Modifier

internal expect fun Modifier.bellUiTrace(label: String): Modifier

internal expect fun isBellUiTraceEnabled(): Boolean

internal expect fun beginBellUiTrace(label: String)

internal expect fun endBellUiTrace()

internal inline fun <T> traceBellUi(label: () -> String, block: () -> T): T {
    if (!isBellUiTraceEnabled()) return block()
    beginBellUiTrace(label())
    return try {
        block()
    } finally {
        endBellUiTrace()
    }
}
