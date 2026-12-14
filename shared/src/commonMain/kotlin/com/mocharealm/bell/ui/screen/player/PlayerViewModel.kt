// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.ListeningState
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.PlaybackHistoryEntry
import com.mocharealm.bell.domain.playback.AudioSnapshot
import com.mocharealm.bell.domain.playback.SingingController
import com.mocharealm.bell.domain.playback.RemotePlaybackController
import com.mocharealm.bell.domain.playback.RemotePlayerTarget
import com.mocharealm.bell.domain.playback.normalizedPlaybackItemId
import com.mocharealm.bell.domain.repository.RemoteQueueMode
import com.mocharealm.bell.domain.repository.RemoteTransport
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import kotlinx.coroutines.flow.StateFlow

data class PlayerState(
    val current: Item?,
    val queue: List<Item>,
    val queueIndex: Int,
    val audio: PlayerAudioUiState,
    val lyrics: LyricDocument,
    val shuffle: Boolean,
    val repeat: Boolean,
    val repeatOne: Boolean,
    val buffering: Boolean,
    val history: List<PlaybackHistoryEntry>,
    val queueKeys: List<Long> = emptyList(),
    val manualQueueCount: Int = 0,
    val queueContext: String? = null,
    val autoPlay: Boolean = false,
    val autoMix: Boolean = false,
    val listening: ListeningState = ListeningState(),
    val currentUserId: String? = null,
    val currentUserName: String? = null,
    val artwork: MusicArtworkState = MusicArtworkState(sessionAvailable = false),
    val songs: List<Item> = emptyList(),
    val clientPreferences: Map<String, String> = emptyMap(),
    val remote: RemotePlayerTarget? = null,
)

internal fun PlayerState.displaying(target: RemotePlayerTarget?): PlayerState {
    if (target == null) return this
    val item = target.item
    val currentId = item?.id?.normalizedPlaybackItemId()
    val missingIds =
        target.entries
            .map { it.id.normalizedPlaybackItemId() }
            .filterNot { it in target.queueItems }
            .toSet()
    val localItems =
        if (missingIds.isEmpty()) emptyMap()
        else
            songs
                .filter { it.id.normalizedPlaybackItemId() in missingIds }
                .associateBy { it.id.normalizedPlaybackItemId() }
    val reported =
        target.entries.withIndex().mapNotNull { indexed ->
            val id = indexed.value.id.normalizedPlaybackItemId()
            val track = if (id == currentId) item else target.queueItems[id] ?: localItems[id]
            track?.let { IndexedValue(indexed.index, it) }
        }
    val reportedIndex =
        reported
            .indexOfFirst {
                target.playingEntryId != null &&
                    target.entries[it.index].entryId == target.playingEntryId
            }
            .takeIf { it >= 0 }
            ?: reported.indexOfFirst {
                it.value.id.normalizedPlaybackItemId() == currentId
            }
    val queue =
        if (item != null && reportedIndex < 0) listOf(IndexedValue(-1, item)) + reported
        else reported
    return copy(
        current = item,
        queue = queue.map { it.value },
        queueKeys = queue.map { it.index.toLong() },
        queueIndex = if (item == null) -1 else reportedIndex.coerceAtLeast(0),
        manualQueueCount = (queue.lastIndex - reportedIndex.coerceAtLeast(0)).coerceAtLeast(0),
        queueContext = null,
        history = emptyList(),
        shuffle = false,
        repeat = false,
        repeatOne = false,
        autoMix = false,
        autoPlay = false,
        audio =
            PlayerAudioUiState(
                paused = target.paused,
                durationMs = item?.durationMs ?: 0L,
                buffering = target.buffering,
            ),
        buffering = target.buffering,
        lyrics = if (target.showSourceTrack) lyrics else LyricDocument(),
        artwork = artwork.copy(currentId = item?.id),
        remote = target,
    )
}

enum class PlayerPanel {
    Cover,
    Lyrics,
    Queue,
}

enum class QueueConfirmation {
    History,
    Queue,
}

data class PlayerPresentation(
    val panel: PlayerPanel = PlayerPanel.Cover,
    val controlsVisible: Boolean = true,
    val queueDragging: Boolean = false,
    val queueConfirmation: QueueConfirmation? = null,
)

sealed interface PlayerIntent {
    data class QueueDragging(val active: Boolean) : PlayerIntent

    data class ConfirmClear(val kind: QueueConfirmation) : PlayerIntent

    data object DismissClear : PlayerIntent

    data object ClearConfirmed : PlayerIntent

    data class MoveQueue(val fromKey: Long, val toKey: Long) : PlayerIntent

    data class PlayHistory(val key: Long) : PlayerIntent

    data object AutoPlay : PlayerIntent

    data object AutoMix : PlayerIntent

    data class SelectPanel(val panel: PlayerPanel) : PlayerIntent

    data object RevealControls : PlayerIntent

    data object HideControls : PlayerIntent

    data object ToggleControls : PlayerIntent

    data class Play(val items: List<Item>, val index: Int = 0, val positionMs: Long = 0) :
        PlayerIntent

    data class PlayRemoteQueue(val index: Int) : PlayerIntent

    data object Toggle : PlayerIntent

    data class Seek(val ms: Long) : PlayerIntent

    data class Next(val automatic: Boolean = false) : PlayerIntent

    data object Previous : PlayerIntent

    data object Shuffle : PlayerIntent

    data object Repeat : PlayerIntent

    data class Remove(val index: Int) : PlayerIntent

    data class Enqueue(val item: Item) : PlayerIntent

    data class PlayNext(val item: Item) : PlayerIntent

    data object ResetLyricsStyle : PlayerIntent
}

internal data class PlayerActions(
    val clearHistory: () -> Unit,
    val clearQueue: () -> Unit,
    val ensureLyrics: () -> Unit,
    val moveQueue: (Long, Long) -> Unit,
    val playHistory: (Long) -> Unit,
    val toggleAutoPlay: () -> Unit,
    val toggleAutoMix: () -> Unit,
    val play: (List<Item>, Int, Long) -> Unit,
    val toggle: () -> Unit,
    val seek: (Long) -> Unit,
    val next: (Boolean) -> Unit,
    val previous: () -> Unit,
    val shuffle: () -> Unit,
    val repeat: () -> Unit,
    val remove: (Int) -> Unit,
    val enqueue: (Item) -> Unit,
    val playNext: (Item) -> Unit = {},
    val singing: SingingController? = null,
    val readVisualSpectrum: (FloatArray) -> Boolean = {
        it.fill(0f)
        false
    },
    val loadArtwork: (Item, Int, Boolean) -> String? = { _, _, _ -> null },
    val loadArtworkPixels: suspend (String) -> ByteArray = { ByteArray(0) },
    val listeningAvatar: (String?) -> String? = { null },
    val miniSwipeIndex: (Boolean) -> Int? = { null },
    val favorite: (Item) -> Unit = {},
    val setClientPreference: (String, String) -> Unit = { _, _ -> },
    val resetLyricsStyle: () -> Unit = {},
)

class PlayerViewModel
internal constructor(
    val state: StateFlow<PlayerState>,
    private val actions: PlayerActions,
    val playback: StateFlow<AudioSnapshot>,
    private val syncPlayGroups: SyncPlayGroupViewModel? = null,
    val remotePlayback: RemotePlaybackController? = null,
    private val remoteLyrics: suspend (Item) -> LyricDocument = { LyricDocument() },
) : FeatureViewModel<PlayerIntent>() {

    fun loadArtwork(item: Item, width: Int, offlineOnly: Boolean): String? =
        actions.loadArtwork(item, width, offlineOnly)

    val singing get() = actions.singing

    fun readVisualSpectrum(output: FloatArray): Boolean = actions.readVisualSpectrum(output)

    suspend fun loadArtworkPixels(url: String): ByteArray = actions.loadArtworkPixels(url)

    internal suspend fun loadRemoteLyrics(item: Item): LyricDocument = remoteLyrics(item)

    fun listeningAvatar(userId: String?): String? = actions.listeningAvatar(userId)

    fun miniSwipeIndex(forward: Boolean): Int? {
        val player = state.value
        if (player.remote != null) {
            val target = player.queueIndex + if (forward) 1 else -1
            return target.takeIf { it in player.queue.indices }
        }
        return actions.miniSwipeIndex(forward)
    }

    fun favorite(item: Item) = actions.favorite(item)

    fun setClientPreference(key: String, value: String) = actions.setClientPreference(key, value)

    fun loadListeningGroups() = syncPlayGroups?.refreshGroups()

    fun createListeningGroup(name: String) = syncPlayGroups?.create(name)

    fun joinListeningGroup(id: String) = syncPlayGroups?.join(id)

    fun leaveListeningGroup() = syncPlayGroups?.leave()

    override fun close() {
        super.close()
        syncPlayGroups?.close()
    }

    private val presentationMutable = kotlinx.coroutines.flow.MutableStateFlow(PlayerPresentation())
    val presentation: kotlinx.coroutines.flow.StateFlow<PlayerPresentation> = presentationMutable

    override fun accept(intent: PlayerIntent) {
        val current = presentationMutable.value
        when (intent) {
            is PlayerIntent.QueueDragging -> {
                presentationMutable.value = current.copy(queueDragging = intent.active)
                return
            }
            is PlayerIntent.ConfirmClear -> {
                presentationMutable.value = current.copy(queueConfirmation = intent.kind)
                return
            }
            PlayerIntent.DismissClear -> {
                presentationMutable.value = current.copy(queueConfirmation = null)
                return
            }
            PlayerIntent.ClearConfirmed -> {
                current.queueConfirmation?.let {
                    if (it == QueueConfirmation.History) actions.clearHistory()
                    else actions.clearQueue()
                }
                presentationMutable.value = current.copy(queueConfirmation = null)
                return
            }
            is PlayerIntent.SelectPanel -> {
                val nextPanel =
                    if (current.panel == intent.panel) PlayerPanel.Cover else intent.panel
                if (nextPanel == PlayerPanel.Lyrics && state.value.remote == null)
                    actions.ensureLyrics()
                presentationMutable.value =
                    current.copy(
                        panel = nextPanel,
                        controlsVisible = true,
                    )
                return
            }
            PlayerIntent.RevealControls -> {
                presentationMutable.value = current.copy(controlsVisible = true)
                return
            }
            PlayerIntent.HideControls -> {
                presentationMutable.value = current.copy(controlsVisible = false)
                return
            }
            PlayerIntent.ToggleControls -> {
                presentationMutable.value = current.copy(controlsVisible = !current.controlsVisible)
                return
            }
            else -> Unit
        }
        when (intent) {
            PlayerIntent.ResetLyricsStyle -> actions.resetLyricsStyle()
            is PlayerIntent.MoveQueue -> actions.moveQueue(intent.fromKey, intent.toKey)
            is PlayerIntent.PlayHistory -> actions.playHistory(intent.key)
            PlayerIntent.AutoPlay -> actions.toggleAutoPlay()
            PlayerIntent.AutoMix -> actions.toggleAutoMix()
            is PlayerIntent.Play -> actions.play(intent.items, intent.index, intent.positionMs)
            is PlayerIntent.PlayRemoteQueue -> {
                val player = state.value
                player.remote?.let { remote ->
                    val entryId =
                        player.queueKeys.getOrNull(intent.index)?.toInt()?.let {
                            remote.entries.getOrNull(it)?.entryId
                        }
                    remotePlayback?.playQueue(remote.id, player.queue, intent.index, entryId)
                }
            }
            PlayerIntent.Toggle ->
                if (remotePlayback?.transport(RemoteTransport.PlayPause) != true) actions.toggle()
            is PlayerIntent.Seek ->
                if (remotePlayback?.transport(RemoteTransport.Seek, intent.ms) != true)
                    actions.seek(intent.ms)
            is PlayerIntent.Next ->
                if (
                    remotePlayback?.transport(
                        RemoteTransport.NextTrack,
                        knownTracks = state.value.queue,
                    ) != true
                )
                    actions.next(intent.automatic)
            PlayerIntent.Previous ->
                if (
                    remotePlayback?.transport(
                        RemoteTransport.PreviousTrack,
                        knownTracks = state.value.queue,
                    ) != true
                )
                    actions.previous()
            PlayerIntent.Shuffle -> actions.shuffle()
            PlayerIntent.Repeat -> actions.repeat()
            is PlayerIntent.Remove -> actions.remove(intent.index)
            is PlayerIntent.Enqueue ->
                if (
                    remotePlayback?.play(listOf(intent.item), mode = RemoteQueueMode.PlayLast) !=
                        true
                )
                    actions.enqueue(intent.item)
            is PlayerIntent.PlayNext ->
                if (
                    remotePlayback?.play(listOf(intent.item), mode = RemoteQueueMode.PlayNext) !=
                        true
                )
                    actions.playNext(intent.item)
            else -> Unit
        }
    }
}
