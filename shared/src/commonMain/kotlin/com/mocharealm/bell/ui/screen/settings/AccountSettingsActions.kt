// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import com.mocharealm.bell.domain.model.MusicErrorMapper
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.playback.RemotePlaybackState
import kotlinx.coroutines.flow.StateFlow
import com.mocharealm.bell.domain.usecase.ManageAccount

internal data class AccountSettingsActions(
    val operations: ManageAccount,
    val errorMapper: MusicErrorMapper,
    val sessions: StateFlow<Session?>,
    val remoteDevices: StateFlow<RemotePlaybackState>,
)
