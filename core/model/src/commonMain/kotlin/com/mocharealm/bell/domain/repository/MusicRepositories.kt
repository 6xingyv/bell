// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.repository

import com.mocharealm.bell.domain.model.AccountDevice
import com.mocharealm.bell.domain.model.ArtworkImageType
import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.CreditDocument
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LibraryPreferenceKey
import com.mocharealm.bell.domain.model.LibraryPreferences
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.PlaylistInfo
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.UserProfile

interface AccountRepository {
    suspend fun login(server: String, username: String, password: String, deviceId: String): Session

    suspend fun detectServerProtocol(server: String): ServerProtocol? = null

    suspend fun login(
        server: String,
        username: String,
        password: String,
        deviceId: String,
        protocol: ServerProtocol?,
    ): Session = login(server, username, password, deviceId)

    suspend fun authorizePlex(
        server: String,
        deviceId: String,
        openBrowser: (String) -> Unit,
    ): Session = error("Plex sign-in unavailable")

    suspend fun supportsQuickConnect(session: Session): Boolean = false

    suspend fun serverName(session: Session): String

    suspend fun profile(session: Session): UserProfile

    fun avatar(session: Session, tag: String?): String

    suspend fun quickConnectEnabled(session: Session): Boolean = error("Quick Connect unavailable")

    suspend fun authorizeQuickConnect(session: Session, code: String): Boolean =
        error("Quick Connect unavailable")

    suspend fun listDevices(session: Session): List<AccountDevice> =
        error("Device management unavailable")

    suspend fun removeDevice(session: Session, id: String): Unit =
        error("Device management unavailable")

    suspend fun updatePassword(session: Session, current: String, replacement: String): Unit =
        error("Password management unavailable")

    suspend fun updateAvatar(session: Session, jpeg: ByteArray): Unit =
        error("Avatar upload unavailable")

    suspend fun changeServerAddress(session: Session, address: String): Session =
        error("Server address changes unavailable")
}

interface CatalogRepository {
    suspend fun credits(session: Session, id: String): CreditDocument?

    suspend fun items(
        session: Session,
        type: String,
        parent: String? = null,
        search: String? = null,
        favorites: Boolean = false,
    ): List<Item>

    suspend fun query(
        session: Session,
        type: String,
        sort: String = "SortName",
        descending: Boolean = false,
        limit: Int = 24,
        extra: Map<String, String> = emptyMap(),
    ): List<Item>

    suspend fun recommendations(session: Session): List<Item>

    suspend fun genres(session: Session): List<Item>

    suspend fun mix(session: Session, seed: String): List<Item>

    suspend fun byIds(session: Session, ids: List<String>): List<Item>

    suspend fun item(session: Session, id: String): Item

    suspend fun artists(session: Session): List<Item>

    fun image(session: Session, item: Item, width: Int = 500): String

    fun image(session: Session, item: Item, type: ArtworkImageType, width: Int): String? = null
}

interface SearchRepository {
    suspend fun search(session: Session, term: String, favorites: Boolean): List<Item>
}

interface LyricsRepository {
    suspend fun lyrics(session: Session, id: String): LyricDocument
}

interface PlaylistRepository {
    suspend fun playlistTracks(session: Session, id: String): List<Item>

    suspend fun playlistInfo(session: Session, id: String): PlaylistInfo

    suspend fun addToPlaylist(session: Session, id: String, ids: List<String>)

    suspend fun createPlaylist(session: Session, name: String, ids: List<String>): String

    suspend fun setPlaylistCover(session: Session, id: String, jpeg: ByteArray)

    suspend fun renamePlaylist(session: Session, item: Item, name: String)

    suspend fun deleteItem(session: Session, id: String)
}

interface LibraryPreferencesRepository {
    suspend fun preferences(session: Session): LibraryPreferences

    suspend fun savePreferences(
        session: Session,
        key: LibraryPreferenceKey,
        values: List<String>,
    )

    suspend fun suggestLess(session: Session, id: String)
}

interface UserDataRepository {
    suspend fun favorite(session: Session, item: Item, value: Boolean)
}

interface PlaybackRepository {
    suspend fun report(
        session: Session,
        event: String,
        item: Item,
        position: Long,
        paused: Boolean,
        queue: List<PlaybackQueueEntry>,
        playingEntryId: String?,
        volume: Int?,
    )
}

interface StreamRepository {
    fun stream(session: Session, id: String): String

    fun stream(session: Session, id: String, quality: AudioQuality): String = stream(session, id)

    suspend fun resolveStream(session: Session, id: String, quality: AudioQuality): String =
        stream(session, id, quality)

    fun timeSeekUrl(session: Session, id: String, quality: AudioQuality): ((Long) -> String)? = null
}

interface ArtworkRepository {
    suspend fun load(url: String): ByteArray
}

/** App composition groups narrow ports; each feature depends on only the ports it uses. */
data class BellRepositories(
    val account: AccountRepository,
    val catalog: CatalogRepository,
    val search: SearchRepository,
    val lyrics: LyricsRepository,
    val playlists: PlaylistRepository,
    val preferences: LibraryPreferencesRepository,
    val userData: UserDataRepository,
    val playback: PlaybackRepository,
    val streams: StreamRepository,
    val artwork: ArtworkRepository,
    val syncPlay: SyncPlayRepository,
    val remotePlayback: RemotePlaybackRepository,
)
