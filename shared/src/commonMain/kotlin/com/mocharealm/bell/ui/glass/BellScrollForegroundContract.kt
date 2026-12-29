// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.glass

import androidx.compose.runtime.staticCompositionLocalOf

/** Set only for audited page content whose effects are isolated on child layers. */
internal val LocalBellSrcOverScrollForeground = staticCompositionLocalOf { false }
