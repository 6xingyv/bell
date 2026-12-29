// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.desktop.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.playback.PlaybackServiceController
import com.mocharealm.bell.domain.playback.PlaybackServiceState
import com.mocharealm.bell.domain.playback.SystemMediaRemoteTarget
import com.mocharealm.bell.domain.repository.ArtworkRepository
import com.mocharealm.bell.domain.repository.RemoteTransport
import java.awt.Window
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.logging.Logger
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class DesktopMediaStatus { Idle, Buffering, Playing, Paused }
internal enum class DesktopMediaAction { Play, Pause, Next, Previous, Seek, Stop }

internal data class DesktopMediaState(
    val revision: Long,
    val title: String,
    val artist: String,
    val album: String,
    val status: DesktopMediaStatus,
    val positionMs: Long,
    val durationMs: Long,
    val canSeek: Boolean,
)

internal data class DesktopMediaCommand(
    val action: DesktopMediaAction,
    val revision: Long,
    val positionMs: Long = 0,
)

internal interface DesktopMediaSessionBackend : AutoCloseable {
    fun update(state: DesktopMediaState)
    fun updateArtwork(revision: Long, bytes: ByteArray?)
}

internal fun interface DesktopMediaSessionFactory {
    fun open(onCommand: (DesktopMediaCommand) -> Unit): DesktopMediaSessionBackend?
}

private const val MaxArtworkBytes = 4 * 1024 * 1024
private const val TimelineIntervalMs = 500L
private val mediaLog = Logger.getLogger("com.mocharealm.bell.desktop.media")

/** A single session per real main window, not per page or per AWT focus transition. */
@Composable
internal fun DesktopSystemMediaSession(
    owner: Window,
    playback: PlaybackServiceController,
    artwork: ArtworkRepository,
) {
    var displayable by remember(owner) { mutableStateOf(owner.isDisplayable) }
    DisposableEffect(owner) {
        val listener = HierarchyListener { event ->
            if (event.changeFlags and HierarchyEvent.DISPLAYABILITY_CHANGED.toLong() != 0L)
                displayable = owner.isDisplayable
        }
        owner.addHierarchyListener(listener)
        displayable = owner.isDisplayable
        onDispose { owner.removeHierarchyListener(listener) }
    }
    LaunchedEffect(owner, displayable, playback, artwork) {
        if (!displayable) return@LaunchedEffect
        val factory = prepareWindowsMediaSession(owner) ?: prepareMacMediaSession(owner) ?: return@LaunchedEffect
        runMediaSession(factory, playback, artwork)
    }
}

private data class TrackIdentity(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val primaryTag: String?,
    val remoteTarget: SystemMediaRemoteTarget?,
    val remoteEntryId: String?,
)

private fun Item.mediaIdentity(state: PlaybackServiceState) =
    TrackIdentity(id, name, artist.orEmpty(), album.orEmpty(), imageTags["Primary"], state.remoteTarget, state.remoteEntryId)
private fun PlaybackServiceState.mediaItem(): Item? = current.takeIf { sessionAvailable }

private class StoppedTrack(val track: TrackIdentity, var observedPaused: Boolean)

private suspend fun runMediaSession(
    factory: DesktopMediaSessionFactory,
    playback: PlaybackServiceController,
    artwork: ArtworkRepository,
) {
    val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "Bell system media").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    val commands = Channel<DesktopMediaCommand>(Channel.BUFFERED)
    var backend: DesktopMediaSessionBackend? = null
    try {
        // Assign inside the worker block: cancellation during withContext's return
        // must not drop a native handle acquired just before the window closed.
        withContext(worker) { backend = factory.open { commands.trySend(it) } }
        val session = backend ?: return
        mediaLog.info("System media session attached to Bell's main window")
        coroutineScope {
            var lastTrack: TrackIdentity? = null
            var lastState: DesktopMediaState? = null
            var publishedAtMs = 0L
            var revision = 0L
            var coverJob: Job? = null
            val stoppedTrack = MutableStateFlow<StoppedTrack?>(null)

            launch {
                for (command in commands) {
                    val state = lastState ?: continue
                    val current = playback.playbackServiceState.value
                    val track = current.mediaItem()?.mediaIdentity(current) ?: continue
                    if (state.revision == 0L || command.revision != state.revision || lastTrack != track) continue
                    when (command.action) {
                        DesktopMediaAction.Play -> playback.performMediaCommand(current, RemoteTransport.Unpause)
                        DesktopMediaAction.Pause -> playback.performMediaCommand(current, RemoteTransport.Pause)
                        DesktopMediaAction.Next -> playback.performMediaCommand(current, RemoteTransport.NextTrack)
                        DesktopMediaAction.Previous -> playback.performMediaCommand(current, RemoteTransport.PreviousTrack)
                        DesktopMediaAction.Seek -> if (state.canSeek) playback.performMediaCommand(
                            current, RemoteTransport.Seek, command.positionMs.coerceIn(0L, state.durationMs),
                        )
                        DesktopMediaAction.Stop -> {
                            val accepted = playback.performMediaCommand(current, RemoteTransport.Stop)
                            if (accepted && current.remoteTarget == null)
                                stoppedTrack.value = StoppedTrack(track, current.audio.paused)
                        }
                    }
                }
            }

            combine(playback.playbackServiceState, stoppedTrack, ::Pair).collect { (current, stopped) ->
                val sourceItem = current.mediaItem()
                val sourceTrack = sourceItem?.mediaIdentity(current)
                var hiddenAfterStop = false
                if (stopped != null) {
                    if (stopped.track != sourceTrack || (stopped.observedPaused && !current.audio.paused && !current.buffering))
                        stoppedTrack.value = null
                    else {
                        if (current.audio.paused) stopped.observedPaused = true
                        hiddenAfterStop = true
                    }
                }
                val item = sourceItem.takeUnless { hiddenAfterStop }
                val track = item?.mediaIdentity(current)
                val changedTrack = track != lastTrack
                if (changedTrack) {
                    coverJob?.cancel()
                    lastTrack = track
                    ++revision
                }

                val audio = current.audio
                val status = when {
                    track == null -> DesktopMediaStatus.Idle
                    current.buffering || audio.buffering -> DesktopMediaStatus.Buffering
                    audio.paused || audio.ended || audio.failed -> DesktopMediaStatus.Paused
                    else -> DesktopMediaStatus.Playing
                }
                val duration = if (track == null) 0L else (audio.durationMs.takeIf { it > 0 } ?: item.durationMs)
                    .coerceIn(0L, Long.MAX_VALUE / 10_000L)
                val position = audio.positionMs.coerceIn(0L, duration)
                val next = DesktopMediaState(
                    if (track == null) 0L else revision, track?.title.orEmpty(), track?.artist.orEmpty(), track?.album.orEmpty(),
                    status, position, duration,
                    current.canSeek && duration > 0 && status != DesktopMediaStatus.Buffering && !audio.failed,
                )
                val wallMs = System.nanoTime() / 1_000_000L
                val previous = lastState
                val elapsed = (wallMs - publishedAtMs).coerceAtLeast(0L)
                val positionOnly = previous?.copy(positionMs = next.positionMs) == next
                val due = previous != next && (!positionOnly || status != DesktopMediaStatus.Playing ||
                    elapsed >= TimelineIntervalMs || abs(position - (previous.positionMs + elapsed)) > TimelineIntervalMs)
                if (due) {
                    withContext(worker) { session.update(next) }
                    lastState = next
                    publishedAtMs = wallMs
                }
                if (changedTrack && item != null) {
                    val coverRevision = revision
                    coverJob = launch {
                        val bytes = try {
                            withContext(Dispatchers.IO) {
                                val key = playback.artwork(item, 512) ?: return@withContext null
                                readMediaArtwork(artwork, key)
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            null
                        }
                        ensureActive()
                        if (bytes != null && coverRevision == revision && lastTrack == track) {
                            withContext(worker) { session.updateArtwork(coverRevision, bytes) }
                        }
                    }
                }
            }
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: RuntimeException) {
        // OS session failure must not interfere with Bell playback or window startup.
        mediaLog.warning("System media session unavailable: " + error.message)
    } finally {
        commands.close()
        try {
            withContext(NonCancellable + worker) { backend?.close() }
        } finally {
            worker.close()
        }
    }
}

private suspend fun readMediaArtwork(repository: ArtworkRepository, key: String): ByteArray? {
    val bytes = if (key.startsWith("file:")) {
        val path = Path.of(URI(key.substringBefore('#')))
        if (Files.size(path) > MaxArtworkBytes) return null
        Files.newInputStream(path).use { it.readNBytes(MaxArtworkBytes + 1) }
    } else repository.load(key)
    return bytes.takeIf { it.isNotEmpty() && it.size <= MaxArtworkBytes }
}
