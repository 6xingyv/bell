// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class UserPolicy(
    @SerialName("EnableContentDeletion") val delete: Boolean = false,
    @SerialName("IsAdministrator") val admin: Boolean = false,
)

@Serializable
data class UserProfile(
    @SerialName("Policy") val policy: UserPolicy = UserPolicy(),
    @SerialName("PrimaryImageTag") val imageTag: String? = null,
)
