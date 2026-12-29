// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ios

import com.mocharealm.bell.domain.model.Item
import kotlinx.serialization.Serializable

@Serializable
internal data class AppleOfflineCollection(val item: Item, val trackIds: List<String>)

class BellPendingDownload internal constructor(
    val itemId: String,
    val title: String,
    val receivedBytes: Long,
    val expectedBytes: Long,
)
