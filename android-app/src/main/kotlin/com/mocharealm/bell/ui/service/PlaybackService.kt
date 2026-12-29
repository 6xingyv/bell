// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.LruCache
import com.mocharealm.bell.R
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.playback.SyncPlayPlaybackCoordinator
import com.mocharealm.bell.domain.playback.PlaybackServiceController
import com.mocharealm.bell.domain.playback.PlaybackServiceState
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.ArtworkRepository
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import com.mocharealm.bell.domain.time.monotonicMillis
import kotlin.math.abs
import com.mocharealm.bell.domain.repository.RemoteTransport
import com.mocharealm.bell.ui.MainActivity
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext

class PlaybackService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val playback: PlaybackServiceController
        get() = GlobalContext.get().get()

    private val artworkRepository: ArtworkRepository
        get() = GlobalContext.get().get()

    private lateinit var session: MediaSession
    private lateinit var focus: AudioFocusRequest
    private var interrupted = false
    private var focusRequested = false
    private var startedForLocal = false
    private var hasStarted = false
    private var foreground = false
    private var idleDemotion: Job? = null
    private var lastMedia: MediaAnchor? = null
    private var lastArtworkRevision: Int? = null
    private var lastMetadata: VisibleMetadata? = null
    private var lastNotification: VisibleNotification? = null

    private data class MediaAnchor(val status: Int, val actions: Long, val revision: Long, val position: Long, val at: Long)
    private data class VisibleMetadata(val title: String?, val artist: String?, val album: String?, val duration: Long)
    private data class VisibleNotification(val title: String?, val artist: String?, val paused: Boolean)
    private var published = PlaybackServiceState()
    private var mediaEpoch = 0L
    private val serviceInstance = UUID.randomUUID().toString()
    private var artworkJob: Job? = null
    private data class ArtworkOwner(val protocol: ServerProtocol, val server: String, val user: String)
    private data class ArtworkKey(val url: String, val version: String?)
    private fun Session.artworkOwner() = ArtworkOwner(protocol, storageServer, user.id)

    private var artworkOwner: ArtworkOwner? = null
    private var artworkKey: ArtworkKey? = null
    private var artwork: Bitmap? = null
    private val artworkCache =
        object : LruCache<ArtworkKey, Bitmap>(8 * 1024 * 1024) {
            override fun sizeOf(key: ArtworkKey, value: Bitmap) = value.allocationByteCount
        }
    private lateinit var wake: PowerManager.WakeLock
    private val noisy =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (!playback.localPlaybackServiceState.value.audio.paused) playback.setPaused(true)
            }
        }

    override fun onCreate() {
        super.onCreate()
        wake =
            getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Bell:playback")
                .apply { setReferenceCounted(false) }
        registerReceiver(
            noisy,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            RECEIVER_NOT_EXPORTED,
        )
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(
                NotificationChannel(
                    "playback",
                    getString(R.string.playback_channel),
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
        session =
            MediaSession(this, getString(R.string.app_name)).apply {
                setCallback(
                    object : MediaSession.Callback() {
                        override fun onPlay() {
                            playback.performMediaCommand(published, RemoteTransport.Unpause)
                        }

                        override fun onPause() {
                            playback.performMediaCommand(published, RemoteTransport.Pause)
                        }

                        override fun onSkipToNext() {
                            playback.performMediaCommand(published, RemoteTransport.NextTrack)
                        }

                        override fun onSkipToPrevious() {
                            playback.performMediaCommand(published, RemoteTransport.PreviousTrack)
                        }

                        override fun onSeekTo(pos: Long) {
                            if (published.canSeek && !published.buffering)
                                playback.performMediaCommand(published, RemoteTransport.Seek, pos)
                        }

                        override fun onStop() {
                            val expected = published
                            if (playback.performMediaCommand(expected, RemoteTransport.Stop) &&
                                expected.remoteTarget == null
                            ) {
                                // A group command is routed above. Local audio must also park
                                // immediately rather than depending on its network round trip.
                                playback.pauseLocalOutput()
                                stopMediaService()
                            }
                        }
                    }
                )
            }
        val audio = getSystemService(AudioManager::class.java)
        focus =
            AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setOnAudioFocusChangeListener { change ->
                    if (!focusRequested) return@setOnAudioFocusChangeListener
                    when (change) {
                        AudioManager.AUDIOFOCUS_LOSS -> {
                            interrupted = false
                            playback.setPaused(true)
                        }
                        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                            interrupted = !playback.localPlaybackServiceState.value.audio.paused
                            playback.setPaused(true)
                        }
                        AudioManager.AUDIOFOCUS_GAIN ->
                            if (interrupted) {
                                interrupted = false
                                playback.setPaused(false)
                            }
                    }
                }
                .build()
        val artworkRevision = GlobalContext.get().get<LocalMediaLibrary>().revision
        val listening = GlobalContext.get().get<SyncPlayPlaybackCoordinator>().state
            .map { it.active || it.busy }.distinctUntilChanged()
        val accounts = GlobalContext.get().get<ActiveSessionRepository>().current
        val owner = accounts.map { it?.artworkOwner() }.distinctUntilChanged()
        scope.launch {
            combine(playback.playbackServiceState, playback.localPlaybackServiceState,
                artworkRevision, combine(listening, owner, ::Pair)
            ) { state, local, revision, (group, artworkOwner) ->
                ServiceUpdate(state, local, revision, group, artworkOwner)
            }.collect { (state, local, revision, group, owner) ->
                updateLocalOwnership(local, state.remoteTarget != null,
                    group || owner?.protocol == ServerProtocol.Jellyfin)
                val item = state.current.takeIf { state.sessionAvailable }
                val previous = published
                val ownerChanged = artworkOwner != owner
                artworkOwner = owner
                val identityChanged = ownerChanged || previous.current?.id != item?.id ||
                    previous.remoteTarget != state.remoteTarget || previous.remoteEntryId != state.remoteEntryId ||
                    previous.localEntryKey != state.localEntryKey
                if (identityChanged) ++mediaEpoch
                published = state.copy(current = item)
                if (session.isActive != (item != null)) session.isActive = item != null
                val status = when {
                    item == null -> PlaybackState.STATE_NONE
                    state.buffering || state.audio.buffering -> PlaybackState.STATE_BUFFERING
                    state.audio.paused || state.audio.ended || state.audio.failed -> PlaybackState.STATE_PAUSED
                    else -> PlaybackState.STATE_PLAYING
                }
                updateTransport(published, status, identityChanged)
                val imageKey = if (identityChanged || lastArtworkRevision != revision ||
                    previous.current?.artworkVersion != item?.artworkVersion ||
                    previous.current?.albumId != item?.albumId
                ) item?.let { track ->
                    playback.artwork(track, 512)?.let { url -> ArtworkKey(url, track.artworkVersion) }
                } else artworkKey
                lastArtworkRevision = revision
                val artworkChanged = identityChanged || imageKey != artworkKey
                if (artworkChanged) {
                    artworkJob?.cancel()
                    if (ownerChanged || previous.remoteTarget != state.remoteTarget) artworkCache.evictAll()
                    artworkKey = imageKey
                    artwork = imageKey?.let(artworkCache::get)
                    val requestedEpoch = mediaEpoch
                    if (imageKey != null && artwork == null)
                        artworkJob = scope.launch {
                            val bitmap =
                                withContext(Dispatchers.IO) {
                                    try {
                                        val bytes =
                                            if (imageKey.url.startsWith("file:"))
                                                java.io
                                                    .File(
                                                        java.net.URI(imageKey.url.substringBefore('#'))
                                                    )
                                                    .readBytes()
                                            else artworkRepository.load(imageKey.url)
                                        val bounds =
                                            BitmapFactory.Options().apply {
                                                inJustDecodeBounds = true
                                            }
                                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                                        val options =
                                            BitmapFactory.Options().apply {
                                                inSampleSize = 1
                                                while (
                                                    bounds.outWidth / inSampleSize > 1024 ||
                                                        bounds.outHeight / inSampleSize > 1024
                                                ) inSampleSize *= 2
                                            }
                                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        null
                                    }
                                }
                            ensureActive()
                            if (mediaEpoch == requestedEpoch && artworkKey == imageKey && bitmap != null &&
                                accounts.value?.artworkOwner() == owner
                            ) {
                                artworkCache.put(imageKey, bitmap)
                                artwork = bitmap
                                val latest = published
                                updateMetadata(latest)
                                getSystemService(NotificationManager::class.java)
                                    .notify(1, notification(latest))
                            }
                        }
                }
                val detail = VisibleMetadata(item?.name,
                    if (item === previous.current && lastMetadata != null) lastMetadata?.artist else item?.artist,
                    item?.album,
                    if (item == null) 0L else state.audio.durationMs.takeIf { it > 0 } ?: item.durationMs)
                if (artworkChanged || detail != lastMetadata) {
                    lastMetadata = detail
                    updateMetadata(published)
                }
                val panel = VisibleNotification(detail.title, detail.artist,
                    state.audio.paused || state.audio.ended || state.audio.failed)
                if (hasStarted && (artworkChanged || panel != lastNotification)) {
                    lastNotification = panel
                    getSystemService(NotificationManager::class.java).notify(1, notification(published))
                }
                if (hasStarted && shouldStop(published, local, group)) stopMediaService()
            }
        }
    }

    private data class ServiceUpdate(
        val presentation: PlaybackServiceState, val local: PlaybackServiceState,
        val artworkRevision: Int, val group: Boolean, val artworkOwner: ArtworkOwner?,
    )

    private fun updateTransport(state: PlaybackServiceState, status: Int, identityChanged: Boolean) {
        val actions = if (state.current == null) 0L else PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_STOP or
            (if (state.canSeek && !state.buffering) PlaybackState.ACTION_SEEK_TO else 0L)
        val now = SystemClock.elapsedRealtime()
        val position = if (state.current == null) 0L else state.audio.positionMs
        val advancing = status == PlaybackState.STATE_PLAYING
        val age = if (advancing) (monotonicMillis() - state.audio.sampledAt).coerceIn(0L, 1_000L) else 0L
        val at = now - age
        val previous = lastMedia
        val expected = previous?.let { it.position + if (advancing) (at - it.at).coerceAtLeast(0L) else 0L }
        if (!identityChanged && previous != null && previous.actions == actions &&
            previous.status == status && previous.revision == state.audio.revision && expected != null &&
            (if (advancing) abs(position - expected) < 400L else position == expected)
        ) return
        lastMedia = MediaAnchor(status, actions, state.audio.revision, position, at)
        session.setPlaybackState(
            PlaybackState.Builder().setActions(actions)
                .setState(status, position, if (advancing) 1f else 0f, at).build()
        )
    }

    private fun startMediaForeground(state: PlaybackServiceState) {
        if (!foreground) startForeground(1, notification(state))
        foreground = true
        localForeground = startedForLocal
    }

    private fun activeLocal(state: PlaybackServiceState) =
        state.sessionAvailable && state.current != null &&
            !state.audio.paused && !state.audio.ended && !state.audio.failed

    private fun updateLocalOwnership(local: PlaybackServiceState, presentingRemote: Boolean, keepRemoteReady: Boolean) {
        if (!hasStarted) return
        val audio = getSystemService(AudioManager::class.java)
        if (activeLocal(local) && foreground) {
            idleDemotion?.cancel()
            idleDemotion = null
            if (!wake.isHeld) wake.acquire(10 * 60_000L)
            if (!focusRequested) {
                focusRequested = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                if (!focusRequested) playback.pauseLocalOutput()
            }
        } else {
            if (wake.isHeld) wake.release()
            if (focusRequested && (!interrupted || presentingRemote)) {
                interrupted = false
                focusRequested = false
                audio.abandonAudioFocusRequest(focus)
            }
            if (presentingRemote || keepRemoteReady) {
                idleDemotion?.cancel()
                idleDemotion = null
            } else if (foreground && startedForLocal && idleDemotion == null) {
                idleDemotion = scope.launch {
                    delay(60_000L)
                    if (!activeLocal(playback.localPlaybackServiceState.value) &&
                        playback.playbackServiceState.value.remoteTarget == null &&
                        GlobalContext.get().get<ActiveSessionRepository>().current.value?.protocol != ServerProtocol.Jellyfin
                    ) {
                        playback.persistPlaybackNow()
                        interrupted = false
                        if (focusRequested) {
                            focusRequested = false
                            audio.abandonAudioFocusRequest(focus)
                        }
                        // Keep the notification and active MediaSession's user-action reentry.
                        stopForeground(STOP_FOREGROUND_DETACH)
                        foreground = false
                        localForeground = false
                    }
                    idleDemotion = null
                }
            }
        }
    }

    private fun shouldStop(
        state: PlaybackServiceState,
        local: PlaybackServiceState,
        group: Boolean,
    ) = !state.sessionAvailable ||
        (!startedForLocal && (state.remoteTarget == null || state.current == null)) ||
        (startedForLocal && !group && local.current == null && state.remoteTarget == null)

    override fun onTaskRemoved(rootIntent: Intent?) {
        playback.persistPlaybackNow()
        super.onTaskRemoved(rootIntent)
    }

    private fun updateMetadata(state: PlaybackServiceState) {
        val item = state.current
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, item?.name)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, item?.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, item?.album)
                .putLong(
                    MediaMetadata.METADATA_KEY_DURATION,
                    if (item == null) 0L else state.audio.durationMs.takeIf { it > 0 } ?: item.durationMs,
                )
                .putBitmap(MediaMetadata.METADATA_KEY_ART, artwork)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artwork)
                .putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, artwork)
                .build()
        )
    }

    private fun command(action: String, request: Int) =
        PendingIntent.getService(
            this,
            request,
            Intent(this, PlaybackService::class.java).setAction(action)
                .setData(Uri.parse("bell-media://$serviceInstance/$mediaEpoch")),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun notification(state: PlaybackServiceState): Notification {
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val paused = state.audio.paused || state.audio.ended || state.audio.failed
        val builder = Notification.Builder(this, "playback")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setLargeIcon(artwork)
            .setContentTitle(state.current?.name ?: getString(R.string.app_name))
            .setContentText(state.current?.artist ?: getString(R.string.preparing_playback))
            .setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
        val style = Notification.MediaStyle().setMediaSession(session.sessionToken)
        if (state.current != null) {
            builder.addAction(
                Notification.Action.Builder(
                        android.R.drawable.ic_media_previous,
                        getString(R.string.previous_track),
                        command("previous", 1),
                    )
                    .build()
            )
            .addAction(
                Notification.Action.Builder(
                        if (paused) android.R.drawable.ic_media_play
                        else android.R.drawable.ic_media_pause,
                        if (paused) getString(R.string.play)
                        else getString(R.string.pause),
                        command("toggle", 2),
                    )
                    .build()
            )
            .addAction(
                Notification.Action.Builder(
                        android.R.drawable.ic_media_next,
                        getString(R.string.next_track),
                        command("next", 3),
                    )
                    .build()
            )
            style.setShowActionsInCompactView(0, 1, 2)
        }
        return builder.setStyle(style).build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val current = playback.playbackServiceState.value
        when (intent?.action) {
            null, ACTION_PREPARE_LOCAL_GROUP -> {
                startedForLocal = true
                startMediaForeground(current)
            }
            ACTION_SHOW_REMOTE -> startMediaForeground(current)
            else -> if (intent?.dataString == "bell-media://$serviceInstance/$mediaEpoch") {
                val command = when (intent?.action) {
                    "previous" -> RemoteTransport.PreviousTrack
                    "next" -> RemoteTransport.NextTrack
                    "toggle" -> RemoteTransport.PlayPause
                    else -> null
                }
                if (command != null) playback.performMediaCommand(published, command)
            }
        }
        hasStarted = true
        val local = playback.localPlaybackServiceState.value
        val listening = GlobalContext.get().get<SyncPlayPlaybackCoordinator>().state.value
        val group = listening.active || listening.busy
        val authorizedRemoteControl = GlobalContext.get().get<ActiveSessionRepository>().current.value?.protocol == ServerProtocol.Jellyfin
        updateLocalOwnership(local, current.remoteTarget != null, group || authorizedRemoteControl)
        if (shouldStop(current, local, group)) stopMediaService(startId)
        return START_NOT_STICKY
    }

    private fun stopMediaService(startId: Int? = null) {
        localForeground = false
        if (startId == null) stopSelf() else stopSelf(startId)
    }

    override fun onDestroy() {
        localForeground = false
        scope.cancel()
        artworkCache.evictAll()
        session.release()
        if (focusRequested) {
            focusRequested = false
            getSystemService(AudioManager::class.java).abandonAudioFocusRequest(focus)
        }
        unregisterReceiver(noisy)
        if (wake.isHeld) wake.release()
        if (startedForLocal && activeLocal(playback.localPlaybackServiceState.value))
            playback.pauseLocalOutput()
        getSystemService(NotificationManager::class.java).cancel(1)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile private var localForeground = false

        internal fun ensureLocalForeground(context: Context) {
            // A paused authorized Jellyfin/SyncPlay endpoint may already own the only valid
            // Android foreground lease. Do not send a redundant background start in that case.
            if (!localForeground)
                context.startForegroundService(Intent(context, PlaybackService::class.java))
        }

        internal const val ACTION_PREPARE_LOCAL_GROUP = "com.mocharealm.bell.action.PREPARE_LOCAL_GROUP"
        internal const val ACTION_SHOW_REMOTE = "com.mocharealm.bell.action.SHOW_REMOTE_MEDIA"
    }
}
