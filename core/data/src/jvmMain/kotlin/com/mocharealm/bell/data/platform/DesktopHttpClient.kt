// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.platform

import com.mocharealm.bell.data.network.configureClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO

fun desktopClient() = HttpClient(CIO) { configureClient(this) }
