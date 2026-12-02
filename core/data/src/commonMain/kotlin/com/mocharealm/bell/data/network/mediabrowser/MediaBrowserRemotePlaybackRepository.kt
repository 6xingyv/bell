// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.mediabrowser

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.RemotePlaybackDevice
import com.mocharealm.bell.domain.repository.RemotePlaybackRepository
import com.mocharealm.bell.domain.repository.RemoteQueueMode
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import io.ktor.http.contentType
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class MediaBrowserRemotePlaybackRepository(
    private val client: HttpClient,
    private val authorize: (HttpRequestBuilder, Session) -> Unit,
) : RemotePlaybackRepository {
    override suspend fun playbackDevices(session: Session): List<RemotePlaybackDevice> =
        client
            .get("${session.server}/Sessions") {
                authorize(this, session)
                parameter("controllableByUserId", session.user.id)
            }
            .body<List<RemotePlaybackDevice>>()
            .filter {
                it.id.isNotBlank() &&
                    it.deviceId != session.deviceId &&
                    it.active &&
                    it.reachable &&
                    it.controllable &&
                    it.mediaTypes.any { type -> type.equals("Audio", ignoreCase = true) }
            }

    override suspend fun playOnDevice(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Play,
    ) {
        client.post(
            URLBuilder(session.server)
                .apply {
                    appendPathSegments("Sessions", deviceId, "Playing")
                }
                .buildString()
        ) {
            authorize(this, session)
            parameter("playCommand", command.mode.name)
            parameter("itemIds", command.ids.joinToString(","))
            if (command.mode == RemoteQueueMode.PlayNow) {
                parameter("startIndex", command.index)
                parameter("startPositionTicks", command.positionMs.toRemoteTicks())
            }
        }
    }

    override suspend fun controlDevice(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Transport,
    ) {
        client.post(
            URLBuilder(session.server)
                .apply {
                    appendPathSegments("Sessions", deviceId, "Playing", command.action.name)
                }
                .buildString()
        ) {
            authorize(this, session)
            command.positionMs?.let { parameter("seekPositionTicks", it.toRemoteTicks()) }
        }
    }

    override suspend fun handoff(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Handoff,
    ) {
        generalPlaybackCommand(
            session,
            deviceId,
            "PlayMediaSource",
            buildJsonObject {
                put("BellHandoffId", command.id)
                put("BellHandoffAction", if (command.restore) "Restore" else "Begin")
                command.play?.let {
                    put("BellQueue", it.ids.joinToString(","))
                    put("BellIndex", it.index.toString())
                    put("BellPositionMs", it.positionMs.toString())
                }
                command.options?.let {
                    put("BellAutoPlay", it.autoPlay.toString())
                    put("BellRepeat", it.repeat.toString())
                    put("BellRepeatOne", it.repeatOne.toString())
                }
            },
        )
    }

    override suspend fun setVolume(session: Session, deviceId: String, percent: Int) {
        generalPlaybackCommand(
            session,
            deviceId,
            "SetVolume",
            buildJsonObject {
                put("Volume", percent.coerceIn(0, 100).toString())
            },
        )
    }

    override suspend fun jumpToQueueEntry(session: Session, deviceId: String, entryId: String) {
        generalPlaybackCommand(
            session,
            deviceId,
            "PlayMediaSource",
            buildJsonObject {
                put("BellQueueEntryId", entryId)
            },
        )
    }

    override suspend fun selectOutput(session: Session, deviceId: String) {
        generalPlaybackCommand(
            session,
            deviceId,
            "PlayMediaSource",
            buildJsonObject {
                put("BellSelectOutput", "true")
            },
        )
    }

    private suspend fun generalPlaybackCommand(
        session: Session,
        deviceId: String,
        name: String,
        args: JsonObject,
    ) {
        client.post(
            URLBuilder(session.server)
                .apply {
                    appendPathSegments("Sessions", deviceId, "Command")
                }
                .buildString()
        ) {
            authorize(this, session)
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("Name", name)
                    put("Arguments", args)
                }
            )
        }
    }
}
