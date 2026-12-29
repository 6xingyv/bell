// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mocharealm.bell.domain.playback.MusicSpectrum
import com.mocharealm.bell.ui.nav.LocalPlayerMotion
import com.mocharealm.bell.ui.nav.traceBellUi
import com.mocharealm.bell.ui.screen.player.PlayerAudioUiState
import com.mocharealm.bell.ui.screen.player.composables.MixVisual
import com.mocharealm.bell.ui.screen.player.mesh.MeshFrame
import com.mocharealm.bell.ui.screen.player.mesh.MeshScene
import com.mocharealm.bell.ui.screen.player.mesh.MeshAlbum
import com.mocharealm.bell.ui.screen.player.mesh.MeshGradientRenderer
import com.mocharealm.bell.ui.screen.player.mesh.prepareCover
import com.mocharealm.bell.ui.screen.player.mesh.runMeshFrames
import com.mocharealm.bell.ui.utils.rememberMusicSpectrum
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private data class ViewportMeshRequest(
    val album: MeshAlbum?,
    val size: IntSize,
    val playing: Boolean,
    val animate: Boolean,
    val reactive: Boolean,
    val lyrics: Boolean,
    val mix: MixVisual?,
) {
    val ready: Boolean get() = album != null && size.width > 0 && size.height > 0
}

internal class PlayerMesh {
    val scene = MeshScene()
    val worker = Dispatchers.Default.limitedParallelism(1)
    var frame by mutableStateOf<MeshFrame?>(null)
    var album: MeshAlbum? = null
    private val bySource = linkedMapOf<Pair<String, String?>, MeshAlbum>()

    fun cached(source: Pair<String, String?>): MeshAlbum? =
        bySource.remove(source)?.also { bySource[source] = it }

    fun cache(source: Pair<String, String?>, prepared: MeshAlbum) {
        bySource[source] = prepared
        if (bySource.size > 3) bySource.remove(bySource.keys.first())
    }
}

internal expect fun readMeshFile(uri: String): ByteArray

@Composable
internal fun MusicMeshBackground(
    itemId: String,
    artworkScope: MeshArtworkScope,
    source: String?,
    artworkVersion: String?,
    audio: PlayerAudioUiState,
    animate: Boolean,
    audioReactive: Boolean,
    showLyrics: Boolean,
    readVisualSpectrum: (FloatArray) -> Boolean,
    loadArtworkPixels: suspend (String) -> ByteArray,
    modifier: Modifier,
) {
    val mix = com.mocharealm.bell.ui.screen.player.composables.LocalMixVisual.current
    val motion = LocalPlayerMotion.current
    val mesh = remember(motion, artworkScope) { motion?.meshFor(artworkScope) ?: PlayerMesh() }
    val renderer = remember(mesh) { MeshGradientRenderer() }
    val layer = rememberGraphicsLayer()
    var size by remember { mutableStateOf(IntSize.Zero) }
    var album by
        remember(mesh) { mutableStateOf(mesh.album) }
    DisposableEffect(renderer, layer) { onDispose { renderer.detachLayer(layer) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var visible by
        remember(lifecycle) {
            mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            visible = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // Keep the outgoing reaction alive through Mesh's actual envelope tail, not
    // through the entire album/queue view (or an unrelated wall-clock timer).
    val fadingReaction by remember(mesh) {
        derivedStateOf { mesh.frame?.hasAudioReaction == true }
    }
    val spectrum =
        rememberMusicSpectrum(
            readVisualSpectrum,
            audioReactive && !audio.paused && visible && animate && (showLyrics || fadingReaction),
            itemId to audio.revision,
        )
    // The source resolver still notices offline revisions. A revision unrelated
    // to the current cover is not a reason to fetch/decode the same URL again.
    LaunchedEffect(source, artworkVersion, mesh, visible) {
        if (!visible) return@LaunchedEffect
        val url = source ?: return@LaunchedEffect
        val sourceKey = url to artworkVersion
        val cached = mesh.cached(sourceKey)
        if (cached != null) {
            traceBellUi({ "Bell.Artwork.MeshCacheHit" }) {}
            mesh.album = cached
            album = cached
            return@LaunchedEffect
        }
        val prepared =
            withContext(Dispatchers.IO) {
                try {
                    val bytes =
                        if (url.startsWith("file:")) readMeshFile(url.substringBefore('#'))
                        else loadArtworkPixels(url)
                    traceBellUi({ "Bell.Artwork.MeshPrepare bytes=${bytes.size}" }) {
                        prepareCover(bytes)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
        if (prepared != null) {
            mesh.cache(sourceKey, prepared)
            mesh.album = prepared
            album = prepared
        }
    }
    val playing = visible && animate && !audio.paused
    renderer.observeGpu(playing && album != null)
    if (bellUsesMeasuredDesktopViewport) {
        // A size callback wakes a settled scene, but never cancels an in-flight raster.
        val liveInputs = rememberUpdatedState(
            ViewportMeshRequest(album, IntSize.Zero, playing, animate, audioReactive, showLyrics, mix)
        )
        LaunchedEffect(mesh, visible) {
            if (!visible) return@LaunchedEffect
            fun request() = liveInputs.value.copy(size = size)
            var rendered: ViewportMeshRequest? = null
            while (isActive) {
                snapshotFlow { request() }.first { it.ready && it != rendered }
                var resetClock = true
                var moving = true
                runMeshFrames(33_333_333L, { moving }) frame@{ time ->
                    val input = request()
                    val cover = input.album
                    if (!input.ready || cover == null) {
                        moving = false
                        return@frame
                    }
                    val levels = if (input.playing && input.reactive) spectrum.value else MusicSpectrum.Zero
                    val mixProgress = input.mix?.progress?.invoke()
                    val next =
                        withContext(mesh.worker) {
                            traceBellUi({ "Bell.Mesh.Scene" }) {
                                mesh.scene.render(
                                    cover, input.size, time, input.playing, input.lyrics, levels,
                                    input.reactive, resetClock, mixProgress, smoothViewport = true,
                                )
                            }
                        }
                    mesh.frame = next
                    rendered = input
                    resetClock = false
                    moving = next.resizing || (input.animate && next.moving)
                }
            }
        }
    } else LaunchedEffect(album, playing, visible, animate, audioReactive, showLyrics, size, mix) {
        val cover = album ?: return@LaunchedEffect
        if (!visible || size == IntSize.Zero || (!animate && mesh.frame != null))
            return@LaunchedEffect
        val viewport = size
        var first = true
        var moving = true
        runMeshFrames(33_333_333L, { moving }) { time ->
            val levels = if (playing && audioReactive) spectrum.value else MusicSpectrum.Zero
            val next =
                withContext(mesh.worker) {
                    traceBellUi({ "Bell.Mesh.Scene" }) {
                        mesh.scene.render(
                            cover,
                            viewport,
                            time,
                            playing,
                            showLyrics,
                            levels,
                            audioReactive,
                            first,
                            mix?.progress?.invoke(),
                        )
                    }
                }
            mesh.frame = next
            first = false
            moving = animate && next.moving
        }
    }
    Canvas(modifier.fillMaxSize().onSizeChanged { size = it }) {
        val frame = mesh.frame
        if (frame != null) renderer.draw(this, layer, frame)
        else drawRect(androidx.compose.ui.graphics.Color(0xFF252527))
    }
}
