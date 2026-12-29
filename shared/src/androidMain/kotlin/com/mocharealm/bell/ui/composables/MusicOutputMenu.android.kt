// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRoute2Info
import android.media.MediaRouter2
import android.media.RouteDiscoveryPreference
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.this_device
import org.jetbrains.compose.resources.stringResource

@Composable
internal actual fun rememberMusicOutputPlatform(expanded: Boolean): MusicOutputPlatform {
    val context = LocalContext.current
    val router = remember(context) { MediaRouter2.getInstance(context) }
    fun activeController() = router.activeMusicController()
    val permissions = remember {
        arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
    }
    var routingAllowed by remember {
        mutableStateOf(
            permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        )
    }
    val permissionRequest =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            routingAllowed = permissions.all {
                context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
            }
        }
    var routes by remember { mutableStateOf<List<MediaRoute2Info>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    val deviceVolume = rememberDeviceVolume(interceptVolumeKeys = false, onVolumeKey = {}, observe = expanded)
    var failed by remember { mutableStateOf(false) }
    val identity =
        org.koin.core.context.GlobalContext.get().get<com.mocharealm.bell.di.DeviceIdentity>()
    val deviceName = remember(identity, expanded) { identity.name() }
    val localAppearance = rememberLocalDeviceAppearance(expanded)
    DisposableEffect(router, expanded, routingAllowed) {
        fun update() {
            val controller = activeController()
            val system = router.systemController
            val transferable =
                if (Build.VERSION.SDK_INT >= 35) controller.transferableRoutes else emptyList()
            routes =
                (controller.selectedRoutes +
                        system.selectedRoutes +
                        controller.selectableRoutes +
                        transferable +
                        router.routes)
                    .distinctBy { it.id }
                    .sortedBy { if (it.type == MediaRoute2Info.TYPE_BUILTIN_SPEAKER) 0 else 1 }
            selected = controller.selectedRoutes.map { it.id }.toSet()

        }
        val callback =
            object : MediaRouter2.RouteCallback() {
                override fun onRoutesUpdated(value: List<MediaRoute2Info>) {
                    update()
                }
            }
        val transfer =
            object : MediaRouter2.TransferCallback() {
                override fun onTransfer(
                    oldController: MediaRouter2.RoutingController,
                    newController: MediaRouter2.RoutingController,
                ) {
                    failed = false
                    update()
                }

                override fun onTransferFailure(route: MediaRoute2Info) {
                    failed = true
                    update()
                }
            }
        val controller =
            object : MediaRouter2.ControllerCallback() {
                override fun onControllerUpdated(value: MediaRouter2.RoutingController) {
                    update()
                }
            }
        router.registerRouteCallback(
            context.mainExecutor,
            callback,
            RouteDiscoveryPreference.Builder(listOf(MediaRoute2Info.FEATURE_LIVE_AUDIO), expanded)
                .build(),
        )
        router.registerTransferCallback(context.mainExecutor, transfer)
        router.registerControllerCallback(context.mainExecutor, controller)
        update()
        onDispose {
            router.unregisterRouteCallback(callback)
            router.unregisterTransferCallback(transfer)
            router.unregisterControllerCallback(controller)
        }
    }
    val localRoutes =
        if (!expanded) {
            emptyList()
        } else if (routes.isEmpty()) {
            listOf(LocalMusicOutput("local", stringResource(Res.string.this_device), "iphone", true, appearance = localAppearance))
        } else routes.map { route ->

            val builtin = route.type == MediaRoute2Info.TYPE_BUILTIN_SPEAKER
            val icon = when (route.type) {
                MediaRoute2Info.TYPE_BUILTIN_SPEAKER -> "iphone"
                MediaRoute2Info.TYPE_BLUETOOTH_A2DP,
                MediaRoute2Info.TYPE_BLE_HEADSET,
                MediaRoute2Info.TYPE_WIRED_HEADSET,
                MediaRoute2Info.TYPE_WIRED_HEADPHONES -> "headphones"
                else -> "hifispeaker"
            }
            val active = route.id in selected
            LocalMusicOutput(
                id = route.id,
                label = if (builtin) deviceName else route.name.toString(),
                icon = icon,
                selected = active,
                // A system built-in route denotes this handset. Leave every external route to MediaRouter2.
                appearance = localAppearance.takeIf { builtin && route.isSystemRoute },
                volume = deviceVolume?.current?.takeIf { active },
                adjustVolume = { fraction -> if (active) deviceVolume?.set(fraction) },
                select = {
                    try {
                        if (route.id !in selected) router.transferTo(route)
                    } catch (_: Exception) {
                        failed = true
                    }
                },
            )
        }
    return MusicOutputPlatform(localRoutes, failed) {
        failed = false
        if (!routingAllowed) permissionRequest.launch(permissions)
    }
}
