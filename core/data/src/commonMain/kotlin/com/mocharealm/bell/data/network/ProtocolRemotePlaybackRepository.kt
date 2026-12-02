// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network

import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.RemotePlaybackRepository

internal class ProtocolRemotePlaybackRepository(
    private val mediaBrowser: RemotePlaybackRepository,
    private val plex: RemotePlaybackRepository,
    private val subsonic: RemotePlaybackRepository,
) : RemotePlaybackRepository {
    private fun forSession(session: Session) =
        when (session.protocol) {
            ServerProtocol.Jellyfin,
            ServerProtocol.Emby -> mediaBrowser
            ServerProtocol.Plex -> plex
            ServerProtocol.Subsonic -> subsonic
        }

    override suspend fun playbackDevices(session: Session) =
        forSession(session).playbackDevices(session)

    override suspend fun playOnDevice(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Play,
    ) = forSession(session).playOnDevice(session, deviceId, command)

    override suspend fun controlDevice(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Transport,
    ) = forSession(session).controlDevice(session, deviceId, command)

    override suspend fun handoff(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Handoff,
    ) = forSession(session).handoff(session, deviceId, command)

    override suspend fun setVolume(session: Session, deviceId: String, percent: Int) =
        forSession(session).setVolume(session, deviceId, percent)

    override suspend fun jumpToQueueEntry(session: Session, deviceId: String, entryId: String) =
        forSession(session).jumpToQueueEntry(session, deviceId, entryId)

    override suspend fun selectOutput(session: Session, deviceId: String) =
        forSession(session).selectOutput(session, deviceId)
}
