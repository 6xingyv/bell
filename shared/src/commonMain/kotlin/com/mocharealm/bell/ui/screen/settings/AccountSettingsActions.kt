// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import com.mocharealm.bell.domain.repository.AccountRepository
import com.mocharealm.bell.domain.repository.ActiveSessionRepository

internal class AccountSettingsActions(
    private val account: AccountRepository,
    private val sessions: ActiveSessionRepository,
    private val onAvatarChanged: () -> Unit,
) {
    val deviceId
        get() = sessions.current.value?.deviceId

    private fun session() = requireNotNull(sessions.current.value)

    suspend fun authorize(code: String) {
        require(account.authorizeQuickConnect(session(), code))
    }

    suspend fun devices() = account.listDevices(session())

    suspend fun removeDevice(id: String) = account.removeDevice(session(), id)

    suspend fun updatePassword(current: String, replacement: String) =
        account.updatePassword(session(), current, replacement)

    suspend fun updateAvatar(jpeg: ByteArray) {
        val session = session()
        account.updateAvatar(session, jpeg)
        if (sessions.current.value == session) onAvatarChanged()
    }

    suspend fun changeAddress(address: String) {
        val session = session()
        val updated = account.changeServerAddress(session, address)
        if (sessions.current.value == session) sessions.setCurrent(updated)
    }

    suspend fun refreshServerName() {
        val session = session()
        val name = account.serverName(session)
        if (sessions.current.value == session && name.isNotBlank())
            sessions.setCurrent(session.copy(serverName = name))
    }
}
