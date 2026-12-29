// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import com.mocharealm.bell.domain.model.Session

@Composable internal expect fun bellUsesTabletNavigation(): Boolean
@Composable internal expect fun bellPlayerCaptionClearance(): Dp
@Composable internal expect fun rememberBellTaskNavigation(initialRoute: String, session: Session?): NavigationViewModel
internal expect fun bellStartsWithExpandedSidebar(): Boolean
@Composable internal expect fun rememberBellVoiceSearch(onResult: (String) -> Unit): (() -> Unit)?
