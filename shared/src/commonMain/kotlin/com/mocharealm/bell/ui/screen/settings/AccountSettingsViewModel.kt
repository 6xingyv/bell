// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.usecase.ResolveServerName
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class AccountSettingsViewModel(
    private val sessions: ActiveSessionRepository,
    private val resolveServerName: ResolveServerName,
) : FeatureViewModel<Unit>() {
    private var refreshJob: Job? = null

    val session: StateFlow<Session?> = sessions.current

    fun refreshServerName() {
        val current = sessions.current.value ?: return
        if (current.serverName.isNotBlank() || refreshJob?.isActive == true) return

        refreshJob = scope.launch {
            try {
                resolveServerName(current)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The settings page can keep showing the server address and retry later.
            }
        }
    }

    override fun accept(intent: Unit) = refreshServerName()
}
