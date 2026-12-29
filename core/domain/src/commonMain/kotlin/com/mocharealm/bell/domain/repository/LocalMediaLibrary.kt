// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.repository

import com.mocharealm.bell.domain.model.AudioDeliveryPolicy
import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.model.Session
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

@Serializable
data class SavedLibrary(
    val albums: List<Item> = emptyList(),
    val songs: List<Item> = emptyList(),
    val playlists: List<Item> = emptyList(),
    val artists: List<Item> = emptyList(),
    val pins: List<Item> = emptyList(),
    val latest: List<Item> = emptyList(),
)

data class LocalStorageUsage(
    val downloadedBytes: Long = 0,
    val streamingCacheBytes: Long = 0,
    val artworkCacheBytes: Long = 0,
    val otherBytes: Long = 0,
)

interface LocalMediaLibrary {
    val downloadProgress: StateFlow<Map<String, Float>>
        get() = NoDownloadProgress

    fun downloadProgressFor(session: Session?): StateFlow<Map<String, Float>> =
        if (session == null) NoDownloadProgress else downloadProgress

    suspend fun cancelDownload(session: Session, item: Item) {}

    val revision: StateFlow<Int>

    suspend fun source(streams: StreamRepository, session: Session, item: Item): PlaybackSource

    suspend fun prefetch(session: Session, item: Item) {}

    suspend fun download(
        session: Session,
        item: Item,
        tracks: List<Item> = emptyList(),
    ) {}

    suspend fun removeDownload(session: Session, item: Item) {}

    suspend fun recordDownloadedPlayback(session: Session, id: String) {}

    suspend fun optimizeDownloads(session: Session, protectedItems: () -> Set<String>?) {}

    fun downloadedCollections(session: Session): Set<String> = emptySet()

    /** True when a platform job already schedules metadata work with system constraints. */
    val schedulesMetadataInBackground: Boolean
        get() = false

    suspend fun refresh(session: Session, force: Boolean = false) {}

    /** User-requested pending downloads follow their own policy, not the metadata job's. */
    suspend fun resumeDownloads(session: Session) {}

    suspend fun lyrics(session: Session, id: String): LyricDocument? = null

    suspend fun item(session: Session, id: String): Item? = null

    suspend fun tracks(session: Session, id: String): List<Item>? = null

    fun image(session: Session, item: Item): String? = null

    fun downloaded(session: Session): Set<String> = emptySet()

    suspend fun storageUsage(session: Session): LocalStorageUsage = LocalStorageUsage()

    fun setAudioDelivery(policy: AudioDeliveryPolicy) {}

    val supportsCellularDelivery: Boolean
        get() = false

    val supportsDownloadOptimization: Boolean
        get() = false

    fun canDownloadNow(): Boolean = true

    suspend fun setCacheLimits(session: Session, artworkBytes: Long, streamingBytes: Long) {}

    suspend fun offlineLibrary(session: Session): SavedLibrary? = null

    suspend fun loadLibrary(session: Session): SavedLibrary? = null

    suspend fun saveLibrary(session: Session, library: SavedLibrary) {}

    fun close() {}
}

object NoLocalMediaLibrary : LocalMediaLibrary {
    override val revision = MutableStateFlow(0)

    override suspend fun source(streams: StreamRepository, session: Session, item: Item) =
        PlaybackSource(
            streams.stream(session, item.id, AudioQuality.Original),
            session.server + "/" + session.user.id + "/" + item.id,
        )
}

private val NoDownloadProgress: StateFlow<Map<String, Float>> = MutableStateFlow(emptyMap())
