// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.subsonic

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.PlaybackQueueEntry
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.RemotePlaybackDevice
import com.mocharealm.bell.domain.repository.RemotePlaybackPosition
import com.mocharealm.bell.domain.repository.RemotePlaybackRepository
import com.mocharealm.bell.domain.repository.RemoteQueueMode
import com.mocharealm.bell.domain.repository.RemoteTransport

internal class SubsonicRemotePlaybackRepository(private val api: SubsonicApi) :
    RemotePlaybackRepository {
    override suspend fun playbackDevices(session: Session): List<RemotePlaybackDevice> {
        val status = api.jukebox(session, "get") ?: return emptyList()
        return listOf(
            RemotePlaybackDevice(
                id = jukeboxId,
                deviceId = jukeboxId,
                name = session.serverName.ifBlank { "Jukebox" },
                client = "Jukebox",
                controllable = true,
                mediaTypes = listOf("Audio"),
                item = status.entry.getOrNull(status.currentIndex)?.toItem(),
                playback =
                    RemotePlaybackPosition(
                        ticks =
                            status.position.coerceIn(0, Long.MAX_VALUE / 10_000_000) * 10_000_000,
                        paused = !status.playing,
                        canSeek = true,
                        volume = status.gain?.let { (it * 100).toInt().coerceIn(0, 100) },
                    ),
                queue =
                    status.entry.mapIndexed { index, song ->
                        PlaybackQueueEntry(song.id, index.toString())
                    },
                playingEntryId = status.currentIndex.takeIf { it >= 0 }?.toString(),
                commands = listOf("SetVolume"),
            )
        )
    }

    override suspend fun playOnDevice(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Play,
    ) {
        require(deviceId == jukeboxId)
        if (command.ids.isEmpty()) return
        when (command.mode) {
            RemoteQueueMode.PlayNow -> {
                require(command.index in command.ids.indices)
                api.jukebox(session, "set", ids = command.ids)
                skip(session, command.index, command.positionMs)
                api.jukebox(session, "start")
            }
            RemoteQueueMode.PlayLast -> api.jukebox(session, "add", ids = command.ids)
            RemoteQueueMode.PlayNext -> {
                val state = requireNotNull(api.jukebox(session, "get"))
                val ids = state.entry.map { it.id }.toMutableList()
                ids.addAll((state.currentIndex + 1).coerceIn(0, ids.size), command.ids)
                api.jukebox(session, "set", ids = ids)
            }
        }
    }

    override suspend fun controlDevice(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Transport,
    ) {
        require(deviceId == jukeboxId)
        when (command.action) {
            RemoteTransport.Pause,
            RemoteTransport.Stop -> api.jukebox(session, "stop")
            RemoteTransport.Unpause -> api.jukebox(session, "start")
            else -> {
                val state = requireNotNull(api.jukebox(session, "get"))
                when (command.action) {
                    RemoteTransport.PlayPause ->
                        api.jukebox(session, if (state.playing) "stop" else "start")
                    RemoteTransport.NextTrack ->
                        if (state.currentIndex + 1 in state.entry.indices)
                            skip(session, state.currentIndex + 1)
                    RemoteTransport.PreviousTrack ->
                        if (state.currentIndex - 1 in state.entry.indices)
                            skip(session, state.currentIndex - 1)
                    RemoteTransport.Seek ->
                        if (state.currentIndex in state.entry.indices)
                            skip(session, state.currentIndex, command.positionMs ?: 0)
                    else -> Unit
                }
            }
        }
    }

    override suspend fun setVolume(session: Session, deviceId: String, percent: Int) {
        require(deviceId == jukeboxId)
        api.jukebox(
            session,
            "setGain",
            mapOf("gain" to (percent.coerceIn(0, 100) / 100.0).toString()),
        )
    }

    override suspend fun jumpToQueueEntry(session: Session, deviceId: String, entryId: String) {
        require(deviceId == jukeboxId)
        val index = entryId.toInt()
        require(index >= 0)
        skip(session, index)
    }

    override suspend fun selectOutput(session: Session, deviceId: String) {
        require(deviceId == jukeboxId)
    }

    override suspend fun handoff(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Handoff,
    ) {
        error("Subsonic Jukebox does not support Bell handoff")
    }

    private suspend fun skip(session: Session, index: Int, positionMs: Long = 0) {
        api.jukebox(
            session,
            "skip",
            mapOf(
                "index" to index.toString(),
                "offset" to (positionMs.coerceAtLeast(0) / 1_000).toString(),
            ),
        )
    }

    private companion object {
        const val jukeboxId = "subsonic-jukebox"
    }
}
