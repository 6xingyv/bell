// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.R
import com.mocharealm.bell.domain.playback.PlaybackServiceController
import com.mocharealm.bell.domain.playback.SyncPlayPlaybackCoordinator
import com.mocharealm.bell.domain.repository.ClientPreferencesRepository
import com.mocharealm.bell.ui.composables.AndroidVolumeKeyHost
import com.mocharealm.bell.ui.composables.BellAppLocale
import com.mocharealm.bell.ui.composables.BellButton
import com.mocharealm.bell.ui.composables.BellPage
import com.mocharealm.bell.ui.composables.BellTheme
import com.mocharealm.bell.ui.composables.MusicSystemBars
import com.mocharealm.bell.ui.service.PlaybackService
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.window.layout.WindowInfoTracker
import com.mocharealm.bell.ui.screen.settings.BellLicenseAssets
import com.mocharealm.bell.ui.screen.settings.LocalBellLicenseAssets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext

class MainActivity : ComponentActivity(), AndroidVolumeKeyHost {
    override var playerVolumeKeyHandler: ((Int) -> Unit)? = null
    private val capturedVolumeKeys = mutableSetOf<Int>()
    private var localNetworkGranted by mutableStateOf(false)
    private val permissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            localNetworkGranted =
                Build.VERSION.SDK_INT < 37 ||
                    checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") ==
                        PackageManager.PERMISSION_GRANTED
        }

    override fun onStop() {
        capturedVolumeKeys.clear()
        if (localNetworkGranted)
            GlobalContext.getOrNull()?.get<PlaybackServiceController>()?.persistPlaybackNow()
        super.onStop()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val key = event.keyCode
        if (
            key == KeyEvent.KEYCODE_VOLUME_UP ||
                key == KeyEvent.KEYCODE_VOLUME_DOWN ||
                key == KeyEvent.KEYCODE_VOLUME_MUTE
        ) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    val handler = playerVolumeKeyHandler
                    if (event.repeatCount == 0) {
                        if (handler == null) capturedVolumeKeys.remove(key)
                        else capturedVolumeKeys.add(key)
                    }
                    if (key in capturedVolumeKeys) {
                        if (key != KeyEvent.KEYCODE_VOLUME_MUTE || event.repeatCount == 0)
                            handler?.invoke(key)
                        return true
                    }
                }
                KeyEvent.ACTION_UP -> if (capturedVolumeKeys.remove(key)) return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val deviceAppearance = (application as BellApplication).deviceAppearance
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    WindowInfoTracker.getOrCreate(this@MainActivity).windowLayoutInfo(this@MainActivity).collect { layout ->
                        deviceAppearance.onLayout(display?.displayId, layout)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Window extensions are optional; keep the physical and hinge fallbacks.
                } finally {
                    deviceAppearance.onLayout(null, null)
                }
            }
        }
        io.github.neoruaa.glasmio.glass.render.configureGlassDynamicRange(window, false)
        localNetworkGranted =
            Build.VERSION.SDK_INT < 37 ||
                checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") ==
                    PackageManager.PERMISSION_GRANTED
        val requested = buildList {
            if (!localNetworkGranted) add("android.permission.ACCESS_LOCAL_NETWORK")
            if (
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
            )
                add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (requested.isNotEmpty()) permissions.launch(requested.toTypedArray())
        // Remote-only playback does not start the local engine. Only a visible Activity may
        // start its media notification, not a background server poll or incoming command.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val media = GlobalContext.get().get<PlaybackServiceController>()
                combine(snapshotFlow { localNetworkGranted }, media.playbackServiceState) { permitted, state ->
                    permitted && state.remoteTarget != null && state.current != null
                }.distinctUntilChanged().collect { showRemote ->
                    if (showRemote) {
                        try {
                            startForegroundService(
                                Intent(this@MainActivity, PlaybackService::class.java)
                                    .setAction(PlaybackService.ACTION_SHOW_REMOTE)
                            )
                        } catch (_: IllegalStateException) {
                            // The Activity can lose visibility before Android accepts the start.
                        }
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val listening = GlobalContext.get().get<SyncPlayPlaybackCoordinator>()
                listening.state.map { it.active || it.busy }.distinctUntilChanged().collect { hasGroup ->
                    if (hasGroup) try {
                        startForegroundService(
                            Intent(this@MainActivity, PlaybackService::class.java)
                                .setAction(PlaybackService.ACTION_PREPARE_LOCAL_GROUP),
                        )
                    } catch (_: IllegalStateException) {
                        // The Activity can lose visibility before Android accepts the start.
                    }
                }
            }
        }
        setContent {
            val preferencesRepository = remember {
                GlobalContext.get().get<ClientPreferencesRepository>()
            }
            val preferences by preferencesRepository.values.collectAsState()
            val darkTheme =
                when (preferences["general.theme"]) {
                    "dark" -> true
                    "light" -> false
                    else -> isSystemInDarkTheme()
                }
            if (localNetworkGranted) {
                val licenseAssets = remember {
                    BellLicenseAssets { asset ->
                        withContext(Dispatchers.IO) {
                            applicationContext.assets.open("bell-licenses/${asset.fileName}")
                                .bufferedReader().use { it.readText() }
                        }
                    }
                }
                CompositionLocalProvider(LocalBellLicenseAssets provides licenseAssets) { BellApp() }
            } else
                BellAppLocale(preferences["general.language"] ?: "system") {
                    BellTheme(darkTheme) {
                        MusicSystemBars(darkTheme)
                        BellPage(getString(R.string.network_permission_title)) {
                            item {
                                Text(
                                    getString(R.string.network_permission_description),
                                    Modifier.padding(16.dp),
                                )
                            }
                            item {
                                BellButton(
                                    getString(R.string.grant_network_permission),
                                    {
                                        permissions.launch(
                                            arrayOf("android.permission.ACCESS_LOCAL_NETWORK")
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
        }
    }
}
