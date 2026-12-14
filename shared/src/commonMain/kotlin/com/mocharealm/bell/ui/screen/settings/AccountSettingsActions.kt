// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import com.mocharealm.bell.domain.model.MusicErrorMapper
import com.mocharealm.bell.domain.usecase.ManageAccount

internal data class AccountSettingsActions(
    val operations: ManageAccount,
    val errorMapper: MusicErrorMapper,
)
