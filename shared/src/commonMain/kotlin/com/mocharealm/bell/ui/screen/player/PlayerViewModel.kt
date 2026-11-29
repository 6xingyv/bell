// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.ListeningState
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.PlaybackHistoryEntry
import com.mocharealm.bell.domain.playback.AudioSnapshot
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class PlayerState(
    val current: Item?,
    val queue: List<Item>,
    val queueIndex: Int,
    val audio: AudioSnapshot,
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
)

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
    val readSpectrumPower: (FloatArray) -> Boolean = {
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
    private val syncPlayGroups: SyncPlayGroupViewModel? = null,
) : FeatureViewModel<PlayerIntent>() {

    val playback: StateFlow<AudioSnapshot> =
        state
            .map { playerState -> playerState.audio }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.Eagerly, state.value.audio)

    fun loadArtwork(item: Item, width: Int, offlineOnly: Boolean): String? =
        actions.loadArtwork(item, width, offlineOnly)

    fun readSpectrumPower(output: FloatArray): Boolean = actions.readSpectrumPower(output)

    suspend fun loadArtworkPixels(url: String): ByteArray = actions.loadArtworkPixels(url)

    fun listeningAvatar(userId: String?): String? = actions.listeningAvatar(userId)

    fun miniSwipeIndex(forward: Boolean): Int? = actions.miniSwipeIndex(forward)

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
                if (nextPanel == PlayerPanel.Lyrics) actions.ensureLyrics()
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
            PlayerIntent.Toggle -> actions.toggle()
            is PlayerIntent.Seek -> actions.seek(intent.ms)
            is PlayerIntent.Next -> actions.next(intent.automatic)
            PlayerIntent.Previous -> actions.previous()
            PlayerIntent.Shuffle -> actions.shuffle()
            PlayerIntent.Repeat -> actions.repeat()
            is PlayerIntent.Remove -> actions.remove(intent.index)
            is PlayerIntent.Enqueue -> actions.enqueue(intent.item)
            is PlayerIntent.PlayNext -> actions.playNext(intent.item)
            else -> Unit
        }
    }
}
