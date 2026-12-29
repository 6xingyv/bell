// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.SwingWindow
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowDecoration
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.memory.MemoryCache
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.mocharealm.bell.data.network.createServerApi
import com.mocharealm.bell.ui.composables.desktopDeviceAppearanceIconUrls
import com.mocharealm.bell.ui.composables.desktopDeviceAppearances
import com.mocharealm.bell.data.network.networkMusicError
import com.mocharealm.bell.data.network.repositories
import com.mocharealm.bell.data.platform.DesktopAudio
import com.mocharealm.bell.data.platform.DesktopDiagnosticReporter
import com.mocharealm.bell.data.platform.DesktopSessionStore
import com.mocharealm.bell.data.platform.desktopClient
import com.mocharealm.bell.data.playback.StreamingAudioCache
import com.mocharealm.bell.data.storage.FileClientPreferencesStorage
import com.mocharealm.bell.data.storage.FileMediaLibrary
import com.mocharealm.bell.data.storage.FilePlaylistArtworkStorage
import com.mocharealm.bell.data.storage.PersistentActiveSessionRepository
import com.mocharealm.bell.data.storage.PersistentClientPreferencesRepository
import com.mocharealm.bell.di.startBell
import com.mocharealm.bell.desktop.media.DesktopSystemMediaSession
import com.mocharealm.bell.domain.model.MusicErrorMapper
import com.mocharealm.bell.domain.playback.MediaLibraryLifecycle
import com.mocharealm.bell.domain.playback.PlaybackApplicationLifecycle
import com.mocharealm.bell.domain.playback.PlaybackServiceController
import com.mocharealm.bell.domain.repository.ArtworkRepository
import com.mocharealm.bell.domain.repository.ClientPreferencesRepository
import com.mocharealm.bell.domain.usecase.AccountSessionCoordinator
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.app_name
import com.mocharealm.bell.ui.BellApp
import com.mocharealm.bell.ui.nav.BellWindowTransitionCorners
import com.mocharealm.bell.ui.nav.LocalBellDefaultWindowBackdrop
import io.github.neoruaa.glasmio.window.WindowsDecoratedMicaSurface
import io.github.neoruaa.glasmio.window.WindowMaterialStatus
import io.github.neoruaa.glasmio.window.identifyWindowsMediaSessionApp
import io.github.neoruaa.glasmio.window.WindowsWallpaperMicaOptics
import io.github.neoruaa.glasmio.window.rememberWindowsDecoratedMica
import io.github.neoruaa.glasmio.window.rememberWindowsWallpaperMica
import com.mocharealm.bell.ui.nav.rememberBellDesktopNavigation
import com.mocharealm.bell.ui.composables.DesktopAppVolume
import com.mocharealm.bell.ui.composables.DesktopAppVolumeProvider
import com.mocharealm.bell.ui.screen.downloaded.DownloadViewModel
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import com.mocharealm.bell.ui.screen.settings.BellLicenseAsset
import com.mocharealm.bell.ui.screen.settings.BellLicenseAssets
import com.mocharealm.bell.ui.screen.settings.LocalBellLicenseAssets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import org.jetbrains.compose.resources.stringResource

// Keep the server-visible machine label separate from Bell's stable device ID.
private fun desktopMachineName(): String {
    fun usableName(value: String?): String? =
        value?.trim()?.takeIf { it.isNotEmpty() &&
            !it.equals("localhost", ignoreCase = true) &&
            !it.equals("localhost.localdomain", ignoreCase = true) }
    return usableName(System.getenv("COMPUTERNAME"))
        ?: usableName(System.getenv("HOSTNAME"))
        ?: runCatching { usableName(java.net.InetAddress.getLocalHost().hostName) }.getOrNull()
        ?: "Bell"
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoilApi::class)
fun main() {
    if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
        // Skiko and Compose read "3D", while Glasmio's AppWindow bridge reads "3d".
        // Set both before the first window, including in packaged launches.
        System.setProperty("skiko.rendering.windows.direct3DSynchronousLiveResize", "true")
        System.setProperty("skiko.rendering.windows.direct3dSynchronousLiveResize", "true")
        // Match Android for identical concurrent network artwork without changing request sizes or caches.
        SingletonImageLoader.setSafe { context ->
            ImageLoader.Builder(context)
                .memoryCache {
                    MemoryCache.Builder()
                        .maxSizeBytes(96L * 1024L * 1024L)
                        .build()
                }
                .components {
                    add(KtorNetworkFetcherFactory(concurrentRequestStrategy = { DeDupeConcurrentRequestStrategy() }))
                }
                .build()
        }
    }
    identifyWindowsMediaSessionApp()
    // Keep Compose's default for real dialogs; Bell's anchored menus have their own in-scene host.
    if (System.getProperty("compose.layers.type") == null) {
        System.setProperty("compose.layers.type", "WINDOW")
    }
    val client = desktopClient()
    val root = java.io.File(System.getProperty("user.home"), ".jellify")
    var engineDiagnostics: (() -> String)? = null
    val diagnostics =
        DesktopDiagnosticReporter(
            java.io.File(root, "diagnostics"),
            System.getProperty("jellify.version", "unknown"),
        ) {
            engineDiagnostics?.invoke() ?: "unavailable\n"
        }
    diagnostics.initialize()
    val cache =
        StreamingAudioCache(
            java.io.File(
                System.getProperty("jellify.cacheDir", java.io.File(root, "cache").path),
                "audio-stream",
            ),
            client,
            diagnostics = diagnostics,
        )
    val sessionStore = DesktopSessionStore()
    val audio = DesktopAudio(client, cache).also { engineDiagnostics = it::diagnosticSummary }
    val volume = DesktopAppVolume(audio::setVolume)
    val remoteVolume = volume.takeIf { it.available }
    val hostName = desktopMachineName()
    val deviceName = { hostName }
    val deviceAppearance = desktopDeviceAppearances()
    val api =
        createServerApi(
            client,
            deviceName = deviceName,
            supportsVolumeControl = remoteVolume != null,
            preferencesStorage = FileClientPreferencesStorage(root.resolve("server-library.json")),
            playlistArtwork = FilePlaylistArtworkStorage(root.resolve("playlist-covers")),
            deviceIconUrls = desktopDeviceAppearanceIconUrls(deviceAppearance),
        )
    val media =
        FileMediaLibrary(
            java.io.File(root, "media"),
            cache,
            diagnostics = diagnostics,
            offlineMediaSource = api,
        )
    val koin =
        startBell(
            api.repositories(),
            PersistentActiveSessionRepository(sessionStore),
            PersistentClientPreferencesRepository(sessionStore),
            sessionStore.deviceId,
            audio,
            media,
            diagnostics,
            deviceVolume = remoteVolume,
            errorMapper = MusicErrorMapper(::networkMusicError),
            deviceName = deviceName,
            deviceAppearance = deviceAppearance,
        )
    application {
        val navigation = rememberBellDesktopNavigation()
        val title = stringResource(Res.string.app_name)
        val state = rememberWindowState(width = 1100.dp, height = 820.dp)
        val useAppWindowCaption = remember { desktopAppWindowCaptionOptIn() }
        val useHostAcrylic = remember { !useAppWindowCaption && desktopHostAcrylicOptIn() }
        val closing = remember { java.util.concurrent.atomic.AtomicBoolean() }
        val close: () -> Unit = {
            if (closing.compareAndSet(false, true)) {
                koin.koin.get<AccountSessionCoordinator>().close()
                koin.koin.get<PlaybackApplicationLifecycle>().close()
                koin.koin.get<MediaLibraryLifecycle>().close()
                koin.koin.get<LibraryViewModel>().close()
                koin.koin.get<DownloadViewModel>().close()
                koin.koin.get<CoroutineScope>().cancel()
                client.close()
                diagnostics.markNormalExit()
                exitApplication()
            }
        }
        val mica = remember { WindowsDecoratedMicaSurface() }
        val micaAllowed = remember { System.getenv("BELL_WINDOWS_MICA") != "0" }
        val windowIcon = remember {
            object {}.javaClass.getResourceAsStream("/bell-icon.png")?.use { stream ->
                BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(stream.readBytes()).toComposeImageBitmap())
            }
        }
        SwingWindow(
            onKeyEvent = navigation::onKeyEvent,
            onCloseRequest = close,
            title = title,
            icon = windowIcon,
            state = state,
            decoration = if (useHostAcrylic) WindowDecoration.Undecorated() else WindowDecoration.SystemDefault,
            transparent = useHostAcrylic,
            init = { if (micaAllowed && !useHostAcrylic) mica.prepare(it) },
        ) {
            DesktopSystemMediaSession(
                window,
                remember { koin.koin.get<PlaybackServiceController>() },
                remember { koin.koin.get<ArtworkRepository>() },
            )
            val windows11 = remember { System.getProperty("os.name", "").startsWith("Windows 11") }
            val preferences by koin.koin.get<ClientPreferencesRepository>().values.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val dark = when (preferences["general.theme"]) {
                "dark" -> true
                "light" -> false
                else -> systemDark
            }
            // This is the standard visual radius, not a query of DWM's effective mask.
            // DWM remains the only clip of the actual window. Floating is also what
            // Compose reports for Snap; don't guess Snap from the window's geometry.
            val transitionCornerRadius =
                if (windows11 && !window.isUndecorated && !window.isTransparent &&
                    state.placement == WindowPlacement.Floating && !state.isMinimized
                ) 8.dp else 0.dp
            val darkPlayerCaption = remember { androidx.compose.runtime.mutableStateOf(false) }
            val publishPlayerCaption: (Boolean) -> Unit = remember {
                { playerDark -> darkPlayerCaption.value = playerDark }
            }
            val bellContent: @androidx.compose.runtime.Composable (Boolean) -> Unit = { captionReady ->
                val backdropAllowed = micaAllowed && windows11 && !useHostAcrylic &&
                    (!useAppWindowCaption || captionReady) && state.placement != WindowPlacement.Fullscreen
                val sampleableAllowed = remember { System.getenv("BELL_WINDOWS_SAMPLED_MICA") != "0" }
                val wallpaper = rememberWindowsWallpaperMica(backdropAllowed && sampleableAllowed)

                val material = rememberWindowsDecoratedMica(
                    mica,
                    enabled = backdropAllowed,
                    dark = dark,
                )
                BellWindowTransitionCorners(transitionCornerRadius) {
                    CompositionLocalProvider(
                        LocalBellDefaultWindowBackdrop provides (material == WindowMaterialStatus.AppliedCompositorOnly),
                        LocalBellLicenseAssets provides DesktopLicenseAssets,
                    ) {
                        // Moving to a monitor edge or a transient material fallback can
                        // drop the optical sample, never the live Bell/navigation subtree.
                        WindowsWallpaperMicaOptics(
                            wallpaper = wallpaper.takeIf { material == WindowMaterialStatus.AppliedCompositorOnly },
                            dark = dark,
                        ) {
                            if (useAppWindowCaption) BellApp(publishPlayerCaption) else BellApp()
                        }
                    }
                }
            }
            if (useHostAcrylic) {
                BellHostAcrylicFrame(title, state, koin.koin.get<ClientPreferencesRepository>(), close) {
                    navigation.Content {
                        DesktopAppVolumeProvider(volume) { bellContent(false) }
                    }
                }
            } else if (useAppWindowCaption) {
                BellAppWindowCaptionContent(darkAppearance = dark || darkPlayerCaption.value) { captionReady ->
                    navigation.Content {
                        DesktopAppVolumeProvider(volume) { bellContent(captionReady) }
                    }
                }
            } else {
                BellMacCaptionContent {
                    navigation.Content {
                        DesktopAppVolumeProvider(volume) { bellContent(false) }
                    }
                }
            }
        }
    }
}


private object DesktopLicenseAssets : BellLicenseAssets {
    override suspend fun read(asset: BellLicenseAsset): String = withContext(Dispatchers.IO) {
        checkNotNull(javaClass.getResourceAsStream("/bell-licenses/${asset.fileName}")) {
            "Missing Bell distribution license resource: ${asset.fileName}"
        }.bufferedReader().use { it.readText() }
    }
}
