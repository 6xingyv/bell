// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.repository

import com.mocharealm.bell.domain.model.AccountDevice
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.UserProfile

interface AccountRepository {
    suspend fun login(server: String, username: String, password: String, deviceId: String): Session

    suspend fun detectServerProtocol(server: String): ServerProtocol? = null

    suspend fun login(
        server: String,
        username: String,
        password: String,
        deviceId: String,
        protocol: ServerProtocol?,
    ): Session = login(server, username, password, deviceId)

    suspend fun authorizePlex(
        server: String,
        deviceId: String,
        openBrowser: (String) -> Unit,
    ): Session = error("Plex sign-in unavailable")

    suspend fun supportsQuickConnect(session: Session): Boolean = false

    suspend fun serverName(session: Session): String

    suspend fun profile(session: Session): UserProfile

    fun avatar(session: Session, tag: String?): String

    suspend fun quickConnectEnabled(session: Session): Boolean = error("Quick Connect unavailable")

    suspend fun authorizeQuickConnect(session: Session, code: String): Boolean =
        error("Quick Connect unavailable")

    suspend fun listDevices(session: Session): List<AccountDevice> =
        error("Device management unavailable")

    suspend fun removeDevice(session: Session, id: String): Unit =
        error("Device management unavailable")

    suspend fun updatePassword(session: Session, current: String, replacement: String): Unit =
        error("Password management unavailable")

    suspend fun updateAvatar(session: Session, jpeg: ByteArray): Unit =
        error("Avatar upload unavailable")

    suspend fun changeServerAddress(session: Session, address: String): Session =
        error("Server address changes unavailable")
}
