// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.network.JellyfinApi
import com.mocharealm.bell.data.network.configureClient
import com.mocharealm.bell.data.network.repositories
import com.mocharealm.bell.data.storage.ClientPreferencesStorage
import com.mocharealm.bell.data.storage.PersistentActiveSessionRepository
import com.mocharealm.bell.data.storage.PersistentClientPreferencesRepository
import com.mocharealm.bell.data.storage.SessionStore
import com.mocharealm.bell.di.bellModule
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.playback.AudioPlayer
import com.mocharealm.bell.domain.playback.AudioSnapshot
import com.mocharealm.bell.domain.playback.MediaLibraryLifecycle
import com.mocharealm.bell.domain.playback.PlaybackApplicationLifecycle
import com.mocharealm.bell.domain.playback.PlaybackCheckpoint
import com.mocharealm.bell.domain.playback.PlaybackCheckpointCoordinator
import com.mocharealm.bell.domain.playback.PlaybackNavigationController
import com.mocharealm.bell.domain.playback.PlaybackQueueController
import com.mocharealm.bell.domain.playback.PlaybackQueueEditor
import com.mocharealm.bell.domain.playback.PlaybackRuntimeController
import com.mocharealm.bell.domain.playback.PlaybackSessionController
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import com.mocharealm.bell.domain.repository.StreamRepository
import com.mocharealm.bell.domain.usecase.AccountSessionCoordinator
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.koin.dsl.koinApplication

class PlaybackRestoreTest {
    private val session = Session("http://restore.test", "fixture", User("u"), "device")
    private val songs = (1..3).map { Item("song$it", "Song $it", ticks = 900_000_000) }

    private class Player : AudioPlayer {
        @Volatile var position = 0L
        @Volatile var duration = 0L
        @Volatile var paused = true
        val played = MutableStateFlow("")

        override suspend fun play(url: String, durationMs: Long) {
            position = 0
            duration = durationMs
            paused = false
            played.value = url
        }

        override fun pause(paused: Boolean) {
            this.paused = paused
        }

        override fun seek(positionMs: Long) {
            position = positionMs
        }

        override fun snapshot() = AudioSnapshot(position, duration, paused)

        override fun stop() {
            paused = true
        }

        override fun close() {
            stop()
        }
    }

    private class Library(@Volatile var saved: PlaybackCheckpoint?) :
        LocalMediaLibrary, com.mocharealm.bell.domain.playback.PlaybackCheckpointStore {
        override val revision = MutableStateFlow(0)
        val prefetched = MutableStateFlow<String?>(null)

        override suspend fun source(streams: StreamRepository, session: Session, item: Item) =
            PlaybackSource("file:/offline/${item.id}", item.id)

        override suspend fun loadPlayback(session: Session) = saved

        override suspend fun savePlayback(session: Session, playback: PlaybackCheckpoint) {
            saved = playback
        }

        override suspend fun prefetch(session: Session, item: Item) {
            prefetched.value = item.id
        }
    }

    private fun store() =
        object : SessionStore, ClientPreferencesStorage {
            private val preferences = mutableMapOf<String, String>()

            override val deviceId = "device"

            override fun load() = session

            override fun save(session: Session?) {}

            override fun loadPreferences() = preferences.toMap()

            override fun savePreference(key: String, value: String) {
                preferences[key] = value
            }

            override fun removePreference(key: String) {
                preferences.remove(key)
            }
        }

    private data class Graph(
        val application: org.koin.core.KoinApplication,
        val scope: CoroutineScope,
        val client: HttpClient,
        val runtime: PlaybackRuntimeController,
        val session: PlaybackSessionController,
        val queue: PlaybackQueueController,
        val navigation: PlaybackNavigationController,
        val checkpoints: PlaybackCheckpointCoordinator,
    ) {
        fun close() {
            application.koin.get<AccountSessionCoordinator>().close()
            application.koin.get<PlaybackApplicationLifecycle>().close()
            application.koin.get<MediaLibraryLifecycle>().close()
            scope.cancel()
            application.close()
            client.close()
        }
    }

    private fun graph(media: Library, player: Player): Graph {
        val client =
            HttpClient(MockEngine { respond("offline", HttpStatusCode.ServiceUnavailable) }) {
                configureClient(this)
            }
        val sessionStore = store()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val application = koinApplication {
            modules(
                bellModule(
                    repositories = JellyfinApi(client).repositories(),
                    sessions = PersistentActiveSessionRepository(sessionStore),
                    clientPreferences = PersistentClientPreferencesRepository(sessionStore),
                    deviceId = sessionStore.deviceId,
                    player = player,
                    media = media,
                    scope = scope,
                )
            )
        }
        val koin = application.koin
        val graph =
            Graph(
                application,
                scope,
                client,
                koin.get(),
                koin.get(),
                koin.get(),
                koin.get(),
                koin.get(),
            )
        koin.get<PlaybackApplicationLifecycle>()
        koin.get<MediaLibraryLifecycle>()
        koin.get<AccountSessionCoordinator>()
        return graph
    }

    private suspend fun waitForCurrent(graph: Graph, id: String) {
        withTimeout(3000) {
            graph.queue.state.first { it.items.getOrNull(it.currentIndex)?.id == id }
        }
    }

    @Test
    fun restoresPausedQueueModesAndProgressThenResumesTheSameLocalTrack() = runBlocking {
        val media = Library(PlaybackCheckpoint(songs, 1, 12345, true, true, true))
        val player = Player()
        val graph = graph(media, player)
        try {
            waitForCurrent(graph, "song2")
            val state = graph.session.state.value
            assertTrue(graph.runtime.playback.value.paused)
            assertTrue(state.shuffle && state.repeat && state.repeatOne)
            assertEquals(12345L, graph.runtime.playback.value.positionMs)
            assertEquals(songs, graph.queue.state.value.items)
            assertEquals("", player.played.value)
            delay(200)
            assertEquals(12345L, graph.runtime.playback.value.positionMs)
            graph.runtime.togglePlayback()
            withTimeout(3000) {
                player.played.first { it == "file:/offline/song2" }
            }
            graph.checkpoints.persist()
            assertEquals(12345L, media.saved!!.positionMs)
        } finally {
            graph.close()
        }
    }

    @Test
    fun nearTheEndPrefetchesTheActualNextShuffleChoice() = runBlocking {
        val media = Library(PlaybackCheckpoint(songs, 0, 0, true))
        val player = Player()
        val graph = graph(media, player)
        try {
            waitForCurrent(graph, "song1")
            graph.runtime.togglePlayback()
            withTimeout(3000) { player.played.first { it.isNotEmpty() } }
            player.position = 80_000
            val planned = withTimeout(3000) { media.prefetched.filterNotNull().first() }
            val queue = graph.queue.state.value
            assertEquals(planned, queue.items[queue.currentIndex + 1].id)
            graph.navigation.next(automatic = true)
            waitForCurrent(graph, planned)
            assertEquals(
                planned,
                graph.queue.state.value.items[graph.queue.state.value.currentIndex].id,
            )
        } finally {
            graph.close()
        }
    }

    @Test
    fun restoredShuffleRepeatOneDoesNotAdvanceSwipePreviewOrStartPlayback() = runBlocking {
        val media = Library(PlaybackCheckpoint(songs, 1, 12345, repeat = true, repeatOne = true))
        val player = Player()
        val graph = graph(media, player)
        try {
            waitForCurrent(graph, "song2")
            val queue = graph.queue.state.value
            assertEquals(
                2,
                PlaybackQueueEditor.nextIndex(
                    queue.currentIndex,
                    queue.items.size,
                    graph.session.state.value.repeat,
                    graph.session.state.value.repeatOne,
                    automatic = false,
                ),
            )
            assertEquals(0, (queue.currentIndex - 1).coerceAtLeast(0))
            assertEquals("", player.played.value)
            assertEquals(12345L, graph.runtime.playback.value.positionMs)
        } finally {
            graph.close()
        }
    }
}
