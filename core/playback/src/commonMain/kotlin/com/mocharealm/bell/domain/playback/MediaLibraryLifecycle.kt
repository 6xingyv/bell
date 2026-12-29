// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.AudioDeliveryPolicy
import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.ClientPreferencesRepository
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import com.mocharealm.bell.domain.repository.SavedLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PinnedMedia(val session: Session?, val items: List<Item>)

/** Keeps media-library revisions and periodic local-media refreshes synchronized with features. */
class MediaLibraryLifecycle(
    private val scope: CoroutineScope,
    private val sessions: ActiveSessionRepository,
    private val media: LocalMediaLibrary,
    private val queue: PlaybackQueueController,
    private val playback: PlaybackSessionController,
    private val runtime: PlaybackRuntimeController,
    private val pins: Flow<PinnedMedia>,
    private val currentPins: () -> PinnedMedia,
    private val activeDownloads: () -> Set<String>,
    private val pinnedTracks: (Item) -> List<Item>,
    private val download: (Item, List<Item>) -> Unit,
    private val publishDownloads: (SavedLibrary?, Set<String>, Set<String>, Int) -> Unit,
    private val reportError: (Exception) -> Unit,
    private val preferences: ClientPreferencesRepository,
) {
    private val jobs = mutableListOf<Job>()

    fun start(): MediaLibraryLifecycle {
        jobs += scope.launch {
            var lastRecorded: Pair<Session, String>? = null
            combine(sessions.current, queue.state, runtime.playback) { session, queued, audio ->
                    if (
                        session == null ||
                            audio.paused ||
                            audio.buffering ||
                            audio.ended ||
                            audio.positionMs <= 0
                    )
                        null
                    else queued.items.getOrNull(queued.currentIndex)?.let { session to it.id }
                }
                .distinctUntilChanged()
                .collect { current ->
                    if (
                        current != null &&
                            current != lastRecorded &&
                            sessions.current.value == current.first
                    ) {
                        try {
                            media.recordDownloadedPlayback(current.first, current.second)
                            lastRecorded = current
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            // Playback should continue if the local index cannot be written.
                        }
                    }
                }
        }
        jobs += scope.launch {
            while (isActive) {
                val session = sessions.current.value
                if (session != null && preferences.values.value["data.optimizeStorage"] == "true") {
                    try {
                        media.optimizeDownloads(session) {
                            val current = currentPins()
                            if (
                                sessions.current.value != session ||
                                    preferences.values.value["data.optimizeStorage"] != "true" ||
                                    current.session != session
                            )
                                null
                            else
                                buildSet {
                                    val queued = queue.state.value
                                    if (queued.currentIndex >= 0) {
                                        for (index in
                                            queued.currentIndex..queued.currentIndex + 2) {
                                            queued.items.getOrNull(index)?.let { add(it.id) }
                                        }
                                    }
                                    current.items.forEach { add(it.id) }
                                    activeDownloads().forEach { add(it) }
                                }
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        if (sessions.current.value == session) reportError(error)
                    }
                }
                delay(60_000)
            }
        }
        jobs += scope.launch {
            preferences.values.collect { values ->
                media.setAudioDelivery(
                    AudioDeliveryPolicy(
                        cellular =
                            AudioQuality.parse(values["data.cellularQuality"], AudioQuality.High),
                        wifi =
                            AudioQuality.parse(values["data.wifiQuality"], AudioQuality.Original),
                        download =
                            AudioQuality.parse(
                                values["data.downloadQuality"],
                                AudioQuality.Original,
                            ),
                        cellularDownloads = values["data.cellularDownloading"] != "false",
                    )
                )
            }
        }
        jobs += scope.launch {
            combine(sessions.current, preferences.values) { session, values ->
                    session?.let {
                        Triple(
                            it,
                            cacheLimit(values["data.artworkCache"], 1),
                            cacheLimit(values["data.streamingCache"], 3),
                        )
                    }
                }
                .distinctUntilChanged()
                .collectLatest { limits ->
                    if (limits != null) {
                        val (session, artwork, streaming) = limits
                        media.setCacheLimits(session, artwork, streaming)
                    }
                }
        }
        jobs += scope.launch {
            combine(sessions.current, pins, preferences.values) { session, state, values ->
                    if (
                        session != null &&
                            session == state.session &&
                            values["data.downloadPins"] == "true"
                    )
                        session to state.items.map { it.id }
                    else null
                }
                .distinctUntilChanged()
                .collectLatest { request ->
                    val (session, ids) = request ?: return@collectLatest
                    media.offlineLibrary(session)
                    val current = currentPins()
                    if (sessions.current.value != session || current.session != session)
                        return@collectLatest
                    for (item in current.items.filter { it.id in ids }) {
                        if (
                            item.id in media.downloaded(session) ||
                                item.id in media.downloadedCollections(session)
                        )
                            continue
                        val tracks = pinnedTracks(item)
                        if (!item.id.startsWith("jellify-") || tracks.isNotEmpty())
                            download(item, tracks)
                    }
                }
        }
        jobs += scope.launch {
            sessions.current.collectLatest { session ->
                if (session == null) return@collectLatest
                var published: Int? = null
                media.revision.collect {
                    delay(250)
                    if (sessions.current.value != session) return@collect
                    val revision = media.revision.value
                    if (published == revision) return@collect
                    val offline = media.offlineLibrary(session)
                    val ids = media.downloaded(session)
                    val currentQueue = queue.state.value
                    val currentItem = currentQueue.items.getOrNull(currentQueue.currentIndex)
                    val cached = currentItem?.let { media.item(session, it.id) }
                    val lyrics = currentItem?.let { media.lyrics(session, it.id) }
                    if (sessions.current.value != session) return@collect
                    publishDownloads(offline, ids, media.downloadedCollections(session), revision)
                    published = revision
                    val latest = queue.state.value
                    if (lyrics != null && latest.items.getOrNull(latest.currentIndex)?.id == currentItem?.id)
                        playback.setLyrics(lyrics)
                    if (cached != null && latest.items.any { it.id == cached.id && it != cached }) {
                        queue.replace(
                            latest.copy(
                                items = latest.items.map { if (it.id == cached.id) cached else it }
                            )
                        )
                    }
                }
            }
        }
        jobs += scope.launch {
            while (isActive) {
                sessions.current.value?.let { session ->
                    try {
                        if (media.schedulesMetadataInBackground)
                            media.resumeDownloads(session)
                        else
                            media.refresh(session)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        // Periodic offline refresh is best effort; feature refresh exposes errors.
                    }
                }
                delay(15 * 60 * 1000L)
            }
        }
        return this
    }

    private fun cacheLimit(setting: String?, defaultGiB: Long): Long {
        val number = setting?.substringBefore(' ')?.toLongOrNull()
        return when {
            number == null || number !in 1L..1024L -> defaultGiB * 1024 * 1024 * 1024
            setting.endsWith(" MB") -> number * 1024 * 1024
            setting.endsWith(" GB") -> number * 1024 * 1024 * 1024
            else -> defaultGiB * 1024 * 1024 * 1024
        }
    }

    fun close() {
        jobs.forEach(Job::cancel)
        media.close()
    }
}
