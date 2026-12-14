// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.mocharealm.bell.data.network.createServerApi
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
import com.mocharealm.bell.domain.model.MusicErrorMapper
import com.mocharealm.bell.domain.playback.MediaLibraryLifecycle
import com.mocharealm.bell.domain.playback.PlaybackApplicationLifecycle
import com.mocharealm.bell.domain.usecase.AccountSessionCoordinator
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.app_name
import com.mocharealm.bell.ui.BellApp
import com.mocharealm.bell.ui.screen.downloaded.DownloadViewModel
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import org.jetbrains.compose.resources.stringResource

fun main() {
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
    val api =
        createServerApi(
            client,
            preferencesStorage = FileClientPreferencesStorage(root.resolve("server-library.json")),
            playlistArtwork = FilePlaylistArtworkStorage(root.resolve("playlist-covers")),
        )
    val media =
        FileMediaLibrary(
            java.io.File(root, "media"),
            cache,
            diagnostics = diagnostics,
            offlineMediaSource = api,
        )
    val audio = DesktopAudio(client, cache).also { engineDiagnostics = it::diagnosticSummary }
    val koin =
        startBell(
            api.repositories(),
            PersistentActiveSessionRepository(sessionStore),
            PersistentClientPreferencesRepository(sessionStore),
            sessionStore.deviceId,
            audio,
            media,
            diagnostics,
            errorMapper = MusicErrorMapper(::networkMusicError),
        )
    application {
        Window(
            onCloseRequest = {
                koin.koin.get<AccountSessionCoordinator>().close()
                koin.koin.get<PlaybackApplicationLifecycle>().close()
                koin.koin.get<MediaLibraryLifecycle>().close()
                koin.koin.get<LibraryViewModel>().close()
                koin.koin.get<DownloadViewModel>().close()
                koin.koin.get<CoroutineScope>().cancel()
                client.close()
                diagnostics.markNormalExit()
                exitApplication()
            },
            title = stringResource(Res.string.app_name),
            state = rememberWindowState(width = 1100.dp, height = 820.dp),
        ) {
            BellApp()
        }
    }
}
