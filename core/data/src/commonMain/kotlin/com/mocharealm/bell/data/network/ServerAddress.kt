// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network

import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.musicRequire
import io.ktor.http.URLProtocol
import io.ktor.http.Url

internal fun normalizeServerAddress(value: String): String {
    val url = Url(value.trim().let { if ("://" in it) it else "http://$it" })
    musicRequire(
        url.protocol == URLProtocol.HTTP || url.protocol == URLProtocol.HTTPS,
        MusicErrorKind.InvalidServerScheme,
    )
    musicRequire(
        url.host.isNotBlank() &&
            url.user.isNullOrBlank() &&
            url.password.isNullOrBlank() &&
            url.parameters.isEmpty() &&
            url.fragment.isEmpty(),
        MusicErrorKind.InvalidServer,
    )
    return url.toString().trimEnd('/')
}
