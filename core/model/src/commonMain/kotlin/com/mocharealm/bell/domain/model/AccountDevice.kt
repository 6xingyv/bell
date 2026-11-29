// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AccountDevice(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String = "",
    @SerialName("AppName") val appName: String = "",
)
