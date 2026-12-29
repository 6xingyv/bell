// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ios

/** A process-local chooser ID, not a credential and not a server session ID. */
class BellAccountChoice internal constructor(
    val id: String, val serverName: String, val serverURL: String,
    val userName: String, val protocolName: String, val isCurrent: Boolean,
    val addresses: List<String>,
)

class BellServerConfiguration internal constructor(
    val activeAddress: String,
    val addresses: List<String>,
    val addressAssist: Boolean,
)

class BellAccountProfile internal constructor(
    val account: BellAccount,
    val serverName: String,
    val isAdministrator: Boolean,
    val canDeleteContent: Boolean,
    val hasQuickConnect: Boolean,
    val canChangePassword: Boolean,
    val canEditAvatar: Boolean,
    val canManageDevices: Boolean,
)

class BellAccountDevice internal constructor(val id: String, val name: String, val appName: String,
    val isCurrent: Boolean, val symbol: String?, val rotation: Int)
