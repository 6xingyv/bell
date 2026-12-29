// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ios

import com.mocharealm.bell.data.network.configureClient
import com.mocharealm.bell.data.network.createServerApi
import com.mocharealm.bell.data.network.repositories
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.RemoteTransport
import com.mocharealm.bell.domain.repository.sameRemotePlaybackOwner
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Independent extension process transport: no BellCoreClient, saved-account
 * store, playback engine, discovery loop, audio session or capability changes.
 * Only the current route grant read from the signed shared Keychain is used.
 */
class BellRemoteExtensionTransport {
    private val serial = Mutex()
    private val client = HttpClient(Darwin) {
        configureClient(this)
        followRedirects = false
    }
    private val repository = createServerApi(client, deviceName = { "Bell" },
        platformName = "iOS", supportsBellHandoff = { false }).repositories().syncPlay

    /**
     * Authorization must be re-read by the calling extension immediately
     * before sending; route and occurrence come from the captured grant.
     * Never return native exception details, URLs, or credentials to the OS.
     */
    suspend fun dispatch(sessionJson: String, deviceId: String, itemId: String,
        entryId: String?, command: String, positionMs: Long, volumePercent: Int,
        isAuthorized: () -> Boolean): Boolean = serial.withLock {
        try {
            withTimeoutOrNull(10_000L) {
                if (!isAuthorized()) return@withTimeoutOrNull false
                val owner = appleJson.decodeFromString<Session>(sessionJson)
                if (owner.user.id.isBlank() || owner.token.isBlank() ||
                    deviceId.isBlank() || itemId.isBlank()) return@withTimeoutOrNull false
                val target = repository.playbackDevices(owner).singleOrNull { it.id == deviceId }
                    ?: return@withTimeoutOrNull false
                if (!target.active || !target.reachable || !target.controllable ||
                    target.deviceId == owner.deviceId || target.item?.id != itemId ||
                    target.item?.type != "Audio" || target.playingEntryId != entryId) return@withTimeoutOrNull false
                val playback = target.playback ?: return@withTimeoutOrNull false
                if (owner.protocol in setOf(ServerProtocol.Jellyfin, ServerProtocol.Emby) &&
                    !sameRemotePlaybackOwner(owner.user.id, target.ownerUserId))
                    return@withTimeoutOrNull false

                if (command == "SetVolume") {
                    if ("SetVolume" !in target.commands || volumePercent !in 0..100 ||
                        !isAuthorized()) return@withTimeoutOrNull false
                    repository.setVolume(owner, target.id, volumePercent)
                } else {
                    val action = RemoteTransport.entries.firstOrNull { it.name == command }
                        ?: return@withTimeoutOrNull false
                    if (action !in setOf(RemoteTransport.Pause, RemoteTransport.Unpause,
                            RemoteTransport.NextTrack, RemoteTransport.PreviousTrack, RemoteTransport.Seek))
                        return@withTimeoutOrNull false
                    if (action == RemoteTransport.Seek &&
                        (!playback.canSeek || positionMs < 0L)) return@withTimeoutOrNull false
                    if (!isAuthorized()) return@withTimeoutOrNull false
                    repository.controlDevice(owner, target.id, RemotePlaybackCommand.Transport(action,
                        positionMs.takeIf { action == RemoteTransport.Seek }))
                }
                true
            } ?: false
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        }
    }

    fun close() { client.close() }
}
