// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.net.ConnectivityManager
import android.net.Network
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.mocharealm.bell.data.network.createServerApi
import com.mocharealm.bell.data.network.networkMusicError
import com.mocharealm.bell.data.network.repositories
import com.mocharealm.bell.data.platform.AndroidAudio
import com.mocharealm.bell.data.platform.AndroidDiagnosticReporter
import com.mocharealm.bell.data.platform.AndroidSessionStore
import com.mocharealm.bell.data.platform.androidClient
import com.mocharealm.bell.data.storage.FilePlaylistArtworkStorage
import com.mocharealm.bell.data.storage.MetadataRefreshJob
import com.mocharealm.bell.data.storage.PersistentActiveSessionRepository
import com.mocharealm.bell.data.storage.PersistentClientPreferencesRepository
import com.mocharealm.bell.data.storage.androidMediaLibrary
import com.mocharealm.bell.di.startBell
import com.mocharealm.bell.domain.model.DeviceAppearance
import com.mocharealm.bell.domain.model.MusicErrorMapper
import com.mocharealm.bell.ui.service.PlaybackService
import com.mocharealm.bell.ui.composables.deviceAppearanceIconUrls
import io.github.neoruaa.glasmio.icons.loadSfComposePublicOutline
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.callbackFlow
import okio.Path.Companion.toOkioPath

class BellApplication : Application(), SingletonImageLoader.Factory {
    private lateinit var client: HttpClient
    private val foreground = MutableStateFlow(false)

    private fun trackActivityVisibility() {
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var started = 0

            override fun onActivityStarted(activity: Activity) {
                ++started
                foreground.value = true
            }

            override fun onActivityStopped(activity: Activity) {
                started = (started - 1).coerceAtLeast(0)
                foreground.value = started > 0
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
    internal val deviceAppearance by lazy { AndroidDeviceAppearance(this) }

    override fun onCreate() {
        super.onCreate()
        trackActivityVisibility()
        client = androidClient()
        val diagnostics = AndroidDiagnosticReporter(this)
        diagnostics.initialize()
        val sessionStore = AndroidSessionStore(this)
        val name = { com.mocharealm.bell.data.platform.androidDeviceName(this) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val appearanceState: StateFlow<DeviceAppearance?> =
            deviceAppearance.values.stateIn(scope, SharingStarted.WhileSubscribed(1_000), null)
        val appearance = appearanceState.filterNotNull()
        val api =
            createServerApi(
                client,
                deviceName = name,
                supportsVolumeControl = true,
                preferencesStorage = sessionStore,
                playlistArtwork = FilePlaylistArtworkStorage(filesDir.resolve("playlist-covers")),
                deviceIconUrls = deviceAppearanceIconUrls(appearance) { loadSfComposePublicOutline(this, it) },
            )
        val media = androidMediaLibrary(this, client, api, diagnostics)
        startBell(
            api.repositories(),
            PersistentActiveSessionRepository(sessionStore),
            PersistentClientPreferencesRepository(sessionStore),
            sessionStore.deviceId,
            AndroidAudio(
                this,
                client,
                media.audioCache,
                diagnostics = diagnostics,
            ) {
                PlaybackService.ensureLocalForeground(this)
            },
            media,
            diagnostics,
            scope = scope,
            errorMapper = MusicErrorMapper(::networkMusicError),
            deviceName = name,
            deviceAppearance = appearance,
            networkChanges = networkChanges(),
            foreground = foreground,
            deviceVolume = com.mocharealm.bell.ui.composables.androidDeviceVolume(this),
        )
        MetadataRefreshJob.schedule(this)
    }

    private fun networkChanges() = callbackFlow {
        val manager = getSystemService(ConnectivityManager::class.java)
        var previous = manager.activeNetwork
        val callback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (previous != network) trySend(Unit)
                    previous = network
                }

                override fun onLost(network: Network) {
                    if (previous == network) previous = null
                }
            }
        manager.registerDefaultNetworkCallback(callback)
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }

    @OptIn(ExperimentalCoilApi::class)
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(
                    KtorNetworkFetcherFactory(
                        httpClient = { client },
                        concurrentRequestStrategy = { DeDupeConcurrentRequestStrategy() },
                    )
                )
            }
            .memoryCache {
                MemoryCache.Builder().maxSizePercent(context, 0.2).build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("bell_image_cache").toOkioPath())
                    .maxSizePercent(0.05)
                    .build()
            }
            .build()
}
