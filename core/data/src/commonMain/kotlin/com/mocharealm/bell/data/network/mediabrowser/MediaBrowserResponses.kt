// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.mediabrowser

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class Authentication(
    @SerialName("AccessToken") val token: String,
    @SerialName("User") val user: UserDto,
    @SerialName("ServerId") val serverId: String = "",
)

@Serializable
internal data class SearchHints(@SerialName("SearchHints") val items: List<ItemDto> = emptyList())

@Serializable
internal data class ItemPage(
    @SerialName("Items") val items: List<ItemDto> = emptyList(),
    @SerialName("TotalRecordCount") val total: Int = 0,
)

@Serializable
internal data class Devices(@SerialName("Items") val items: List<AccountDeviceDto> = emptyList())
