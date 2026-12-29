// SPDX-License-Identifier: LicenseRef-Mocha-1.0
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.mocharealm.bell.ios

import com.mocharealm.bell.domain.model.AudioDeliveryPolicy
import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.playback.PlaybackCheckpoint
import com.mocharealm.bell.domain.playback.PlaybackCheckpointStore
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import com.mocharealm.bell.domain.repository.LocalStorageUsage
import com.mocharealm.bell.domain.repository.SavedLibrary
import com.mocharealm.bell.domain.repository.StreamRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSNumber
import platform.Foundation.writeToFile
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.posix.rename
import platform.posix.time
import platform.posix.unlink

@Serializable
internal sealed interface AppleDownloadClaim {
    // Existing unowned downloads are conservatively considered user-requested.
    @Serializable data object Manual : AppleDownloadClaim
    @Serializable data class Collection(val id: String) : AppleDownloadClaim
    @Serializable data class Pin(val id: String) : AppleDownloadClaim
}

@Serializable
internal data class AppleDownload(
    val item: Item,
    val bytes: Long,
    val leaf: String,
    val claims: Set<AppleDownloadClaim> = setOf(AppleDownloadClaim.Manual),
    val lastPlayedAt: Long = 0L,
)

@Serializable
private data class AppleRetiredDownload(val itemId: String, val leaf: String)

// Membership and physical ownership must be committed together. The old
// downloads.json List and offline-collections.json are migrated on first write.
@Serializable
private data class AppleDownloadIndex(
    val downloads: List<AppleDownload>,
    val collections: List<AppleOfflineCollection> = emptyList(),
    val retired: List<AppleRetiredDownload> = emptyList(),
)

internal class AppleMediaLibrary(private val client: HttpClient) : LocalMediaLibrary, PlaybackCheckpointStore {
    private val root = supportDirectory()
    private val cacheRoot = appleCacheDirectory()
    private val accountDownloads = MutableStateFlow<Map<String, List<AppleDownload>>>(emptyMap())
    private val accountCollections = MutableStateFlow<Map<String, List<AppleOfflineCollection>>>(emptyMap())
    private val recovered = mutableSetOf<String>()
    private val delivery = MutableStateFlow(AudioDeliveryPolicy())
    private enum class NetworkPath { Unknown, Unavailable, Unmetered, Metered }
    private val path = MutableStateFlow(NetworkPath.Unknown)
    // Keep this engine separate so the user's download-only policy cannot
    // change discovery, lyrics, authentication, or native playback traffic.
    private sealed interface RestrictedTransport {
        data object Unopened : RestrictedTransport
        class Open(val client: HttpClient) : RestrictedTransport
        data object Closed : RestrictedTransport
    }
    private val restrictedTransport = MutableStateFlow<RestrictedTransport>(RestrictedTransport.Unopened)

    private fun unmeteredDownloadClient(): HttpClient {
        while (true) {
            when (val state = restrictedTransport.value) {
                is RestrictedTransport.Open -> return state.client
                RestrictedTransport.Closed -> throw CancellationException("Media library closed")
                RestrictedTransport.Unopened -> {
                    val opened = RestrictedTransport.Open(HttpClient(Darwin) {
                        followRedirects = false
                        install(HttpTimeout) { connectTimeoutMillis = 10_000 }
                        engine {
                            configureRequest {
                                setAllowsCellularAccess(false)
                                setAllowsExpensiveNetworkAccess(false)
                            }
                        }
                    })
                    if (restrictedTransport.compareAndSet(state, opened)) return opened.client
                    // A concurrent transfer or close won. The unpublished client
                    // has never made a request; release it before observing again.
                    opened.client.close()
                }
            }
        }
    }

    override fun close() {
        val previous = restrictedTransport.getAndUpdate { RestrictedTransport.Closed }
        if (previous is RestrictedTransport.Open) previous.client.close()
    }

    override fun setAudioDelivery(policy: AudioDeliveryPolicy) { delivery.value = policy }
    override val supportsCellularDelivery: Boolean get() = true

    // UIKit host supplies NWPathMonitor state; app startup defaults to
    // Unknown, not a fictional Wi-Fi connection for Wi-Fi-only downloads.
    internal fun observeNetworkPath(connected: Boolean, cellularOrExpensive: Boolean) {
        path.value = when {
            !connected -> NetworkPath.Unavailable
            cellularOrExpensive -> NetworkPath.Metered
            else -> NetworkPath.Unmetered
        }
    }

    override fun canDownloadNow(): Boolean {
        val route = path.value
        return route != NetworkPath.Unavailable &&
            (delivery.value.cellularDownloads || route == NetworkPath.Unmetered)
    }

    override val supportsDownloadOptimization: Boolean get() = true

    // iOS offers no public equivalent to Android's sticky DEVICE_STORAGE_LOW
    // broadcast. Check actual free bytes on the app container's volume.
    private fun freeStorageBytes(): Long? =
        (files.attributesOfFileSystemForPath(NSHomeDirectory(), error = null)
            ?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue?.takeIf { it >= 0L }

    fun isStorageLow(): Boolean = freeStorageBytes()?.let { it < 512L * 1024 * 1024 } == true

    fun canAutoDownloadNow(): Boolean = path.value != NetworkPath.Unknown &&
        canDownloadNow() && (freeStorageBytes() ?: 0L) >= 512L * 1024 * 1024

    internal fun downloadQuality(): AudioQuality = delivery.value.download

    internal fun streamingQuality(): AudioQuality = delivery.value.let { policy ->
        if (path.value == NetworkPath.Unmetered) policy.wifi else policy.cellular
    }
    private val mutableRevision = MutableStateFlow(0)
    override val revision = mutableRevision.asStateFlow()
    private val diskLock = Mutex()
    private val transferSlots = Semaphore(2)
    private val activeDownloads = mutableSetOf<Pair<String, String>>()

    private fun directory(session: Session) = root + "/" + session.diskOwner()
    private fun catalog(session: Session) = directory(session) + "/catalog.json"
    private fun checkpoint(session: Session) = directory(session) + "/playback.json"
    private val checkpointSequence = mutableMapOf<String, Long>()
    private fun index(session: Session) = directory(session) + "/downloads.json"
    private fun collectionIndex(session: Session) = directory(session) + "/offline-collections.json"
    private fun mediaDirectory(session: Session) = directory(session) + "/media"
    private fun artworkDirectory(session: Session) = cacheRoot + "/" + session.diskOwner() + "/artwork"
    private fun lyricsDirectory(session: Session) = directory(session) + "/lyrics"
    private fun journalPath(session: Session, id: String) = mediaDirectory(session) + "/" + documentKey(id) + ".resume"

    private fun journal(session: Session, name: String): AppleDownloadJournal? {
        if (!appleJournalName.matches(name)) return null
        val path = mediaDirectory(session) + "/" + name
        val size = appleManagedFile(path)?.size ?: return null
        if (size !in 1L..2L * 1024 * 1024) return null
        return runCatching { storedDocument(path)?.let { appleJson.decodeFromString<AppleDownloadJournal>(it) } }
            .getOrNull()?.takeIf { it.isValidJournal() && documentKey(it.item.id) + ".resume" == name }
    }

    private fun readIndex(session: Session): AppleDownloadIndex {
        val raw = storedDocument(index(session))
        if (raw != null && !raw.trimStart().startsWith("[")) {
            return appleJson.decodeFromString<AppleDownloadIndex>(raw)
        }
        return AppleDownloadIndex(
            downloads = raw?.let { appleJson.decodeFromString<List<AppleDownload>>(it) }.orEmpty(),
            collections = storedDocument(collectionIndex(session))
                ?.let { appleJson.decodeFromString<List<AppleOfflineCollection>>(it) }.orEmpty(),
        )
    }

    private val legacyMigrationChecked = mutableSetOf<String>() // diskLock-owned

    private fun writeDiskIndex(session: Session, value: AppleDownloadIndex) {
        mkdir(directory(session))
        // Retain original legacy metadata once, for explicit recovery only.
        // Do not dual-write old schema: v2 is the single authoritative index.
        val owner = session.diskOwner()
        if (owner !in legacyMigrationChecked) {
            val old = storedDocument(index(session))
            if (old?.trimStart()?.startsWith("[") == true) {
                val backup = directory(session) + "/downloads.legacy.json"
                if (!files.fileExistsAtPath(backup)) writeDocument(backup, old)
            }
            val previousCollections = storedDocument(collectionIndex(session))
            val collectionBackup = directory(session) + "/offline-collections.legacy.json"
            if (previousCollections != null && !files.fileExistsAtPath(collectionBackup))
                writeDocument(collectionBackup, previousCollections)
        }
        writeDocument(index(session), appleJson.encodeToString(value))
        legacyMigrationChecked += owner
        accountDownloads.update { it + (session.diskOwner() to value.downloads) }
        accountCollections.update { it + (session.diskOwner() to value.collections) }
        // Only the consolidated index is authoritative after this atomic write.
        unlink(collectionIndex(session))
    }

    /**
     * Deletion is a durable two-phase operation. Publish owner/member removal
     * first, recording the precise sandbox leaves; a crash or unlink failure
     * can only leave an unreferenced file for retry, not resurrect it.
     */
    private fun drainRetired(session: Session, value: AppleDownloadIndex): AppleDownloadIndex {
        if (value.retired.isEmpty()) return value
        val dir = mediaDirectory(session)
        val liveLeaves = value.downloads.mapTo(mutableSetOf()) { it.leaf }
        val pending = value.retired.filter { entry ->
            if (!appleMediaLeaf.matches(entry.leaf) || entry.leaf in liveLeaves) return@filter true
            val marker = journalPath(session, entry.itemId)
            // Do not remove a newly-created resume journal for another leaf.
            val oldJournal = journal(session, marker.substringAfterLast('/'))?.leaf == entry.leaf
            val markerRemoved = !oldJournal || unlink(marker) == 0 || !applePathExists(marker)
            val path = "$dir/" + entry.leaf
            val mediaRemoved = unlink(path) == 0 || !applePathExists(path)
            val partRemoved = unlink("$path.part") == 0 || !applePathExists("$path.part")
            !markerRemoved || !mediaRemoved || !partRemoved
        }
        if (pending == value.retired) return value
        return value.copy(retired = pending).also { writeDiskIndex(session, it) }
    }

    /** The caller holds diskLock; every path referenced by the index is account-local. */
    private fun stored(session: Session): List<AppleDownload> {
        val owner = session.diskOwner()
        val media = mediaDirectory(session)
        val indexState = drainRetired(session, readIndex(session))
        var decoded = indexState.downloads
        accountCollections.update { it + (owner to indexState.collections) }
        if (activeDownloads.none { it.first == owner } && recovered.add(owner)) {
            try {
                decoded = finishSealedDownloads(session, decoded, indexState.retired.mapTo(mutableSetOf()) { it.leaf })
            } catch (e: Exception) {
                recovered.remove(owner)
                throw e
            }
        }
        val live = decoded.filter { entry ->
            appleMediaLeaf.matches(entry.leaf) && entry.bytes > 0 && entry.item.type == "Audio" &&
                appleManagedFile("$media/" + entry.leaf)?.size == entry.bytes
        }.distinctBy { it.item.id }
        accountDownloads.update { current ->
            if (current[owner] == live) current else current + (owner to live)
        }
        return live
    }

    private fun finishSealedDownloads(
        session: Session,
        original: List<AppleDownload>,
        retiredLeaves: Set<String>,
    ): List<AppleDownload> {
        val dir = mediaDirectory(session)
        val names = appleMediaNames(dir)
        val journals = names.mapNotNull { name -> journal(session, name)?.let { name to it } }
        val finished = mutableListOf<String>()
        val entries = original.associateBy { it.item.id }.toMutableMap()
        for ((name, record) in journals) {
            if (!record.sealed || record.leaf in retiredLeaves) continue
            val file = "$dir/" + record.leaf
            if (appleManagedFile(file)?.size != record.committed) {
                if (appleManagedFile("$file.part")?.size != record.committed || rename("$file.part", file) != 0)
                    continue
            }
            val existing = entries[record.item.id]
            // Don't replace a different valid download for the same item
            // when an older transaction left a marker on disk.
            if (existing == null || !appleMediaLeaf.matches(existing.leaf) || existing.bytes <= 0 ||
                appleManagedFile("$dir/" + existing.leaf)?.size != existing.bytes
            )
                entries[record.item.id] = AppleDownload(record.item, record.committed, record.leaf, record.claims.ifEmpty { setOf(AppleDownloadClaim.Manual) })
            finished += name
        }
        val updated = entries.values.toList()
        if (updated != original) writeIndex(session, updated)
        for (name in finished) unlink("$dir/$name")
        val protected = updated.filter { appleMediaLeaf.matches(it.leaf) }.map { it.leaf }.toSet() +
            journals.map { it.second.leaf } + retiredLeaves
        val now = time(null)
        if (now > 24 * 60 * 60) for (name in names) {
            val leaf = name.removeSuffix(".part")
            if (!appleMediaLeaf.matches(leaf) || leaf in protected) continue
            val path = "$dir/$name"
            val managed = appleManagedFile(path) ?: continue
            if (managed.modifiedAtSeconds in 1..(now - 24 * 60 * 60)) unlink(path)
        }
        return updated
    }

    private fun writeIndex(session: Session, entries: List<AppleDownload>) {
        writeDiskIndex(session, readIndex(session).copy(downloads = entries))
    }

    override fun downloaded(session: Session): Set<String> =
        accountDownloads.value[session.diskOwner()].orEmpty().mapTo(mutableSetOf()) { it.item.id }

    private fun storedCollections(session: Session): List<AppleOfflineCollection> {
        val owner = session.diskOwner()
        accountCollections.value[owner]?.let { return it }
        val response = readIndex(session).collections
        accountCollections.update { it + (owner to response) }
        return response
    }

    /** Persist authored parent membership only after its intended songs are present. */
    suspend fun rememberOfflineCollection(session: Session, item: Item, tracks: List<Item>) =
        withContext(Dispatchers.IO) {
            require(item.type in setOf("MusicAlbum", "Playlist", "MusicArtist", "Artist", "MusicGenre", "Genre"))
            require(tracks.isNotEmpty() && tracks.size <= 10_000 && tracks.all { it.type == "Audio" })
            diskLock.withLock {
                val valid = stored(session).mapTo(mutableSetOf()) { it.item.id }
                val ids = tracks.map { it.id }
                require(ids.all(valid::contains))
                val previous = storedCollections(session)
                val entry = AppleOfflineCollection(item, ids) // Playlist order and duplicates are authored.
                val next = previous.filterNot { it.item.id == item.id } + entry
                if (previous != next) {
                    writeDiskIndex(session, readIndex(session).copy(collections = next))
                    mutableRevision.update { it + 1 }
                }
            }
        }

    override fun downloadedCollections(session: Session): Set<String> {
        val tracks = downloaded(session)
        return accountCollections.value[session.diskOwner()].orEmpty()
            .filter { it.trackIds.isNotEmpty() && it.trackIds.all(tracks::contains) }
            .mapTo(mutableSetOf()) { it.item.id }
    }

    override suspend fun item(session: Session, id: String): Item? = withContext(Dispatchers.IO) {
        diskLock.withLock {
            stored(session).firstOrNull { it.item.id == id }?.item
                ?: storedCollections(session).firstOrNull { it.item.id == id }?.item
        }
    }

    override suspend fun tracks(session: Session, id: String): List<Item>? = withContext(Dispatchers.IO) {
        diskLock.withLock {
            val membership = storedCollections(session).firstOrNull { it.item.id == id }
            val songs = stored(session).map { it.item }
            if (membership != null) {
                val byId = songs.associateBy { it.id }
                membership.trackIds.mapNotNull(byId::get)
            } else songs.filter { it.albumId == id }.takeIf { it.isNotEmpty() }
                ?.sortedWith(compareBy({ it.discNumber ?: 0 }, { it.number ?: 0 }, { it.name }))
        }
    }

    suspend fun pendingDownloads(session: Session): List<BellPendingDownload> = withContext(Dispatchers.IO) {
        diskLock.withLock {
            stored(session)
            val dir = mediaDirectory(session)
            appleMediaNames(dir).mapNotNull { name ->
                val valid = journal(session, name) ?: return@mapNotNull null
                if (valid.sealed || valid.committed <= 0 ||
                    (session.diskOwner() to valid.item.id) in activeDownloads ||
                    (appleManagedFile("$dir/" + valid.leaf + ".part")?.size ?: 0) < valid.committed
                ) return@mapNotNull null
                BellPendingDownload(valid.item.id, valid.item.name, valid.committed, valid.expected)
            }
        }
    }

    suspend fun markLocalFavorite(session: Session, id: String, favorite: Boolean): Item =
        withContext(Dispatchers.IO) {
            require(id.startsWith("apple-local:"))
            diskLock.withLock {
                val entries = stored(session)
                val original = entries.firstOrNull { it.item.id == id } ?: throw CoreError("NotFound")
                val item = original.item.copy(userData = original.item.userData.copy(favorite = favorite))
                writeIndex(session, entries.map { if (it === original) it.copy(item = item) else it })
                mutableRevision.update { it + 1 }
                item
            }
        }

    override suspend fun offlineLibrary(session: Session): SavedLibrary = withContext(Dispatchers.IO) {
        diskLock.withLock {
            val songs = stored(session).map { it.item }
            val catalog = storedDocument(catalog(session))?.let { appleJson.decodeFromString<SavedLibrary>(it) }
            val songIds = songs.mapTo(mutableSetOf()) { it.id }
            val collections = storedCollections(session)
                .filter { it.trackIds.any(songIds::contains) }.map { it.item }
            val knownAlbums = (catalog?.albums.orEmpty() + collections.filter { it.type == "MusicAlbum" })
                .associateBy { it.id }
            val albums = songs.mapNotNull { song ->
                song.albumId?.let { id ->
                    knownAlbums[id] ?: Item(id, song.album.orEmpty(), "MusicAlbum",
                        albumArtist = song.albumArtist, albumArtists = song.albumArtists)
                }
            }.distinctBy { it.id }
            val knownArtists = (catalog?.artists.orEmpty() + collections.filter { it.type in setOf("MusicArtist", "Artist") })
                .associateBy { it.id }
            val artists = (songs.flatMap { it.artistItems + it.albumArtists })
                .distinctBy { it.id }.map { knownArtists[it.id] ?: Item(it.id, it.name, "MusicArtist") }
            SavedLibrary(albums = albums, songs = songs, artists = artists,
                playlists = collections.filter { it.type == "Playlist" },
                pins = catalog?.pins.orEmpty().filter {
                    it.id in songIds || collections.any { collection -> collection.id == it.id }
                })
        }
    }

    override suspend fun lyrics(session: Session, id: String): LyricDocument? = readLyrics(session, id)

    suspend fun readLyrics(session: Session, id: String): LyricDocument? = withContext(Dispatchers.IO) {
        diskLock.withLock {
            storedDocument(lyricsDirectory(session) + "/" + documentKey(id) + ".json")
                ?.let { appleJson.decodeFromString<LyricDocument>(it) }
        }
    }

    suspend fun cacheLyrics(session: Session, id: String, document: LyricDocument) {
        if (document.legacy.isEmpty() && document.tracks.all { it.lines.isEmpty() }) return
        withContext(Dispatchers.IO) {
            diskLock.withLock {
                val dir = lyricsDirectory(session)
                mkdir(dir)
                writeDocument("$dir/" + documentKey(id) + ".json", appleJson.encodeToString(document))
            }
        }
    }

    private fun artworkName(id: String, version: String, width: Int): String =
        documentKey(appleJson.encodeToString(listOf(id, version, width.toString()))) + ".art"

    suspend fun readArtwork(session: Session, id: String, version: String, width: Int): NSData? =
        withContext(Dispatchers.IO) {
            diskLock.withLock {
                val file = artworkDirectory(session) + "/" + artworkName(id, version, width)
                val size = appleManagedFile(file)?.size ?: 0
                if (size in 17L..(8L * 1024 * 1024)) NSFileManager.defaultManager.contentsAtPath(file) else null
            }
        }

    suspend fun writeArtwork(session: Session, id: String, version: String, width: Int, bytes: NSData) {
        if (bytes.length !in 17UL..(8UL * 1024UL * 1024UL)) return
        withContext(Dispatchers.IO) {
            diskLock.withLock {
                val dir = artworkDirectory(session)
                mkdir(dir)
                val path = "$dir/" + artworkName(id, version, width)
                if (bytes.writeToFile(path, atomically = true))
                    trimArtwork(dir, artworkLimits[session.diskOwner()] ?: (128L * 1024 * 1024), path)
            }
        }
    }

    private val artworkLimits = mutableMapOf<String, Long>()
    private fun artworkFiles(dir: String) = appleMediaNames(dir).filter(appleCacheLeaf::matches)
        .mapNotNull { name -> "$dir/$name".let { path -> appleManagedFile(path)?.let { path to it } } }

    private fun trimArtwork(dir: String, limit: Long, keep: String?) {
        val entries = artworkFiles(dir).sortedBy { it.second.modifiedAtSeconds }
        var bytes = entries.sumOf { it.second.size }
        for ((path, info) in entries) {
            if (bytes <= limit) return
            if (path != keep && unlink(path) == 0) bytes -= info.size
        }
    }

    // Native readers/writers pin this epoch for the life of one transport. A
    // clear or resize atomically publishes the next namespace before pruning
    // the old one. Late writes to the old epoch cannot become cache hits.
    private fun configureStreamCache(session: Session, budget: Long, clear: Boolean = false) =
        AppleRangeCacheDirectory.configure(session.diskOwner(), budget, clear)

    suspend fun clearStreamingCache(session: Session, budget: Long) = withContext(Dispatchers.IO) {
        diskLock.withLock { configureStreamCache(session, budget, clear = true) }
    }

    // Changing only the audio cache must not enumerate (or evict) any artwork.
    suspend fun setStreamingCacheLimit(session: Session, bytes: Long) = withContext(Dispatchers.IO) {
        diskLock.withLock { configureStreamCache(session, bytes.coerceIn(0L, 5L * 1024 * 1024 * 1024)) }
    }

    override suspend fun setCacheLimits(session: Session, artworkBytes: Long, streamingBytes: Long) =
        withContext(Dispatchers.IO) {
            diskLock.withLock {
                val limit = artworkBytes.coerceIn(8L * 1024 * 1024, 2L * 1024 * 1024 * 1024)
                artworkLimits[session.diskOwner()] = limit
                trimArtwork(artworkDirectory(session), limit, null)
                configureStreamCache(session, streamingBytes.coerceIn(0L, 5L * 1024 * 1024 * 1024))
            }
        }

    suspend fun clearArtworkCache(session: Session) = withContext(Dispatchers.IO) {
        diskLock.withLock {
            val dir = artworkDirectory(session)
            for ((path, _) in artworkFiles(dir)) {
                check(unlink(path) == 0 || !files.fileExistsAtPath(path)) { "Could not remove cache entry" }
            }
        }
    }

    override suspend fun storageUsage(session: Session): LocalStorageUsage {
        val usage = detailedStorageUsage(session)
        return LocalStorageUsage(downloadedBytes = usage.downloadedBytes,
            artworkCacheBytes = usage.artworkCacheBytes, streamingCacheBytes = usage.streamingCacheBytes,
            otherBytes = usage.temporaryDownloadBytes)
    }

    suspend fun detailedStorageUsage(session: Session): BellStorageUsage = withContext(Dispatchers.IO) {
        diskLock.withLock {
            val dir = mediaDirectory(session)
            val audio = stored(session).sumOf { it.bytes }
            val transient = appleMediaNames(dir).filter { it.endsWith(".part") && appleMediaLeaf.matches(it.removeSuffix(".part")) }
                .sumOf { appleManagedFile("$dir/$it")?.size ?: 0L } + retiredDownloadBytes(session)
            BellStorageUsage(audio, artworkFiles(artworkDirectory(session)).sumOf { it.second.size },
                AppleRangeCacheDirectory.usage(session.diskOwner()), transient)
        }
    }

    override suspend fun loadLibrary(session: Session): SavedLibrary? = withContext(Dispatchers.IO) {
        storedDocument(catalog(session))?.let { appleJson.decodeFromString(it) }
    }

    override suspend fun saveLibrary(session: Session, library: SavedLibrary) = withContext(Dispatchers.IO) {
        diskLock.withLock {
            mkdir(directory(session))
            writeDocument(catalog(session), appleJson.encodeToString(library))
            mutableRevision.update { it + 1 }
        }
    }

    /** Mirrors an acknowledged pin update in the existing account's offline catalog. */
    suspend fun saveCachedPinOrder(session: Session, pins: List<Item>): Unit = withContext(Dispatchers.IO) {
        diskLock.withLock {
            val path = catalog(session)
            val old = storedDocument(path)?.let { appleJson.decodeFromString<SavedLibrary>(it) } ?: return@withLock
            if (old.pins == pins) return@withLock
            writeDocument(path, appleJson.encodeToString(old.copy(pins = pins)))
            mutableRevision.update { it + 1 }
        }
    }

    suspend fun readCheckpoint(session: Session): PlaybackCheckpoint? = withContext(Dispatchers.IO) {
        diskLock.withLock { storedDocument(checkpoint(session))?.let { appleJson.decodeFromString(it) } }
    }

    suspend fun writeCheckpoint(session: Session, value: PlaybackCheckpoint) = withContext(Dispatchers.IO) {
        diskLock.withLock {
            val owner = session.diskOwner()
            if (value.capturedAt <= (checkpointSequence[owner] ?: Long.MIN_VALUE)) return@withLock
            mkdir(directory(session))
            writeDocument(checkpoint(session), appleJson.encodeToString(value))
            checkpointSequence[owner] = value.capturedAt
        }
    }

    override suspend fun loadPlayback(session: Session): PlaybackCheckpoint? = readCheckpoint(session)
    override suspend fun savePlayback(session: Session, checkpoint: PlaybackCheckpoint) = writeCheckpoint(session, checkpoint)

    suspend fun downloadDocuments(session: Session): List<AppleDownload> = withContext(Dispatchers.IO) {
        diskLock.withLock { stored(session) }
    }

    suspend fun localPath(session: Session, id: String): String? = withContext(Dispatchers.IO) {
        diskLock.withLock { stored(session).firstOrNull { it.item.id == id }?.let { mediaDirectory(session) + "/" + it.leaf } }
    }

    /** Automatic cache is separate from downloads and never enters the download index. */
    suspend fun cachedPath(session: Session, id: String, quality: AudioQuality): String? = withContext(Dispatchers.IO) {
        diskLock.withLock {
            val owner = session.diskOwner()
            val candidates = if (path.value == NetworkPath.Unavailable)
                listOf(quality, delivery.value.wifi, delivery.value.cellular).distinct() else listOf(quality)
            for (candidate in candidates) {
                // A corrupt/purged cache is a miss, not an audio playback error.
                runCatching { AppleRangeCacheDirectory.completed(owner, appleStreamCacheEntry(id, candidate)) }
                    .getOrNull()?.let { return@withLock it }
            }
            null
        }
    }

    override suspend fun source(streams: StreamRepository, session: Session, item: Item): PlaybackSource {
        val quality = streamingQuality()
        val local = localPath(session, item.id) ?: cachedPath(session, item.id, quality)
        val url = if (local != null) NSURL.fileURLWithPath(local).absoluteString.orEmpty()
            else streams.stream(session, item.id, quality)
        return PlaybackSource(url, session.diskOwner() + "/" + item.id)
    }

    /** The caller holds diskLock. Reusing media never changes its quality or content. */
    private fun claimPresent(session: Session, itemId: String, claim: AppleDownloadClaim): AppleDownload? {
        val entries = stored(session)
        val present = entries.firstOrNull { it.item.id == itemId } ?: return null
        if (itemId.startsWith("apple-local:") && claim != AppleDownloadClaim.Manual)
            throw CoreError("Unsupported")
        if (claim in claimsOf(present)) return present
        val updated = present.copy(claims = claimsOf(present) + claim)
        writeIndex(session, entries.map { if (it.item.id == itemId) updated else it })
        mutableRevision.update { it + 1 }
        return updated
    }

    /** Existing verified downloads can be claimed with no stream URL or network request. */
    suspend fun claimExistingDownload(session: Session, itemId: String, claim: AppleDownloadClaim): Boolean =
        withContext(Dispatchers.IO) { diskLock.withLock { claimPresent(session, itemId, claim) != null } }

    suspend fun downloadFile(
        session: Session, item: Item, request: ApplePlaybackRequest,
        quality: AudioQuality = downloadQuality(),
        claim: AppleDownloadClaim = AppleDownloadClaim.Manual,
        progress: (Long, Long) -> Unit,
    ): AppleDownload = withContext(Dispatchers.IO) {
        val ownerAndId = session.diskOwner() to item.id
        val initial = diskLock.withLock {
            val present = claimPresent(session, item.id, claim)
            if (present == null) check(activeDownloads.add(ownerAndId)) { "Download already active" }
            present
        }
        if (initial != null) return@withContext initial
        try {
            transferSlots.withPermit {
                val dir = mediaDirectory(session)
                privateMediaDirectory(dir)
                val marker = journalPath(session, item.id)
                val resourceKey = appleResourceKey(request, quality)
                val existing = journal(session, marker.substringAfterLast('/'))?.takeIf { it.item.id == item.id }
                if (!canDownloadNow() && existing?.sealed != true) throw CoreError("DownloadNetworkPolicy")
                if (existing != null && existing.resourceKey != resourceKey) {
                    val oldPath = "$dir/" + existing.leaf + ".part"
                    if (appleManagedFile(oldPath) != null) unlink(oldPath)
                    unlink(marker)
                }
                val journal = existing?.takeIf { it.resourceKey == resourceKey }
                    ?.let { it.copy(claims = it.claims.ifEmpty { setOf(AppleDownloadClaim.Manual) } + claim) }
                    ?: AppleDownloadJournal(item, NSUUID().UUIDString.lowercase(), resourceKey = resourceKey,
                        claims = (existing?.claims?.ifEmpty { setOf(AppleDownloadClaim.Manual) }.orEmpty() + claim))
                // A resumed transfer must preserve its original owner and the
                // new caller's claim even if cancelled before the next chunk.
                if (existing?.resourceKey == resourceKey) writeDocument(marker, appleJson.encodeToString(journal))
                val finalPath = "$dir/" + journal.leaf
                val sealed = if (journal.sealed) journal else {
                    if (!canDownloadNow()) throw CoreError("DownloadNetworkPolicy")
                    val unmeteredOnly = !delivery.value.cellularDownloads
                    val transport = if (unmeteredOnly) unmeteredDownloadClient() else client
                    // A running permissive request cannot be made strict
                    // in place. Cancel it when the user's preference tightens;
                    // a later resume uses the restrictive Darwin engine.
                    coroutineScope {
                        val policyRevoked = MutableStateFlow(false)
                        val transfer = async {
                            transferAppleMedia(transport, request, "$finalPath.part", journal,
                                save = { state -> writeDocument(marker, appleJson.encodeToString(state)) },
                                progress = progress, mayTransfer = ::canDownloadNow)
                        }
                        val monitor = launch {
                            combine(path, delivery) { network, policy ->
                                network == NetworkPath.Unavailable ||
                                    (!policy.cellularDownloads &&
                                        (!unmeteredOnly || network != NetworkPath.Unmetered))
                            }.first { it }
                            policyRevoked.value = true
                            transfer.cancel()
                        }
                        try {
                            transfer.await()
                        } catch (_: CancellationException) {
                            // A caller/account cancellation still cancels the bridge operation.
                            // The monitor cancels only this child: the active Swift caller must
                            // receive a completion instead of waiting for a canceled child.
                            currentCoroutineContext().ensureActive()
                            if (policyRevoked.value) throw CoreError("DownloadNetworkPolicy")
                            throw CoreError("DownloadUnavailable")
                        } finally {
                            monitor.cancel()
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                diskLock.withLock {
                    if (appleManagedFile(finalPath)?.size != sealed.committed) {
                        check(appleManagedFile("$finalPath.part")?.size == sealed.committed &&
                            rename("$finalPath.part", finalPath) == 0) { "Could not commit Bell download" }
                    }
                    val entry = AppleDownload(item, sealed.committed, journal.leaf, sealed.claims)
                    // Retain a sealed marker on either side of the rename
                    // until the account index is durably replaced.
                    writeIndex(session, stored(session).filterNot { it.item.id == item.id } + entry)
                    unlink(marker)
                    mutableRevision.update { it + 1 }
                    entry
                }
            }
        } finally {
            withContext(kotlinx.coroutines.NonCancellable) {
                diskLock.withLock {
                    activeDownloads.remove(ownerAndId)
                    val marker = journalPath(session, item.id)
                    journal(session, marker.substringAfterLast('/'))?.takeIf { !it.sealed && it.committed == 0L }?.let {
                        val path = mediaDirectory(session) + "/" + it.leaf + ".part"
                        if (appleManagedFile(path) != null) unlink(path)
                        unlink(marker)
                    }
                    // A later restore can finish a sealed marker left by
                    // cancellation or an index I/O error.
                    recovered.remove(ownerAndId.first)
                }
            }
        }
    }

    /** Imports a sandbox copy of the exact user-picked file; original URLs are never stored. */
    suspend fun importAudio(session: Session, url: NSURL, progress: (Long, Long) -> Unit): AppleDownload =
        withContext(Dispatchers.IO) {
            require(url.scheme?.equals("file", true) == true)
            val ext = url.pathExtension?.lowercase().orEmpty()
            if (ext !in appleImportableExtensions) throw CoreError("UnsupportedMedia")
            val title = url.lastPathComponent?.substringBeforeLast('.')?.trim()?.take(256)
                ?.takeIf(String::isNotEmpty) ?: throw CoreError("InvalidMedia")
            val leaf = NSUUID().UUIDString.lowercase()
            val item = Item("apple-local:$leaf", title, "Audio", container = ext)
            val ownerAndId = session.diskOwner() to item.id
            diskLock.withLock {
                // Recover authenticated account media before admitting a new write.
                stored(session)
                activeDownloads.add(ownerAndId)
            }
            val dir = mediaDirectory(session)
            val path = "$dir/$leaf"
            val pending = "$path.part"
            try {
                privateMediaDirectory(dir)
                val size = transferSlots.withPermit { copyAppleSelectedAudio(url, pending, progress) }
                val marker = journalPath(session, item.id)
                val sealed = AppleDownloadJournal(item, leaf, size, size, sealed = true)
                writeDocument(marker, appleJson.encodeToString(sealed))
                currentCoroutineContext().ensureActive()
                diskLock.withLock {
                    check(appleManagedFile(pending)?.size == size && rename(pending, path) == 0) {
                        "Could not finalize imported audio"
                    }
                    val result = AppleDownload(item, size, leaf)
                    writeIndex(session, stored(session) + result)
                    unlink(marker)
                    mutableRevision.update { it + 1 }
                    result
                }
            } finally {
                withContext(kotlinx.coroutines.NonCancellable) {
                    diskLock.withLock {
                        // If there is a sealed checkpoint, only recovery may
                        // remove it; otherwise no uncommitted import remains.
                        if (journal(session, journalPath(session, item.id).substringAfterLast('/'))?.sealed != true)
                            unlink(pending)
                        activeDownloads.remove(ownerAndId)
                        recovered.remove(ownerAndId.first)
                    }
                }
            }
        }

    private fun claimsOf(entry: AppleDownload): Set<AppleDownloadClaim> =
        entry.claims.ifEmpty { setOf(AppleDownloadClaim.Manual) }

    private fun claimsAfterCollectionRemoval(entry: AppleDownload, itemId: String): Set<AppleDownloadClaim> =
        claimsOf(entry) - AppleDownloadClaim.Collection(itemId) - AppleDownloadClaim.Pin(itemId)

    private fun deletionIds(entries: List<AppleDownload>, item: Item): Set<String> =
        entries.filter { entry ->
            if (item.type == "Audio") entry.item.id == item.id
            else claimsAfterCollectionRemoval(entry, item.id).isEmpty()
        }.mapTo(mutableSetOf()) { it.item.id }

    suspend fun removableDownloadIds(session: Session, item: Item): Set<String> = withContext(Dispatchers.IO) {
        diskLock.withLock { deletionIds(stored(session), item) }
    }

    override suspend fun removeDownload(session: Session, item: Item): Unit =
        removeDownloadImpl(session, item, allowedIds = null)

    /**
     * The host pins the local-file admission lock while it validates every
     * removable ID against native playback and transitions. Recheck the
     * decision inside diskLock in case new ownership was written in between.
     */
    suspend fun removeDownloadChecked(session: Session, item: Item, allowedIds: Set<String>): Unit =
        removeDownloadImpl(session, item, allowedIds)

    private suspend fun removeDownloadImpl(session: Session, item: Item, allowedIds: Set<String>?): Unit =
        withContext(Dispatchers.IO) {
            diskLock.withLock {
                val entries = stored(session)
                val owner = session.diskOwner()
                // Do not race a still-registering child transfer of a collection.
                if (activeDownloads.any { it.first == owner && (item.type != "Audio" || it.second == item.id) })
                    throw CoreError("AlreadyDownloading")
                val deleting = deletionIds(entries, item)
                if (allowedIds != null && !allowedIds.containsAll(deleting)) throw CoreError("Stale")
                val current = readIndex(session)
                val collections = if (item.type == "Audio") current.collections
                    else current.collections.filterNot { it.item.id == item.id }
                val remaining = entries.filterNot { it.item.id in deleting }.map { entry ->
                    if (item.type == "Audio") entry
                    else entry.copy(claims = claimsAfterCollectionRemoval(entry, item.id))
                }
                val retired = entries.filter { it.item.id in deleting }
                    .map { AppleRetiredDownload(it.item.id, it.leaf) }
                if (remaining == entries && collections == current.collections) return@withLock
                val next = current.copy(downloads = remaining, collections = collections,
                    retired = (current.retired + retired).distinctBy { it.leaf })
                writeDiskIndex(session, next) // atomically commit claims + parent membership
                mutableRevision.update { it + 1 }
                val after = drainRetired(session, next)
                if (after.retired.any { pending -> retired.any { it.leaf == pending.leaf } })
                    throw CoreError("Storage")
                Unit
            }
        }

    override suspend fun recordDownloadedPlayback(session: Session, id: String): Unit = withContext(Dispatchers.IO) {
        diskLock.withLock {
            val entries = stored(session)
            val entry = entries.firstOrNull { it.item.id == id } ?: return@withLock
            val now = time(null)
            if (now > entry.lastPlayedAt) {
                writeIndex(session, entries.map { if (it.item.id == id) it.copy(lastPlayedAt = now) else it })
            }
        }
    }

    override suspend fun optimizeDownloads(session: Session, protectedItems: () -> Set<String>?): Unit =
        withContext(Dispatchers.IO) {
            if (!isStorageLow() || protectedItems() == null) return@withContext
            diskLock.withLock {
                val entries = stored(session)
                val current = readIndex(session)
                var released = 0L
                val retired = mutableListOf<AppleRetiredDownload>()
                val candidates = entries.filter { entry ->
                    !entry.item.id.startsWith("apple-local:") && claimsOf(entry).all { it is AppleDownloadClaim.Pin }
                }.sortedWith(compareBy<AppleDownload> { it.lastPlayedAt }.thenBy {
                    appleManagedFile(mediaDirectory(session) + "/" + it.leaf)?.modifiedAtSeconds ?: 0L
                }.thenBy { it.item.id })
                for (candidate in candidates) {
                    currentCoroutineContext().ensureActive()
                    if (retired.size >= 16 || released >= 256L * 1024 * 1024 || !isStorageLow()) break
                    val protected = protectedItems() ?: return@withLock
                    val id = candidate.item.id
                    if (id in protected || candidate.item.albumId in protected ||
                        (session.diskOwner() to id) in activeDownloads ||
                        claimsOf(candidate).any { it is AppleDownloadClaim.Pin && it.id in protected } ||
                        current.collections.any { it.item.id in protected && id in it.trackIds }) continue
                    retired += AppleRetiredDownload(id, candidate.leaf)
                    released += candidate.bytes
                }
                if (retired.isEmpty()) return@withLock
                val leaves = retired.mapTo(mutableSetOf()) { it.leaf }
                val next = current.copy(downloads = entries.filterNot { it.leaf in leaves },
                    retired = (current.retired + retired).distinctBy { it.leaf })
                writeDiskIndex(session, next)
                mutableRevision.update { it + 1 }
                drainRetired(session, next)
                Unit
            }
        }

    /** Failed unlink remains accounted for until the next transactional retry. */
    private fun retiredDownloadBytes(session: Session): Long = readIndex(session).retired.sumOf { entry ->
        if (!appleMediaLeaf.matches(entry.leaf)) 0L
        else appleManagedFile(mediaDirectory(session) + "/" + entry.leaf)?.size ?: 0L
    }
}
