// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.repository.ClientPreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val LayoutKey = "audio.output.layout"

data class OutputSelection(
    val layout: OutputLayout = OutputLayout.Automatic,
    val applying: Boolean = false,
    val rejected: OutputLayout? = null,
    val saveFailed: Boolean = false,
)

/** Application-scoped: navigating away must not cancel an accepted native reconfiguration. */
class AudioOutputController(
    private val scope: CoroutineScope,
    private val engine: AudioPlayer,
    private val preferences: ClientPreferencesRepository,
) {
    private val selection = MutableStateFlow(OutputSelection())
    val state = selection.asStateFlow()
    private var change: Job? = null

    init {
        val saved = preferences.values.value[LayoutKey]
        OutputLayout.entries.firstOrNull { it.key == saved && it != OutputLayout.Automatic }
            ?.let { apply(it, restoring = true) }
    }

    internal suspend fun awaitSelection() = change?.join()

    internal fun close() {
        change?.cancel()
    }

    suspend fun snapshot(): AudioOutputInfo? =
        try {
            engine.outputInfo()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        } catch (_: UnsatisfiedLinkError) {
            null // Older desktop library, without the route API.
        }

    suspend fun headphoneSpatialStatus(): HeadphoneSpatialStatus = engine.headphoneSpatialStatus()

    fun select(layout: OutputLayout) = apply(layout, restoring = false)

    private fun apply(layout: OutputLayout, restoring: Boolean) {
        val old = selection.value
        if (old.applying) return
        if (old.layout == layout && old.rejected == null && !old.saveFailed) return
        if (!selection.compareAndSet(old, OutputSelection(old.layout, applying = true))) return
        change = scope.launch {
            val accepted = try {
                old.layout == layout || engine.setOutputLayout(layout)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                false
            } catch (_: UnsatisfiedLinkError) {
                false
            }
            val active = if (accepted) layout else old.layout
            // A rejected choice must not be retried every time the process starts.
            val saveFailed = if (restoring && accepted) false else try {
                preferences.set(LayoutKey, active.key)
                false
            } catch (_: Exception) {
                true
            }
            selection.value = OutputSelection(
                layout = active,
                rejected = layout.takeUnless { accepted },
                saveFailed = saveFailed,
            )
        }
    }
}
