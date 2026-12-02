// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.plex

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.PlaybackQueueEntry
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.RemotePlaybackDevice
import com.mocharealm.bell.domain.repository.RemotePlaybackPosition
import com.mocharealm.bell.domain.repository.RemotePlaybackRepository
import com.mocharealm.bell.domain.repository.RemoteQueueMode
import com.mocharealm.bell.domain.repository.RemoteTransport
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

internal class PlexRemotePlaybackRepository(private val api: (Session) -> PlexApi) :
    RemotePlaybackRepository {
    private val commandId = MutableStateFlow(0L)

    override suspend fun playbackDevices(session: Session): List<RemotePlaybackDevice> {
        val clients = container(session, "/clients").objects("Server")
        val observed = sessions(session)
        return clients.mapNotNull { client ->
            val id =
                client.text("machineIdentifier")?.takeIf(String::isNotBlank)
                    ?: return@mapNotNull null
            if (
                id == session.deviceId ||
                    client.text("protocolCapabilities")?.split(',')?.none {
                        it.trim() == "playback"
                    } != false
            )
                return@mapNotNull null
            val active = observed.firstOrNull {
                it.text("type") == "track" &&
                    (it["Player"] as? JsonObject)?.text("machineIdentifier") == id
            }
            val player = active?.get("Player") as? JsonObject
            val queueId = active?.text("playQueueID")
            val queue = if (queueId == null) emptyList() else queue(session, queueId)
            RemotePlaybackDevice(
                id = id,
                deviceId = id,
                name = client.text("name").orEmpty(),
                client = client.text("product").orEmpty(),
                controllable = true,
                mediaTypes = listOf("Audio"),
                item = active?.let { wireItem(it) },
                playback =
                    active?.let {
                        RemotePlaybackPosition(
                            ticks = (it["viewOffset"] as? JsonPrimitive)?.longOrNull?.times(10_000),
                            paused = player?.text("state") == "paused",
                            canSeek = true,
                            volume = player?.text("volume")?.toIntOrNull(),
                        )
                    },
                queue = queue,
                playingEntryId = active?.text("playQueueItemID"),
                commands = listOf("SetVolume"),
            )
        }
    }

    override suspend fun playOnDevice(
        session: Session,
        device: String,
        request: RemotePlaybackCommand.Play,
    ) {
        if (request.ids.isEmpty()) return
        val uri = PlexLibrary(api(session), session).mediaUri(request.ids)
        if (request.mode != RemoteQueueMode.PlayNow) {
            val queueId =
                sessions(session)
                    .firstOrNull {
                        (it["Player"] as? JsonObject)?.text("machineIdentifier") == device &&
                            it.text("type") == "track"
                    }
                    ?.text("playQueueID")
            requireNotNull(queueId)
            api(session)
                .request(
                    session,
                    "/playQueues/${queueId.encodeURLPathPart()}",
                    mapOf(
                        "uri" to uri,
                        "next" to if (request.mode == RemoteQueueMode.PlayNext) "1" else "0",
                    ),
                    HttpMethod.Put,
                )
            return
        }
        val chosen = request.ids.getOrNull(request.index) ?: return
        val key = "/library/metadata/${chosen.encodeURLPathPart()}"
        val credential =
            api(session)
                .request(
                    session,
                    "/security/token",
                    mapOf("type" to "delegation", "scope" to "all"),
                    HttpMethod.Post,
                )
                .body<JsonObject>()["MediaContainer"]
                as? JsonObject
        val token = requireNotNull(credential?.text("token"))
        val queue =
            api(session)
                .request(
                    session,
                    "/playQueues",
                    mapOf(
                        "type" to "audio",
                        "uri" to uri,
                        "key" to key,
                    ),
                    HttpMethod.Post,
                )
                .body<JsonObject>()["MediaContainer"]
                as? JsonObject
        val queueId = requireNotNull(queue?.text("playQueueID"))
        val address = Url(session.server)
        command(
            session,
            device,
            "playMedia",
            mapOf(
                "key" to key,
                "offset" to request.positionMs.coerceAtLeast(0).toString(),
                "machineIdentifier" to session.serverId,
                "address" to address.host,
                "port" to address.port.toString(),
                "protocol" to address.protocol.name,
                "containerKey" to "/playQueues/$queueId",
                "token" to token,
            ),
        )
    }

    override suspend fun controlDevice(
        session: Session,
        device: String,
        request: RemotePlaybackCommand.Transport,
    ) {
        val action =
            when (request.action) {
                RemoteTransport.Pause -> "pause"
                RemoteTransport.Unpause -> "play"
                RemoteTransport.PlayPause -> {
                    val current = playbackDevices(session).firstOrNull { it.id == device }
                    if (current?.playback?.paused == true) "play" else "pause"
                }
                RemoteTransport.Stop -> "stop"
                RemoteTransport.NextTrack -> "skipNext"
                RemoteTransport.PreviousTrack -> "skipPrevious"
                RemoteTransport.Seek -> "seekTo"
            }
        val params =
            if (request.action == RemoteTransport.Seek)
                mapOf("offset" to (request.positionMs ?: 0).coerceAtLeast(0).toString())
            else emptyMap()
        command(session, device, action, params)
    }

    override suspend fun setVolume(session: Session, device: String, percent: Int) {
        command(
            session,
            device,
            "setParameters",
            mapOf("volume" to percent.coerceIn(0, 100).toString()),
        )
    }

    override suspend fun selectOutput(session: Session, deviceId: String) = Unit

    override suspend fun handoff(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Handoff,
    ) {
        error("Plex Companion does not support Bell handoff")
    }

    override suspend fun jumpToQueueEntry(session: Session, deviceId: String, entryId: String) {
        val queue = playbackDevices(session).firstOrNull { it.id == deviceId }?.queue.orEmpty()
        val track = requireNotNull(queue.firstOrNull { it.entryId == entryId })
        command(
            session,
            deviceId,
            "skipTo",
            mapOf("key" to "/library/metadata/${track.id.encodeURLPathPart()}"),
        )
    }

    private suspend fun sessions(session: Session): List<JsonObject> =
        try {
            container(session, "/status/sessions").objects("Metadata").filter {
                val user = it["User"] as? JsonObject
                user?.text("id") == session.user.id
            }
        } catch (error: ClientRequestException) {
            if (
                error.response.status !in
                    listOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden)
            )
                throw error
            emptyList()
        }

    private suspend fun command(
        session: Session,
        device: String,
        action: String,
        params: Map<String, String>,
    ) {
        api(session)
            .request(
                session,
                "/player/playback/$action",
                params +
                    mapOf(
                        "type" to "music",
                        "commandID" to commandId.updateAndGet { it + 1 }.toString(),
                    ),
                headers = mapOf("X-Plex-Target-Client-Identifier" to device),
            )
    }

    private suspend fun queue(session: Session, id: String): List<PlaybackQueueEntry> =
        try {
            container(session, "/playQueues/${id.encodeURLPathPart()}")
                .objects("Metadata")
                .mapNotNull {
                    val ratingKey = it.text("ratingKey") ?: return@mapNotNull null
                    PlaybackQueueEntry(ratingKey, it.text("playQueueItemID"))
                }
        } catch (error: ClientRequestException) {
            if (error.response.status != HttpStatusCode.NotFound) throw error
            emptyList()
        }

    private suspend fun container(session: Session, path: String): JsonObject =
        api(session).request(session, path).body<JsonObject>()["MediaContainer"] as? JsonObject
            ?: JsonObject(emptyMap())

    private fun wireItem(value: JsonObject) =
        com.mocharealm.bell.data.network.wireJson
            .decodeFromJsonElement(PlexMetadata.serializer(), value)
            .toItem()

    private fun JsonObject.objects(key: String) =
        (get(key) as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
}
