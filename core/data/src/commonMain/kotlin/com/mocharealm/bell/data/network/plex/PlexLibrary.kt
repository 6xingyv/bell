// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.plex

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.Session
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal class PlexLibrary(private val api: PlexApi, private val session: Session) {
    suspend fun name(): String {
        val container =
            api.request(session, "/").body<JsonObject>()["MediaContainer"] as? JsonObject
        return (container?.get("friendlyName") as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank {
            session.serverName
        }
    }

    suspend fun item(id: String): Item? =
        try {
            api.metadata(session, id.encodeURLPathPart())?.toItem()
        } catch (error: ClientRequestException) {
            if (error.response.status == HttpStatusCode.NotFound) null else throw error
        }

    suspend fun search(term: String, favorites: Boolean): List<Item> =
        api.search(session, term)
            .filter {
                it.type in musicTypes && (!favorites || it.userData.favorite)
            }
            .distinctBy(Item::id)

    suspend fun items(
        types: String,
        parent: String? = null,
        term: String? = null,
        favorites: Boolean = false,
    ): List<Item> {
        val requested = types.split(',').toSet()
        val entries =
            when {
                !term.isNullOrBlank() -> search(term, favorites)
                parent != null -> page("/library/metadata/${parent.encodeURLPathPart()}/children")
                else ->
                    buildList {
                        val codes = requested.mapNotNull(musicTypes::get)
                        if (codes.isNotEmpty()) {
                            for (section in api.sections(session).filter { it.type == "artist" }) {
                                for (code in codes) {
                                    addAll(
                                        page(
                                            "/library/sections/${section.key.encodeURLPathPart()}/all",
                                            mapOf("type" to code.toString()),
                                        )
                                    )
                                }
                            }
                        }
                        if ("Playlist" in requested)
                            addAll(page("/playlists", mapOf("playlistType" to "audio")))
                    }
            }
        return entries
            .filter { it.type in requested && (!favorites || it.userData.favorite) }
            .distinctBy(Item::id)
    }

    suspend fun query(
        types: String,
        sort: String,
        descending: Boolean,
        limit: Int,
        extra: Map<String, String>,
    ): List<Item> {
        extra["Ids"]?.let {
            return it.split(',').mapNotNull { id -> item(id) }
        }
        val artist = extra["ArtistIds"]?.encodeURLPathPart()
        val entries =
            when {
                artist != null && types == "Audio" ->
                    page("/library/metadata/$artist/allLeaves").filter { it.type == "Audio" }
                artist != null && types == "MusicAlbum" -> items(types, parent = artist)
                else ->
                    items(
                        types,
                        extra["ParentId"],
                        extra["SearchTerm"],
                        extra["Filters"] == "IsFavorite",
                    )
            }
        val filtered =
            extra["GenreIds"]?.let { genre ->
                entries.filter { it.genres.any { tag -> tag.equals(genre, ignoreCase = true) } }
            } ?: entries
        val sorted =
            when (sort) {
                "DateCreated" -> filtered.sortedBy(Item::created)
                "DatePlayed" -> filtered.sortedBy { it.userData.lastPlayed }
                "PlayCount" -> filtered.sortedBy { it.userData.playCount }
                "ProductionYear",
                "PremiereDate" -> filtered.sortedBy(Item::year)
                "ParentIndexNumber,IndexNumber,SortName" -> filtered
                else -> filtered.sortedBy { it.name.lowercase() }
            }
        return (if (descending) sorted.asReversed() else sorted).take(limit)
    }

    suspend fun genres(): List<Item> =
        items("MusicAlbum,Audio")
            .flatMap(Item::genres)
            .filter(String::isNotBlank)
            .distinct()
            .sortedBy { it.lowercase() }
            .map { Item(id = it, name = it, type = "MusicGenre") }

    suspend fun mix(seed: String): List<Item> {
        val seedItem = item(seed) ?: return emptyList()
        val genres =
            seedItem.genres.toSet().ifEmpty {
                seedItem.albumId?.let { item(it)?.genres?.toSet() }.orEmpty()
            }
        return items("Audio")
            .filter { candidate ->
                candidate.id != seed &&
                    (candidate.genres.any(genres::contains) ||
                        candidate.albumArtist != null &&
                            candidate.albumArtist == seedItem.albumArtist)
            }
            .shuffled()
            .take(30)
    }

    suspend fun lyrics(id: String): LyricDocument {
        val media = api.metadata(session, id.encodeURLPathPart()) ?: return LyricDocument()
        val tracks =
            media.Media.flatMap { it.Part }
                .flatMap { it.Stream }
                .distinctBy { it.key }
                .mapNotNull { stream ->
                    val key =
                        stream.key?.takeIf { it.startsWith("/library/streams/") }
                            ?: return@mapNotNull null
                    val formats =
                        listOf(
                            stream.format,
                            stream.codec,
                            key.substringBefore('?').substringAfterLast('.'),
                        )
                    if (stream.streamType != 4 && formats.none { it.equals("lrc", true) })
                        return@mapNotNull null
                    try {
                        parsePlexLyrics(api.request(session, key).bodyAsText(), stream.languageCode)
                            .takeIf { it.lines.isNotEmpty() }
                    } catch (error: ClientRequestException) {
                        if (error.response.status != HttpStatusCode.NotFound) throw error
                        null
                    }
                }
        return LyricDocument(tracks = tracks)
    }

    suspend fun setPlaylistCover(id: String, jpeg: ByteArray) = api.uploadPoster(session, id, jpeg)

    suspend fun playlistTracks(id: String) = page("/playlists/${id.encodeURLPathPart()}/items")

    suspend fun addToPlaylist(id: String, ids: List<String>) {
        if (ids.isEmpty()) return
        api.request(
            session,
            "/playlists/${id.encodeURLPathPart()}/items",
            mapOf("uri" to mediaUri(ids)),
            HttpMethod.Put,
        )
    }

    suspend fun createPlaylist(name: String, ids: List<String>): String =
        api.request(
                session,
                "/playlists",
                mapOf(
                    "title" to name,
                    "type" to "audio",
                    "smart" to "0",
                    "uri" to mediaUri(ids),
                ),
                HttpMethod.Post,
            )
            .body<PlexItemsResponse>()
            .mediaContainer
            .Metadata
            .first()
            .ratingKey

    suspend fun renamePlaylist(id: String, name: String) {
        api.request(
            session,
            "/playlists/${id.encodeURLPathPart()}",
            mapOf("title" to name),
            HttpMethod.Put,
        )
    }

    suspend fun deletePlaylist(id: String) {
        api.request(session, "/playlists/${id.encodeURLPathPart()}", method = HttpMethod.Delete)
    }

    fun mediaUri(ids: List<String>): String =
        "server://${session.serverId}/com.plexapp.plugins.library/library/metadata/" +
            ids.joinToString(",") { it.encodeURLPathPart() }

    suspend fun stream(id: String) = api.streamUrl(session, id.encodeURLPathPart())

    fun artwork(item: Item, backdrop: Boolean = false) = api.artworkUrl(session, item, backdrop)

    suspend fun favorite(id: String, value: Boolean) {
        api.request(
            session,
            "/:/rate",
            mapOf(
                "key" to id,
                "identifier" to "com.plexapp.plugins.library",
                "rating" to if (value) "10" else "-1",
            ),
            HttpMethod.Put,
        )
    }

    suspend fun report(event: String, item: Item, position: Long, paused: Boolean) {
        val state =
            when {
                event == "/Stopped" -> "stopped"
                paused -> "paused"
                else -> "playing"
            }
        api.request(
            session,
            "/:/timeline",
            mapOf(
                "key" to "/library/metadata/${item.id}",
                "ratingKey" to item.id,
                "state" to state,
                "time" to position.toString(),
                "duration" to (item.ticks / 10_000).toString(),
            ),
            HttpMethod.Post,
        )
    }

    private suspend fun page(
        path: String,
        parameters: Map<String, String> = emptyMap(),
    ): List<Item> {
        val result = mutableListOf<Item>()
        var offset = 0
        val pageSize = 200
        while (true) {
            val container =
                api.request(
                        session,
                        path,
                        parameters,
                        headers =
                            mapOf(
                                "X-Plex-Container-Start" to offset.toString(),
                                "X-Plex-Container-Size" to pageSize.toString(),
                            ),
                    )
                    .body<PlexItemsResponse>()
                    .mediaContainer
            val entries =
                container.Metadata.ifEmpty { container.Directory }.map(PlexMetadata::toItem)
            if (entries.isEmpty() || offset > 0 && entries == result.take(pageSize)) break
            result += entries
            offset += entries.size
            if (offset >= (container.totalSize ?: Int.MAX_VALUE) || entries.size < pageSize) break
        }
        return result
    }

    private companion object {
        val musicTypes = mapOf("MusicArtist" to 8, "MusicAlbum" to 9, "Audio" to 10)
    }
}
