// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.mediabrowser

import com.mocharealm.bell.domain.repository.RemoteHandoffOptions
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.RemoteQueueMode
import com.mocharealm.bell.domain.repository.RemoteTransport
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

internal fun Long.toRemoteTicks() = coerceIn(0, Long.MAX_VALUE / 10_000) * 10_000

internal fun decodeRemotePlayback(message: JsonObject): RemotePlaybackCommand? {
    val data = message["Data"] as? JsonObject ?: return null
    fun text(key: String) = (data[key] as? JsonPrimitive)?.contentOrNull
    fun millis(key: String) =
        (data[key] as? JsonPrimitive)?.longOrNull?.coerceAtLeast(0)?.div(10_000)
    return when ((message["MessageType"] as? JsonPrimitive)?.contentOrNull) {
        "GeneralCommand" -> {
            val args = data["Arguments"] as? JsonObject ?: return null
            if (text("Name") == "SetVolume") {
                return (args["Volume"] as? JsonPrimitive)
                    ?.intOrNull
                    ?.takeIf { it in 0..100 }
                    ?.let { RemotePlaybackCommand.SetVolume(it) }
            }
            if (text("Name") != "PlayMediaSource") return null
            if ((args["BellSelectOutput"] as? JsonPrimitive)?.contentOrNull == "true")
                return RemotePlaybackCommand.SelectOutput
            (args["BellQueueEntryId"] as? JsonPrimitive)
                ?.contentOrNull
                ?.takeIf { it.length in 1..100 }
                ?.let {
                    return RemotePlaybackCommand.JumpToQueueEntry(it)
                }
            val id =
                (args["BellHandoffId"] as? JsonPrimitive)?.contentOrNull?.takeIf {
                    it.length in 1..64
                } ?: return null
            when ((args["BellHandoffAction"] as? JsonPrimitive)?.contentOrNull) {
                "Begin" -> {
                    val ids =
                        (args["BellQueue"] as? JsonPrimitive)
                            ?.contentOrNull
                            ?.split(',')
                            ?.filter(String::isNotBlank)
                            .orEmpty()
                    val index = (args["BellIndex"] as? JsonPrimitive)?.intOrNull ?: return null
                    if (index !in ids.indices) return null
                    val position =
                        (args["BellPositionMs"] as? JsonPrimitive)?.longOrNull?.coerceAtLeast(0L)
                            ?: 0L
                    RemotePlaybackCommand.Handoff(
                        id,
                        restore = false,
                        RemotePlaybackCommand.Play(ids, RemoteQueueMode.PlayNow, index, position),
                        options =
                            (args["BellAutoPlay"] as? JsonPrimitive)?.booleanOrNull?.let { autoPlay
                                ->
                                RemoteHandoffOptions(
                                    autoPlay,
                                    (args["BellRepeat"] as? JsonPrimitive)?.booleanOrNull == true,
                                    (args["BellRepeatOne"] as? JsonPrimitive)?.booleanOrNull ==
                                        true,
                                )
                            },
                    )
                }
                "Restore" -> RemotePlaybackCommand.Handoff(id, restore = true)
                else -> null
            }
        }
        "Play" -> {
            val ids =
                (data["ItemIds"] as? JsonArray)
                    ?.mapNotNull {
                        (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
                    }
                    .orEmpty()
            if (ids.isEmpty()) return null
            val mode =
                RemoteQueueMode.entries.find { it.name == text("PlayCommand") } ?: return null
            RemotePlaybackCommand.Play(
                ids,
                mode,
                (data["StartIndex"] as? JsonPrimitive)?.intOrNull?.coerceIn(ids.indices) ?: 0,
                millis("StartPositionTicks") ?: 0,
            )
        }
        "Playstate",
        "PlayState" -> {
            val action = RemoteTransport.entries.find { it.name == text("Command") } ?: return null
            val position = millis("SeekPositionTicks")
            if (action == RemoteTransport.Seek && position == null) return null
            RemotePlaybackCommand.Transport(action, position)
        }
        else -> null
    }
}
