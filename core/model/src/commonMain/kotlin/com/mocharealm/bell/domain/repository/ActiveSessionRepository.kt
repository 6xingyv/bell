// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.repository

import com.mocharealm.bell.domain.model.Session
import kotlinx.coroutines.flow.StateFlow

/** The app's current authenticated account, independent from feature and screen state. */
interface ActiveSessionRepository {
    val current: StateFlow<Session?>

    fun setCurrent(session: Session?)
}
