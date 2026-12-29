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
    suspend fun users(session: Session): List<User> = emptyList()

    suspend fun groups(session: Session): List<ListeningGroup> = emptyList()

    suspend fun serverTime(session: Session): SyncPlayServerTime? = null

    suspend fun request(session: Session, request: SyncPlayRequest): SyncPlayResponse =
        SyncPlayResponse()

    fun events(session: Session): Flow<SyncPlayEvent> = emptyFlow()

    suspend fun playbackDevices(session: Session): List<RemotePlaybackDevice> = emptyList()

    suspend fun overlapSelfSessionId(session: Session): String? = null

    suspend fun sendOverlap(session: Session, deviceId: String, message: RemoteOverlapMessage): Unit =
        unavailableRemotePlayback()

    suspend fun playOnDevice(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Play,
    ): Unit = unavailableRemotePlayback()

    suspend fun controlDevice(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Transport,
    ): Unit = unavailableRemotePlayback()

    suspend fun handoff(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Handoff,
    ): Unit = unavailableRemotePlayback()

    suspend fun setVolume(session: Session, deviceId: String, percent: Int): Unit =
        unavailableRemotePlayback()

    suspend fun jumpToQueueEntry(session: Session, deviceId: String, entryId: String): Unit =
        unavailableRemotePlayback()

    suspend fun selectOutput(session: Session, deviceId: String): Unit = unavailableRemotePlayback()

    suspend fun followHandoff(session: Session, signal: RemoteFollowSignal): Unit = unavailableRemotePlayback()
}

object NoopSyncPlayRepository : SyncPlayRepository

private fun unavailableRemotePlayback(): Nothing = error("Remote playback unavailable")
