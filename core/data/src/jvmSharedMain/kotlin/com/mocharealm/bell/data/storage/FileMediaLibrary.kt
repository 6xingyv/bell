// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import com.mocharealm.bell.data.network.OfflineMediaSource
import com.mocharealm.bell.data.network.decodeTrackAnalysis
import com.mocharealm.bell.data.playback.StreamingAudioCache
import com.mocharealm.bell.data.playback.mediaHash
import com.mocharealm.bell.domain.model.AudioDeliveryPolicy
import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.playback.PlaybackCheckpoint
import com.mocharealm.bell.domain.playback.PlaybackCheckpointStore
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import com.mocharealm.bell.domain.repository.LocalStorageUsage
import com.mocharealm.bell.domain.repository.NoopDiagnosticReporter
import com.mocharealm.bell.domain.repository.SavedLibrary
import com.mocharealm.bell.domain.repository.StreamRepository
import com.mocharealm.bell.domain.repository.TrackAnalysis
import com.mocharealm.bell.domain.repository.TrackAnalysisRepository
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonObject

/**
 * Account-scoped, durable media/metadata. Stream cache eviction never deletes explicit downloads.
 */
class FileMediaLibrary(
    private val root: File,
    val audioCache: StreamingAudioCache,
    private val diagnostics: DiagnosticReporter = NoopDiagnosticReporter,
    private val offlineMediaSource: OfflineMediaSource? = null,
    private val networkIsCellular: (() -> Boolean)? = null,
    private val phoneStorageLow: (() -> Boolean)? = null,
    private val room: OfflineMediaRoom? = null,
    override val schedulesMetadataInBackground: Boolean = false,
) : LocalMediaLibrary, PlaybackCheckpointStore, TrackAnalysisRepository {
    @Serializable
    private data class Record(
        val item: Item,
        val updated: Long = 0,
        val audio: Boolean = false,
        val members: List<Item>? = null,
        val lastLocalPlayMs: Long = 0,
    )

    private data class MetadataUpdate(
        val before: Record,
        val item: Item,
        val members: List<Item>?,
        val lyrics: LyricDocument?,
    )

    @Serializable
    private data class DownloadRequest(val item: Item, val tracks: List<Item> = emptyList())

    @Serializable private data class Index(val entries: Map<String, Record> = emptyMap())

    private class Account(
        val key: String,
        val folder: File,
        initialIndex: Index,
        initialRequests: Map<String, DownloadRequest>,
        var playbackStamp: Long,
    ) {
        val lock = Mutex()
        @Volatile
        var requests = initialRequests
        @Volatile
        var index = initialIndex
        var artworkLimitBytes = Long.MAX_VALUE
        val art =
            ConcurrentHashMap<String, Long>().apply {
                File(folder, "art")
                    .listFiles()
                    ?.filter { it.extension == "image" && it.length() > 16 }
                    ?.forEach { put(it.name, it.lastModified()) }
            }

        fun directory(id: String) = File(folder, "items/" + mediaHash(id)).apply { mkdirs() }
    }

    @Volatile private var audioDelivery = AudioDeliveryPolicy()

    override fun setAudioDelivery(policy: AudioDeliveryPolicy) {
        audioDelivery = policy
    }

    override val supportsCellularDelivery: Boolean
        get() = networkIsCellular != null

    override val supportsDownloadOptimization: Boolean
        get() = phoneStorageLow != null

    private fun isCellular() = networkIsCellular?.invoke() == true

    override fun canDownloadNow(): Boolean = audioDelivery.cellularDownloads || !isCellular()

    private val accounts = ConcurrentHashMap<String, Account>()
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val artworkLocks = ConcurrentHashMap<String, Mutex>()
    private val refreshLock = Mutex()
    private val requestLocks = ConcurrentHashMap<String, Mutex>()
    private val runningDownloads = ConcurrentHashMap<String, Job>()
    private val downloadLocks = ConcurrentHashMap<String, Mutex>()
    private class ScopedProgress {
        val value = MutableStateFlow<Map<String, Float>>(emptyMap())
        val stream = value.asStateFlow()
    }
    private val emptyProgress = ScopedProgress().stream
    private val progressByAccount = ConcurrentHashMap<String, ScopedProgress>()
    private fun progress(s: Session) = progressByAccount.computeIfAbsent(mediaScope(s)) { ScopedProgress() }
    override fun downloadProgressFor(session: Session?): StateFlow<Map<String, Float>> =
        session?.takeIf { offlineAccountScope(it) != null }?.let { progress(it).stream } ?: emptyProgress
    private val changes = MutableStateFlow(0)
    override val revision = changes.asStateFlow()

    private val openRoom = lazy {
        root.mkdirs()
        room ?: defaultOfflineMediaRoom(File(root, "bell-offline-media.db").absolutePath)
    }
    private val database get() = openRoom.value.media()
    private val accountInit = ConcurrentHashMap<String, Mutex>()
    private fun mediaScope(s: Session): String = requireNotNull(offlineAccountScope(s)) {
        "Bell offline media requires an authenticated account and storage endpoint"
    }

    private suspend fun account(s: Session) =
        withContext(Dispatchers.IO) {
            val key = mediaScope(s)
            accounts[key] ?: accountInit.computeIfAbsent(key) { Mutex() }.withLock {
                accounts[key] ?: run {
                    val dao = database
                    val home = loadOfflineHome(dao, root, s, key, ::prepareImport)
                    Account(
                        key,
                        home,
                        dao.read(key, "index", "")?.let { storageJson.decodeFromString<Index>(it) } ?: Index(),
                        dao.read(key, "downloads", "")?.let {
                            storageJson.decodeFromString<Map<String, DownloadRequest>>(it)
                        }.orEmpty(),
                        dao.read(key, "playback", "")?.let {
                            storageJson.decodeFromString<PlaybackCheckpoint>(it).capturedAt
                        } ?: 0,
                    ).also { accounts[key] = it }
                }
            }
        }

    private fun prepareImport(kind: String, item: String, text: String): PreparedOfflineImport? =
        runCatching {
            val prepared = when (kind) {
                "index" -> storageJson.decodeFromString<Index>(text)
                    .takeIf { index -> index.entries.all { (id, record) -> id == record.item.id } }
                    ?.let { storageJson.encodeToString(it) }
                "downloads" -> storageJson.decodeFromString<Map<String, DownloadRequest>>(text)
                    .takeIf { requests -> requests.all { (id, request) -> id == request.item.id } }
                    ?.let { storageJson.encodeToString(it) }
                "library" -> storageJson.encodeToString(storageJson.decodeFromString<SavedLibrary>(text))
                "playback" -> storageJson.decodeFromString<PlaybackCheckpoint>(text)
                    .takeIf { saved ->
                        if (saved.queue.isEmpty()) saved.index == -1 else saved.index in saved.queue.indices
                    }
                    ?.let { storageJson.encodeToString(it) }
                "item" -> storageJson.decodeFromString<Item>(text)
                    .takeIf { decoded -> mediaHash(decoded.id) == item }
                    ?.let { storageJson.encodeToString(it) }
                "lyrics" -> storageJson.encodeToString(storageJson.decodeFromString<LyricDocument>(text))
                "analysis" -> decodeTrackAnalysis(text)?.let { storageJson.encodeToString(it) }
                else -> null
            } ?: return@runCatching null
            PreparedOfflineImport(
                prepared,
                storageJson.parseToJsonElement(prepared) == storageJson.parseToJsonElement(text),
            )
        }.getOrNull()

    private suspend fun Account.write(kind: String, value: String, id: String? = null) {
        database.put(OfflineDocumentRow(key, kind, id?.let(::mediaHash).orEmpty(), value))
    }

    private suspend fun Account.read(kind: String, id: String? = null): String? =
        database.read(key, kind, id?.let(::mediaHash).orEmpty())

    private suspend fun Account.replaceIndex(value: Index) {
        write("index", storageJson.encodeToString(value))
        index = value
    }

    private suspend fun Account.replaceRequests(value: Map<String, DownloadRequest>) {
        write("downloads", storageJson.encodeToString(value))
        requests = value
    }

    private fun remote() =
        checkNotNull(offlineMediaSource) {
            "Offline media operations require an OfflineMediaSource"
        }

    private suspend fun audioSource(
        streams: StreamRepository,
        session: Session,
        item: Item,
        quality: AudioQuality,
    ): PlaybackSource {
        val originalKey = mediaScope(session) + "/" + item.id
        val key = quality.bitrate?.let { "$originalKey/aac-$it" } ?: originalKey
        return PlaybackSource(
            streams.stream(session, item.id, quality),
            key,
            streams.timeSeekUrl(session, item.id, quality),
        )
    }

    private suspend fun put(a: Account, record: Record) =
        a.lock.withLock {
            val current = a.index.entries[record.item.id]
            val present =
                File(a.folder, "items/" + mediaHash(record.item.id) + "/audio.media").let {
                    it.isFile && it.length() > 0
                }
            val merged =
                record.copy(
                    audio = (record.audio || current?.audio == true) && present,
                    members = record.members ?: current?.members,
                    lastLocalPlayMs = maxOf(record.lastLocalPlayMs, current?.lastLocalPlayMs ?: 0),
                )
            a.replaceIndex(Index(a.index.entries + (record.item.id to merged)))
            changes.update { it + 1 }
        }

    override suspend fun source(
        streams: StreamRepository,
        session: Session,
        item: Item,
    ): PlaybackSource =
        withContext(Dispatchers.IO) {
            val a = account(session)
            val target = File(a.directory(item.id), "audio.media")
            if (a.index.entries[item.id]?.audio == true && target.isFile && target.length() > 0)
                return@withContext PlaybackSource(
                    target.toURI().toString(),
                    mediaScope(session) + "/" + item.id,
                )
            val delivery = audioDelivery
            val quality = if (isCellular()) delivery.cellular else delivery.wifi
            val source = audioSource(streams, session, item, quality)
            audioCache.completed(source)?.let {
                return@withContext PlaybackSource(it.toURI().toString(), source.cacheKey)
            }
            source
        }

    override suspend fun prefetch(session: Session, item: Item) {
        val source = source(remote(), session, item)
        if (!source.url.startsWith("file:")) audioCache.prefetch(source)
    }

    override fun downloaded(session: Session) =
        offlineAccountScope(session)?.let(accounts::get)
            ?.index
            ?.entries
            ?.values
            ?.filter { it.audio }
            ?.map { it.item.id }
            ?.toSet()
            .orEmpty()

    override suspend fun setCacheLimits(
        session: Session,
        artworkBytes: Long,
        streamingBytes: Long,
    ) {
        withContext(Dispatchers.IO) {
            val account = account(session)
            val artworkRemoved =
                account.lock.withLock {
                    account.artworkLimitBytes = artworkBytes
                    trimArtwork(account)
                }
            audioCache.setMaximumBytes(streamingBytes)
            if (artworkRemoved) changes.update { it + 1 }
        }
    }

    private fun trimArtwork(account: Account, keep: File? = null): Boolean {
        val files =
            File(account.folder, "art")
                .listFiles()
                .orEmpty()
                .filter { it.extension == "image" }
                .sortedBy { it.lastModified() }
        var bytes = files.sumOf { it.length() }
        var removed = false
        for (file in files) {
            if (bytes <= account.artworkLimitBytes) break
            if (file == keep) continue
            val size = file.length()
            if (file.delete()) {
                bytes -= size
                account.art.remove(file.name)
                removed = true
            }
        }
        return removed
    }

    override suspend fun storageUsage(session: Session): LocalStorageUsage =
        withContext(Dispatchers.IO) {
            val folder = account(session).folder
            val files = folder.walkTopDown().filter { it.isFile }.toList()
            val artFolder = File(folder, "art").toPath()
            fun File.downloadPart() = name == "audio.media" || name == "analysis.json"
            val downloadedBytes = files.filter { it.downloadPart() }.sumOf { it.length() }
            val artworkBytes =
                files.filter { it.toPath().startsWith(artFolder) }.sumOf { it.length() }
            val otherBytes =
                files
                    .filter {
                        !it.downloadPart() && !it.toPath().startsWith(artFolder)
                    }
                    .sumOf { it.length() }
            LocalStorageUsage(
                downloadedBytes = downloadedBytes,
                streamingCacheBytes = audioCache.storageBytes(),
                artworkCacheBytes = artworkBytes,
                otherBytes = otherBytes,
            )
        }

    override fun downloadedCollections(session: Session): Set<String> {
        val a = offlineAccountScope(session)?.let(accounts::get) ?: return emptySet()
        val downloaded = downloaded(session)
        return a.index.entries.values
            .filter {
                it.members?.isNotEmpty() == true && it.members.all { song -> song.id in downloaded }
            }
            .map { it.item.id }
            .toSet()
    }

    override suspend fun cancelDownload(session: Session, item: Item) {
        val a = account(session)
        a.lock.withLock {
            a.replaceRequests(a.requests - item.id)
        }
        runningDownloads[mediaScope(session) + item.id]?.cancelAndJoin()
    }

    override suspend fun recordDownloadedPlayback(session: Session, id: String) {
        withContext(Dispatchers.IO) {
            val account = account(session)
            account.lock.withLock {
                val record = account.index.entries[id] ?: return@withLock
                if (!record.audio) return@withLock
                account.replaceIndex(
                    Index(
                        account.index.entries +
                            (id to record.copy(lastLocalPlayMs = System.currentTimeMillis()))
                    ),
                )
            }
        }
    }

    override suspend fun optimizeDownloads(session: Session, protectedItems: () -> Set<String>?) {
        withContext(Dispatchers.IO) {
            val storageLow = phoneStorageLow ?: return@withContext
            if (!storageLow() || protectedItems() == null) return@withContext
            val account = account(session)
            val ordered =
                account.lock.withLock {
                    account.index.entries.values
                        .asSequence()
                        .filter { it.audio }
                        .map { it.item.id to lastPlayed(it) }
                        .sortedWith(
                            compareBy<Pair<String, Long>> { it.second }
                                .thenBy { downloadedAudio(account, it.first).lastModified() }
                                .thenBy { it.first }
                        )
                        .toList()
                }
            var released = 0L
            var removed = 0
            for ((id, playedAt) in ordered) {
                currentCoroutineContext().ensureActive()
                if (removed >= 16 || released >= 256L * 1024 * 1024 || !storageLow()) break
                val lock = downloadLocks.computeIfAbsent(mediaScope(session) + id) { Mutex() }
                if (!lock.tryLock()) continue
                try {
                    val bytes =
                        account.lock.withLock {
                            val protected = protectedItems() ?: return@withContext
                            val record = account.index.entries[id] ?: return@withLock 0L
                            if (
                                !record.audio ||
                                    lastPlayed(record) != playedAt ||
                                    id in protected ||
                                    record.item.albumId in protected ||
                                    protected.any { key ->
                                        account.index.entries[key]?.members?.any { it.id == id } ==
                                            true
                                    } ||
                                    account.requests.values.any { request ->
                                        request.item.id == id ||
                                            request.tracks.any { it.id == id } ||
                                            account.index.entries[request.item.id]?.members?.any {
                                                it.id == id
                                            } == true
                                    }
                            )
                                return@withLock 0L
                            val audio = downloadedAudio(account, id)
                            val size = audio.length()
                            if (size == 0L || !storageLow() || !audio.delete()) return@withLock 0L
                            val sidecar = removeAnalysis(account, id)
                             account.replaceIndex(Index(account.index.entries + (id to record.copy(audio = false))))
                            size + sidecar
                        }
                    if (bytes > 0) {
                        released += bytes
                        removed++
                        changes.update { it + 1 }
                    }
                } finally {
                    lock.unlock()
                }
            }
        }
    }

    private fun downloadedAudio(account: Account, id: String) =
        File(account.folder, "items/${mediaHash(id)}/audio.media")

    private fun lastPlayed(record: Record): Long {
        val serverPlay =
            record.item.userData.lastPlayed?.let { date ->
                runCatching { Instant.parse(date).toEpochMilli() }.getOrNull()
            } ?: 0
        return maxOf(serverPlay, record.lastLocalPlayMs)
    }

    override suspend fun removeDownload(session: Session, item: Item) =
        withContext(Dispatchers.IO) {
            val a = account(session)
            requestLocks
                .computeIfAbsent(mediaScope(session) + item.id) { Mutex() }
                .withLock {
                    val ids =
                        if (item.type == "Audio") setOf(item.id)
                        else a.index.entries[item.id]?.members.orEmpty().map { it.id }.toSet()
                    for (id in ids) downloadLocks
                        .computeIfAbsent(mediaScope(session) + id) { Mutex() }
                        .withLock {
                            a.lock.withLock {
                                val audio = File(a.directory(id), "audio.media")
                                check(!audio.exists() || audio.delete()) {
                                    "Unable to remove downloaded audio"
                                }
                                removeAnalysis(a, id)
                                File(audio.parentFile, "audio.media.new").let { pending ->
                                    check(!pending.exists() || pending.delete()) {
                                        "Unable to remove incomplete audio"
                                    }
                                }
                                a.index.entries[id]?.let { record ->
                                     a.replaceIndex(Index(a.index.entries + (id to record.copy(audio = false))))
                                }
                            }
                        }
                    a.lock.withLock {
                         a.replaceRequests(a.requests.filterKeys { it != item.id && it !in ids })
                    }
                    changes.update { it + 1 }
                }
        }

    override fun image(session: Session, item: Item): String? {
        val a = offlineAccountScope(session)?.let(accounts::get) ?: return null
        val detailed = a.index.entries[item.id]?.item ?: item
        val candidates =
            if (detailed.type == "Audio") {
                if (detailed.imageTags["Primary"] == null)
                    listOfNotNull(detailed.albumId, detailed.id)
                else listOfNotNull(detailed.id, detailed.albumId)
            } else listOf(detailed.id)
        for (id in candidates.distinct()) {
            val file = File(a.folder, "art/" + mediaHash(id) + ".image")
            if (file.isFile && file.length() > 16)
                return file.toURI().toString() + "#" + file.lastModified()
        }
        return null
    }

    private suspend fun cacheArtwork(
        api: OfflineMediaSource,
        s: Session,
        a: Account,
        item: Item,
        force: Boolean = false,
        notify: Boolean = true,
    ): Boolean {
        return artworkLocks
            .computeIfAbsent(mediaScope(s) + item.id) { Mutex() }
            .withLock {
                val art = File(a.folder, "art/" + mediaHash(item.id) + ".image")
                if (!force && art.isFile && art.length() > 16) return@withLock true
                for (width in listOf(1200, 600)) {
                    try {
                        val bytes = api.load(api.artworkUrl(s, item, width))
                        check(bytes.size > 16) { "Empty artwork response" }
                        a.lock.withLock {
                            art.parentFile?.mkdirs()
                            val pending = File(art.parentFile, art.name + ".new")
                            pending.writeBytes(bytes)
                            java.nio.file.Files.move(
                                pending.toPath(),
                                art.toPath(),
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                            )
                            a.art[art.name] = art.lastModified()
                            trimArtwork(a, keep = art)
                        }
                        if (notify) changes.update { it + 1 }
                        return@withLock true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {}
                }
                art.isFile && art.length() > 16
            }
    }

    private suspend fun ensureArtwork(
        api: OfflineMediaSource,
        s: Session,
        a: Account,
        item: Item,
        force: Boolean = false,
        notify: Boolean = true,
    ) {
        val album =
            item.albumId?.let { id ->
                a.index.entries[id]?.item ?: Item(id, item.album.orEmpty(), "MusicAlbum")
            }
        if (item.type == "Audio" && item.imageTags["Primary"] == null && album != null)
            cacheArtwork(api, s, a, album, force, notify)
        else if (!cacheArtwork(api, s, a, item, force, notify) && album != null)
            cacheArtwork(api, s, a, album, notify = notify)
    }

    override suspend fun offlineLibrary(session: Session): SavedLibrary =
        withContext(Dispatchers.IO) {
            val local = account(session)
            val records = local.index.entries.values.toList()
            val songs =
                records
                    .filter {
                        it.audio &&
                            it.item.type == "Audio" &&
                            File(local.folder, "items/" + mediaHash(it.item.id) + "/audio.media")
                                .let { file -> file.isFile && file.length() > 0 }
                    }
                    .map { it.item }
            val ids = songs.map { it.id }.toSet()
            val representedAlbums = songs.mapNotNull { it.albumId }.toSet()
            val albums =
                records
                    .filter {
                        it.item.type == "MusicAlbum" &&
                            (it.item.id in representedAlbums ||
                                it.members.orEmpty().any { song -> song.id in ids })
                    }
                    .map { it.item }
            val playlists =
                records
                    .filter {
                        it.item.type == "Playlist" &&
                            it.members.orEmpty().any { song -> song.id in ids }
                    }
                    .map { it.item }
            val named =
                (songs.flatMap { it.artistItems } + albums.flatMap { it.albumArtists }).distinctBy {
                    it.id
                }
            val knownArtists =
                records.filter { it.item.type == "MusicArtist" }.associate { it.item.id to it.item }
            val artists =
                named
                    .map { knownArtists[it.id] ?: Item(it.id, it.name, "MusicArtist") }
                    .ifEmpty {
                        songs
                            .flatMap { it.artists }
                            .distinct()
                            .map { Item("offline-artist:$it", it, "MusicArtist") }
                    }
            SavedLibrary(albums, songs, playlists, artists)
        }

    override suspend fun item(session: Session, id: String) =
        account(session).index.entries[id]?.item

    override suspend fun tracks(session: Session, id: String) =
        account(session).index.entries[id]?.members

    override suspend fun lyrics(session: Session, id: String): LyricDocument? =
        withContext(Dispatchers.IO) {
            account(session).read("lyrics", id)?.let { raw ->
                runCatching { storageJson.decodeFromString<LyricDocument>(raw) }.getOrNull()
            }
        }

    private suspend fun removeAnalysis(account: Account, id: String): Long {
        val size = account.read("analysis", id)?.toByteArray(Charsets.UTF_8)?.size?.toLong() ?: 0
        database.removeAnalysis(account.key, mediaHash(id))
        return size
    }

    private suspend fun fetchAnalysis(api: OfflineMediaSource, session: Session, id: String): TrackAnalysis? =
        try {
            withTimeoutOrNull(5000) {
                val raw = api.analysisDocument(session, id) ?: return@withTimeoutOrNull null
                decodeTrackAnalysis(raw)
            }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (_: Exception) {
            // Missing plugins, unavailable analysis and invalid responses must not fail audio.
            null
        }

    private suspend fun saveAnalysis(
        account: Account,
        id: String,
        document: TrackAnalysis?,
        recordAttempt: Boolean = false,
    ) {
        if (document == null && !recordAttempt) return
        account.lock.withLock {
            // Removal can finish while the HTTP request is in flight.
            if (account.index.entries[id]?.audio != true || downloadedAudio(account, id).length() == 0L)
                return@withLock
            try {
                val key = mediaHash(id)
                val attempt = OfflineDocumentRow(
                    account.key, "analysisRefresh", key, System.currentTimeMillis().toString(),
                )
                if (document == null) database.put(attempt)
                else database.upsertDocuments(listOf(
                    OfflineDocumentRow(account.key, "analysis", key, storageJson.encodeToString(document)),
                    attempt,
                ))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // A failed auxiliary write must leave the audio and previous analysis usable.
            }
        }
    }

    private suspend fun analysisRefreshDue(a: Account, id: String): Boolean {
        val refreshed = a.read("analysisRefresh", id)?.toLongOrNull() ?: return true
        val now = System.currentTimeMillis()
        return refreshed <= 0L || refreshed > now || now - refreshed >= 24 * 60 * 60 * 1000L
    }

    override suspend fun trackAnalysis(session: Session, itemId: String): TrackAnalysis? =
        withContext(Dispatchers.IO) {
            val a = account(session)
            if (a.index.entries[itemId]?.audio != true || downloadedAudio(a, itemId).length() == 0L)
                return@withContext offlineMediaSource?.trackAnalysis(session, itemId)
            val cached = a.read("analysis", itemId)?.let(::decodeTrackAnalysis)
            if (cached != null) return@withContext cached
            val api = offlineMediaSource ?: return@withContext null
            val fresh = fetchAnalysis(api, session, itemId)
            saveAnalysis(a, itemId, fresh)
            fresh
        }

    private suspend fun metadata(
        api: OfflineMediaSource,
        s: Session,
        item: Item,
        members: List<Item>? = null,
    ): Record =
        withContext(Dispatchers.IO) {
            val a = account(s)
            locks
                .computeIfAbsent(mediaScope(s) + item.id) { Mutex() }
                .withLock {
                    val itemDocument =
                        if (item.id.startsWith("jellify-"))
                            storageJson.encodeToJsonElement(Item.serializer(), item).jsonObject
                        else api.itemDocument(s, item.id)
                    val detailed = storageJson.decodeFromJsonElement(Item.serializer(), itemDocument)
                    val lyrics = if (item.type == "Audio") api.lyricDocument(s, item.id) else null
                    val old = a.index.entries[item.id]
                    val record =
                        Record(
                            detailed,
                            System.currentTimeMillis(),
                            old?.audio == true,
                            members ?: old?.members,
                        )
                    a.lock.withLock {
                        a.write("item", storageJson.encodeToString(detailed), item.id)
                        if (lyrics != null)
                            runCatching { storageJson.decodeFromJsonElement(LyricDocument.serializer(), lyrics) }
                                .getOrNull()
                                ?.let { a.write("lyrics", storageJson.encodeToString(it), item.id) }
                    }
                    ensureArtwork(
                        api,
                        s,
                        a,
                        detailed,
                        detailed.imageTags["Primary"] != old?.item?.imageTags?.get("Primary"),
                    )
                    put(a, record)
                    record
                }
        }

    private suspend fun collectionMembers(
        api: OfflineMediaSource,
        s: Session,
        item: Item,
        provided: List<Item>,
    ): List<Item> =
            if (
                provided.isNotEmpty() &&
                    (item.id.startsWith("jellify-") ||
                        item.type !in listOf("MusicAlbum", "Playlist"))
            )
                provided
            else if (item.type == "Playlist") api.offlinePlaylistTracks(s, item.id)
            else api.offlineItems(s, "Audio", parent = item.id)

    private suspend fun collection(
        api: OfflineMediaSource,
        s: Session,
        item: Item,
        provided: List<Item>,
    ): Record = metadata(api, s, item, collectionMembers(api, s, item, provided))

    private suspend fun track(
        api: OfflineMediaSource,
        s: Session,
        item: Item,
        includeAlbum: Boolean,
        onProgress: (Float) -> Unit = {},
    ) =
        downloadLocks
            .computeIfAbsent(mediaScope(s) + item.id) { Mutex() }
            .withLock {
                val progress = progress(s).value
                fun update(fraction: Float) {
                    progress.update { it + (item.id to fraction) }
                    onProgress(fraction)
                }
                update(0f)
                try {
                    coroutineScope {
                        val analysis = async { fetchAnalysis(api, s, item.id) }
                        val record = metadata(api, s, item)
                        val a = account(s)
                        if (includeAlbum)
                            record.item.albumId?.let { id ->
                                if (a.index.entries[id] == null)
                                    collection(
                                        api,
                                        s,
                                        Item(id, record.item.album.orEmpty(), "MusicAlbum"),
                                        emptyList(),
                                    )
                            }
                        val target = File(a.directory(item.id), "audio.media")
                        if (!target.isFile || target.length() == 0L) {
                            val quality = audioDelivery.download
                                val entry = audioCache.entry(audioSource(api, s, record.item, quality))
                                entry.acquire()
                                try {
                                    val source = coroutineScope {
                                        val monitor = launch {
                                            while (isActive) {
                                                update(entry.downloadFraction())
                                                delay(100)
                                            }
                                        }
                                        try {
                                            entry.awaitComplete()
                                        } finally {
                                            monitor.cancel()
                                        }
                                    }
                                    val pending = File(target.parentFile, "audio.media.new")
                                    source.inputStream().use { input ->
                                        pending.outputStream().use { input.copyTo(it) }
                                    }
                                    java.nio.file.Files.move(
                                        pending.toPath(),
                                        target.toPath(),
                                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                                    )
                                } finally {
                                    entry.release()
                                }
                        }
                        check(target.length() > 0) { "下载文件为空" }
                        put(a, record.copy(audio = true))
                        saveAnalysis(a, item.id, analysis.await())
                    }
                    update(1f)
                } finally {
                    progress.update { it - item.id }
                }
            }

    override suspend fun download(
        session: Session,
        item: Item,
        tracks: List<Item>,
    ) =
        withContext(Dispatchers.IO) {
            val api = remote()
            val a = account(session)
            val request = DownloadRequest(item, tracks)
            a.lock.withLock {
                a.replaceRequests(a.requests + (item.id to request))
            }
            performDownload(api, session, request)
        }

    private suspend fun performDownload(
        api: OfflineMediaSource,
        session: Session,
        request: DownloadRequest,
    ) {
        if (!canDownloadNow()) return
        requestLocks
            .computeIfAbsent(mediaScope(session) + request.item.id) { Mutex() }
            .withLock {
                if (account(session).requests[request.item.id] != request) return@withLock
                val progress = progress(session).value
                diagnostics.record(DiagnosticCode.DownloadStarted)
                try {
                    coroutineScope {
                        val key = mediaScope(session) + request.item.id
                        val owner = currentCoroutineContext()[Job]!!
                        runningDownloads[key] = owner
                        try {
                            if (request.item.type == "Audio")
                                track(api, session, request.item, true)
                            else {
                                progress.update { it + (request.item.id to 0f) }
                                try {
                                    val record =
                                        collection(api, session, request.item, request.tracks)
                                    val members = record.members.orEmpty()
                                    for ((index, song) in members.withIndex()) track(
                                        api,
                                        session,
                                        song,
                                        false,
                                    ) { fraction ->
                                        progress.update {
                                            it +
                                                (request.item.id to
                                                    (index + fraction) /
                                                        members.size.coerceAtLeast(1))
                                        }
                                    }
                                } finally {
                                    progress.update { it - request.item.id }
                                }
                            }
                            val a = account(session)
                            a.lock.withLock {
                                a.replaceRequests(a.requests - request.item.id)
                            }
                        } finally {
                            runningDownloads.remove(key, owner)
                        }
                    }
                    diagnostics.record(DiagnosticCode.DownloadCompleted)
                } catch (e: CancellationException) {
                    diagnostics.record(DiagnosticCode.DownloadCancelled)
                    throw e
                } catch (e: Exception) {
                    diagnostics.record(DiagnosticCode.DownloadFailure, e::class.simpleName)
                    throw e
                }
            }
    }

    private suspend fun prepareMetadata(
        api: OfflineMediaSource,
        session: Session,
        before: Record,
        batch: Map<String, kotlinx.serialization.json.JsonObject>,
    ): MetadataUpdate {
        val item = before.item
        val document = when {
            item.id.startsWith("jellify-") -> storageJson.encodeToJsonElement(Item.serializer(), item).jsonObject
            else -> batch[item.id] ?: api.itemDocument(session, item.id)
        }
        val detailed = storageJson.decodeFromJsonElement(Item.serializer(), document)
        check(detailed.id == item.id && detailed.type == item.type) { "Offline metadata returned a different item" }
        val lyrics = if (item.type == "Audio") {
            val raw = api.lyricDocument(session, item.id)
            runCatching { storageJson.decodeFromJsonElement(LyricDocument.serializer(), raw) }.getOrNull()
        } else null
        val members = if (before.members != null)
            collectionMembers(api, session, item, before.members)
        else null
        return MetadataUpdate(before, detailed, members, lyrics)
    }

    private suspend fun commitMetadata(account: Account, pending: List<MetadataUpdate>): List<MetadataUpdate> =
        account.lock.withLock {
            if (pending.isEmpty()) return@withLock emptyList()
            val changes = mutableListOf<OfflineDocumentRow>()
            val committed = mutableListOf<MetadataUpdate>()
            val records = account.index.entries.toMutableMap()
            val updated = System.currentTimeMillis()
            for (update in pending) {
                val id = update.item.id
                val live = records[id] ?: continue
                // An explicit recache may have committed between fetch and
                // transaction; never replace newer item/member state.
                if (live.updated != update.before.updated ||
                    live.item != update.before.item || live.members != update.before.members
                ) continue
                val file = if (live.audio) downloadedAudio(account, id) else null
                val audio = file != null && file.isFile && file.length() > 0
                records[id] = live.copy(
                    item = update.item,
                    updated = maxOf(live.updated, updated),
                    audio = audio,
                    members = update.members ?: live.members,
                )
                val hash = mediaHash(id)
                if (update.item != live.item)
                    changes += OfflineDocumentRow(account.key, "item", hash, storageJson.encodeToString(update.item))
                update.lyrics?.let {
                    changes += OfflineDocumentRow(account.key, "lyrics", hash, storageJson.encodeToString(it))
                }
                committed += update
            }
            if (committed.isNotEmpty()) {
                val index = Index(records)
                changes += OfflineDocumentRow(account.key, "index", "", storageJson.encodeToString(index))
                database.upsertDocuments(changes)
                account.index = index
            }
            committed
        }

    override suspend fun refresh(session: Session, force: Boolean) =
        withContext(Dispatchers.IO) {
            val api = remote()
            refreshLock.withLock {
                val a = account(session)
                val now = System.currentTimeMillis()
                val records =
                    a.index.entries.values.filter {
                        force || now - it.updated >= 6 * 60 * 60 * 1000L
                    }
                val visitedArtwork = mutableMapOf<String, String?>()
                var consecutiveFailures = 0
                for (recordsBatch in records.chunked(32)) {
                    currentCoroutineContext().ensureActive()
                    val batch = try {
                        api.itemDocuments(session, recordsBatch.map { it.item.id })
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        if (++consecutiveFailures >= 2) break
                        continue
                    }
                    val pending = mutableListOf<MetadataUpdate>()
                    for (record in recordsBatch) {
                        try {
                            pending += prepareMetadata(api, session, record, batch)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // A removed/invalid item does not starve healthy
                            // items later in this account's index.
                        }
                    }
                    consecutiveFailures = 0
                    val committed = commitMetadata(a, pending)
                    try {
                        for (update in committed) {
                            val item = update.item
                            val artworkKey = offlineArtworkKey(item)
                            val version = item.artworkVersion
                            val beforeVersion = update.before.item.artworkVersion
                            val changed = version != beforeVersion
                            if (!visitedArtwork.containsKey(artworkKey) ||
                                (changed && version != visitedArtwork[artworkKey])
                            ) {
                                visitedArtwork[artworkKey] = version
                                ensureArtwork(api, session, a, item, force = changed, notify = false)
                            }
                            if (a.index.entries[item.id]?.audio == true &&
                                (force || analysisRefreshDue(a, item.id))
                            ) saveAnalysis(a, item.id, fetchAnalysis(api, session, item.id), recordAttempt = true)
                        }
                    } finally {
                        if (committed.isNotEmpty()) changes.update { it + 1 }
                    }
                }
                if (consecutiveFailures < 2) {
                    // One repair per missing artwork key, even if a large
                    // offline album references it from every downloaded track.
                    for (record in a.index.entries.values) {
                        if (!record.audio && record.members == null) continue
                        val item = record.item
                        val key = offlineArtworkKey(item)
                        if (visitedArtwork.containsKey(key)) continue
                        visitedArtwork[key] = item.artworkVersion
                        val file = File(a.folder, "art/" + mediaHash(key) + ".image")
                        if (!file.isFile || file.length() <= 16)
                            ensureArtwork(api, session, a, item)
                    }
                }
            }
            resumeDownloads(session)
        }

    private fun offlineArtworkKey(item: Item): String =
        if (item.type == "Audio" && item.imageTags["Primary"] == null) item.albumId ?: item.id
        else item.id

    override suspend fun resumeDownloads(session: Session) =
        withContext(Dispatchers.IO) {
            if (!canDownloadNow()) return@withContext
            val api = offlineMediaSource ?: return@withContext
            val a = account(session)
            for (request in a.requests.values) {
                if (!canDownloadNow()) break
                if (requestLocks[a.key + request.item.id]?.isLocked == true) continue
                try {
                    performDownload(api, session, request)
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    if (a.requests.containsKey(request.item.id)) throw e
                } catch (_: Exception) {
                    // Requests remain durable; a later foreground pass or job may retry.
                }
            }
        }

    override suspend fun loadPlayback(session: Session): PlaybackCheckpoint? =
        withContext(Dispatchers.IO) {
            val checkpoint = account(session).read("playback") ?: return@withContext null
            val saved =
                try {
                    storageJson.decodeFromString<PlaybackCheckpoint>(checkpoint)
                } catch (e: Exception) {
                    diagnostics.record(
                        DiagnosticCode.PlaybackCheckpointCorrupt,
                        e::class.simpleName,
                    )
                    return@withContext null
                }
            if (
                (saved.queue.isNotEmpty() && saved.index !in saved.queue.indices) ||
                    (saved.queue.isEmpty() && saved.index != -1)
            ) {
                diagnostics.record(DiagnosticCode.PlaybackCheckpointInvalid)
                return@withContext null
            }
            val keysValid =
                saved.queueKeys.size == saved.queue.size &&
                    saved.queueKeys.all { it > 0 } &&
                    saved.queueKeys.distinct().size == saved.queueKeys.size
            val unshuffledKeysValid =
                saved.unshuffledKeys.isEmpty() ||
                    saved.unshuffledKeys.distinct().size == saved.unshuffledKeys.size
            saved.copy(
                positionMs = saved.positionMs.coerceAtLeast(0),
                queueKeys = saved.queueKeys.takeIf { keysValid }.orEmpty(),
                history = saved.history?.distinctBy { it.key },
                unshuffledKeys =
                    if (keysValid && unshuffledKeysValid)
                        saved.unshuffledKeys.filter(saved.queueKeys.toSet()::contains)
                    else emptyList(),
            )
        }

    override suspend fun savePlayback(session: Session, checkpoint: PlaybackCheckpoint) =
        withContext(Dispatchers.IO) {
            val a = account(session)
            a.lock.withLock {
                if (checkpoint.capturedAt == 0L || checkpoint.capturedAt >= a.playbackStamp) {
                    a.write("playback", storageJson.encodeToString(checkpoint))
                    a.playbackStamp = checkpoint.capturedAt
                }
            }
        }

    override suspend fun loadLibrary(session: Session): SavedLibrary? =
        withContext(Dispatchers.IO) {
            account(session).read("library")?.let { raw ->
                runCatching { storageJson.decodeFromString<SavedLibrary>(raw) }.getOrNull()
            }
        }

    override suspend fun saveLibrary(session: Session, library: SavedLibrary) =
        withContext(Dispatchers.IO) {
            val a = account(session)
            a.lock.withLock {
                a.write("library", storageJson.encodeToString(library))
            }
        }

    override fun close() {
        audioCache.close()
        if (openRoom.isInitialized()) openRoom.value.close()
    }
}
