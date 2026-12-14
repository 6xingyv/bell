// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class PlaylistInfo(
    @SerialName("Name") val name: String = "",
    @SerialName("OwnerUserId") val owner: String = "",
    @SerialName("CanEdit") val canEdit: Boolean = false,
    @SerialName("IsPublic") val public: Boolean = false,
)
