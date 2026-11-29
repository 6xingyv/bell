// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.repository

import com.mocharealm.bell.domain.model.ListeningGroup
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SyncPlayEvent
import com.mocharealm.bell.domain.model.SyncPlayRequest
import com.mocharealm.bell.domain.model.SyncPlayResponse
import com.mocharealm.bell.domain.model.SyncPlayServerTime
import com.mocharealm.bell.domain.model.User
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

interface SyncPlayRepository {
    suspend fun users(session: Session): List<User>

    suspend fun groups(session: Session): List<ListeningGroup>

    suspend fun serverTime(session: Session): SyncPlayServerTime?

    suspend fun request(session: Session, request: SyncPlayRequest): SyncPlayResponse

    fun events(session: Session): Flow<SyncPlayEvent>
}

object NoopSyncPlayRepository : SyncPlayRepository {
    override suspend fun users(session: Session): List<User> = emptyList()

    override suspend fun groups(session: Session): List<ListeningGroup> = emptyList()

    override suspend fun serverTime(session: Session): SyncPlayServerTime? = null

    override suspend fun request(session: Session, request: SyncPlayRequest) = SyncPlayResponse()

    override fun events(session: Session): Flow<SyncPlayEvent> = emptyFlow()
}
