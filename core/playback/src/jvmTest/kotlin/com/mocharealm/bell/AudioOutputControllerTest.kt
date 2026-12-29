// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.playback.AudioOutputController
import com.mocharealm.bell.domain.playback.AudioPlayer
import com.mocharealm.bell.domain.playback.AudioSnapshot
import com.mocharealm.bell.domain.playback.OutputLayout
import com.mocharealm.bell.domain.playback.OutputSelection
import com.mocharealm.bell.domain.repository.ClientPreferencesRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudioOutputControllerTest {
    private class Engine : AudioPlayer {
        var accept = true
        var pending: CompletableDeferred<Boolean>? = null
        val requests = mutableListOf<OutputLayout>()

        override suspend fun setOutputLayout(layout: OutputLayout): Boolean {
            requests += layout
            return pending?.await() ?: accept
        }

        override suspend fun play(url: String, durationMs: Long) = Unit
        override fun snapshot() = AudioSnapshot()
        override fun pause(paused: Boolean) = Unit
        override fun seek(positionMs: Long) = Unit
        override fun stop() = Unit
        override fun close() = Unit
    }

    private class Preferences(initial: String? = null) : ClientPreferencesRepository {
        var writable = true
        override val values = MutableStateFlow(
            if (initial != null) mapOf("audio.output.layout" to initial) else emptyMap()
        )

        override fun set(key: String, value: String) {
            check(writable)
            values.value += key to value
        }

        override fun remove(keys: Set<String>) {
            values.value -= keys
        }
    }

    @Test
    fun automaticOrUnknownDoesNotReopenAndUnknownFactsStayAbsent() = runTest {
        for (initial in listOf(null, "auto", "bad")) {
            val engine = Engine()
            val control = AudioOutputController(this, engine, Preferences(initial))
            control.select(OutputLayout.Automatic)
            control.awaitSelection()
            assertEquals(OutputSelection(), control.state.value)
            assertTrue(engine.requests.isEmpty())
            assertNull(control.snapshot())
        }
    }

    @Test
    fun pendingChangeDoesNotPublishOrPersistPrematurely() = runTest {
        val preferences = Preferences()
        val engine = Engine()
        val gate = CompletableDeferred<Boolean>()
        engine.pending = gate
        val control = AudioOutputController(this, engine, preferences)
        control.select(OutputLayout.Surround514)
        control.select(OutputLayout.Stereo)
        assertTrue(control.state.value.applying)
        assertEquals(OutputLayout.Automatic, control.state.value.layout)
        assertTrue(preferences.values.value.isEmpty())
        gate.complete(true)
        control.awaitSelection()
        assertEquals(listOf(OutputLayout.Surround514), engine.requests)
        assertEquals(OutputSelection(OutputLayout.Surround514), control.state.value)
        assertEquals("5.1.4", preferences.values.value["audio.output.layout"])
    }

    @Test
    fun acceptedPreferenceRestoresAndRejectedChangeKeepsIt() = runTest {
        val preferences = Preferences("7.1")
        val engine = Engine()
        val control = AudioOutputController(this, engine, preferences)
        control.awaitSelection()
        assertEquals(OutputSelection(OutputLayout.Surround71), control.state.value)
        engine.accept = false
        control.select(OutputLayout.Surround51)
        control.awaitSelection()
        assertEquals(OutputLayout.Surround51, control.state.value.rejected)
        assertEquals(OutputLayout.Surround71, control.state.value.layout)
        assertEquals("7.1", preferences.values.value["audio.output.layout"])
        engine.accept = true
        control.select(OutputLayout.Automatic)
        control.awaitSelection()
        assertEquals(OutputSelection(), control.state.value)
        assertEquals("auto", preferences.values.value["audio.output.layout"])
    }

    @Test
    fun failedRestoreReturnsToAutomaticAndDoesNotLoop() = runTest {
        val preferences = Preferences("7.1.4")
        val engine = Engine().apply { accept = false }
        val control = AudioOutputController(this, engine, preferences)
        control.awaitSelection()
        assertEquals(OutputSelection(rejected = OutputLayout.Surround714), control.state.value)
        AudioOutputController(this, engine, preferences).awaitSelection()
        assertEquals(listOf(OutputLayout.Surround714), engine.requests)
    }

    @Test
    fun retryingPersistenceDoesNotReopenTheDevice() = runTest {
        val preferences = Preferences().apply { writable = false }
        val engine = Engine()
        val control = AudioOutputController(this, engine, preferences)
        control.select(OutputLayout.Mono)
        control.awaitSelection()
        assertTrue(control.state.value.saveFailed)
        preferences.writable = true
        control.select(OutputLayout.Mono)
        control.awaitSelection()
        assertFalse(control.state.value.saveFailed)
        assertEquals(listOf(OutputLayout.Mono), engine.requests)
        assertEquals("mono", preferences.values.value["audio.output.layout"])
    }
}
