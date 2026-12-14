// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaRoute2Info
import android.media.MediaRouter2
import android.media.RouteDiscoveryPreference
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.playback.RemotePlaybackController
import com.mocharealm.bell.domain.playback.RemotePlaybackState
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.audio_output
import com.mocharealm.bell.resources.collapsed
import com.mocharealm.bell.resources.expanded
import com.mocharealm.bell.resources.listen_together
import com.mocharealm.bell.resources.output_transfer_failed
import com.mocharealm.bell.resources.this_device
import io.github.neoruaa.glasmio.core.LocalGlassColors
import io.github.neoruaa.glasmio.core.defaultGlassColors
import io.github.neoruaa.glasmio.glass.LocalBlurBackdrop
import io.github.neoruaa.glasmio.glass.glasmioMenuAnchor
import io.github.neoruaa.glasmio.glass.rememberGlasmioMenuAnchorState
import io.github.neoruaa.glasmio.ui.GlasmioCascadingMenu
import io.github.neoruaa.glasmio.ui.GlasmioCascadingMenuItem
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

private val OutputDeviceRowHeight = 48.dp
private val OutputDeviceRowSpacing = 8.dp
private val OutputDeviceListMaxHeight = 280.dp
private val OutputTrackHeaderHeight = 80.dp
private val OutputErrorHeight = 24.dp

@Composable
actual fun MusicOutputMenu(
    current: Item?,
    artworkState: MusicArtworkState,
    loadArtwork: (Item, Int, Boolean) -> String?,
    modifier: Modifier,
    centerHorizontally: Boolean,
    onGroups: (() -> Unit)?,
    remotePlayback: RemotePlaybackController?,
    anchorTint: Color?,
    anchorSize: Dp,
) {
    val context = LocalContext.current
    val router = remember(context) { MediaRouter2.getInstance(context) }
    fun activeController() = router.activeMusicController()
    val audio = remember(context) { context.getSystemService(AudioManager::class.java) }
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
    var routeVolume by remember { mutableFloatStateOf(0f) }
    var failed by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val identity =
        org.koin.core.context.GlobalContext.get().get<com.mocharealm.bell.di.DeviceIdentity>()
    val deviceName = remember(identity, expanded) { identity.name() }
    val label = stringResource(Res.string.audio_output)
    val groupLabel = stringResource(Res.string.listen_together)
    val anchor = rememberGlasmioMenuAnchorState()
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
            routeVolume =
                if (controller.id == system.id)
                    audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
                        audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                else controller.volume.toFloat() / controller.volumeMax.coerceAtLeast(1)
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
    LaunchedEffect(expanded) {
        while (expanded) {
            val controller = activeController()
            routeVolume =
                if (controller.id == router.systemController.id)
                    audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
                        audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                else controller.volume.toFloat() / controller.volumeMax.coerceAtLeast(1)
            delay(300)
        }
    }
    Box(modifier) {
        Box(Modifier.fillMaxSize().glasmioMenuAnchor(anchor), contentAlignment = Alignment.Center) {
            IconTouch(
                "airplay",
                label,
                {
                    expanded = true
                    failed = false
                    remotePlayback?.refresh()
                    if (!routingAllowed) permissionRequest.launch(permissions)
                },
                anchorTint ?: Color.White.copy(alpha = .5f),
                if (anchorSize < 40.dp) 20.dp else 26.dp,
                anchorSize,
            )
        }
        if (expanded) {
            val remote = remotePlayback?.state?.collectAsState()?.value ?: RemotePlaybackState()
            val target = remote.target
            val playerTarget =
                remotePlayback?.playerTarget?.collectAsState()?.value?.takeIf {
                    it.id == target?.id
                }
            val targetVolume = playerTarget?.volume
            val shownItem = if (target == null) current else playerTarget?.item ?: target.item
            val showError = failed || remote.failed
            val rowCount = routes.size.coerceAtLeast(1) + remote.devices.size
            val listHeight =
                (OutputDeviceRowHeight * rowCount + OutputDeviceRowSpacing * (rowCount - 1))
                    .coerceAtMost(OutputDeviceListMaxHeight)
            RequireMusicMenuRecording()
            val colors = defaultGlassColors(true, MusicAccent)
            CompositionLocalProvider(LocalGlassColors provides colors) {
                GlasmioCascadingMenu(
                    anchor.bounds,
                    items =
                        listOfNotNull(
                            onGroups?.let {
                                GlasmioCascadingMenuItem(
                                    title = groupLabel,
                                    separatorBefore = true,
                                    icon = { MusicIcon("shareplay", Color.White, 23.dp) },
                                    onClick = it,
                                )
                            }
                        ),
                    title = label,
                    expandedDescription = stringResource(Res.string.expanded),
                    collapsedDescription = stringResource(Res.string.collapsed),
                    onDismiss = { expanded = false },
                    backdrop = LocalBlurBackdrop.current,
                    menuAnchorState = anchor,
                    centerHorizontally = centerHorizontally,
                    itemHeight = OutputDeviceRowHeight,
                    headerContentHeight =
                        (if (shownItem != null) OutputTrackHeaderHeight else 0.dp) +
                            listHeight +
                            (if (showError) OutputErrorHeight else 0.dp),
                    headerContent = { _ ->
                        Column(Modifier.fillMaxWidth()) {
                            if (shownItem != null)
                                Row(
                                    Modifier.fillMaxWidth()
                                        .height(OutputTrackHeaderHeight)
                                        .padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    MusicArtwork(
                                        artworkState,
                                        shownItem,
                                        Modifier.size(60.dp),
                                        loadArtwork,
                                        8.dp,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        MusicText(
                                            shownItem.name,
                                            17,
                                            Color.White,
                                            FontWeight.SemiBold,
                                        )
                                        MusicText(
                                            shownItem.artist,
                                            15,
                                            Color.White.copy(alpha = .65f),
                                        )
                                    }
                                }
                            Column(
                                Modifier.fillMaxWidth()
                                    .heightIn(max = OutputDeviceListMaxHeight)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(OutputDeviceRowSpacing),
                            ) {
                                if (routes.isEmpty()) {
                                    OutputDeviceRow(
                                        stringResource(Res.string.this_device),
                                        "iphone",
                                        target == null,
                                    ) {
                                        remotePlayback?.select(null)
                                    }
                                }
                                routes.forEach { route ->
                                    val active = target == null && route.id in selected
                                    fun setVolume(value: Float) {
                                        routeVolume = value.coerceIn(0f, 1f)
                                        if (route.isSystemRoute)
                                            audio.setStreamVolume(
                                                AudioManager.STREAM_MUSIC,
                                                (routeVolume *
                                                        audio.getStreamMaxVolume(
                                                            AudioManager.STREAM_MUSIC
                                                        ))
                                                    .toInt(),
                                                0,
                                            )
                                        else
                                            router.controllers
                                                .firstOrNull { c ->
                                                    c.selectedRoutes.any { it.id == route.id }
                                                }
                                                ?.let {
                                                    it.setVolume(
                                                        (routeVolume * it.volumeMax).toInt()
                                                    )
                                                }
                                    }
                                    val icon =
                                        when (route.type) {
                                            MediaRoute2Info.TYPE_BUILTIN_SPEAKER -> "iphone"
                                            MediaRoute2Info.TYPE_BLUETOOTH_A2DP,
                                            MediaRoute2Info.TYPE_BLE_HEADSET,
                                            MediaRoute2Info.TYPE_WIRED_HEADSET,
                                            MediaRoute2Info.TYPE_WIRED_HEADPHONES -> "headphones"
                                            else -> "hifispeaker"
                                        }
                                    key("route", route.id) {
                                        OutputDeviceRow(
                                            label =
                                                if (
                                                    route.type ==
                                                        MediaRoute2Info.TYPE_BUILTIN_SPEAKER
                                                )
                                                    deviceName
                                                else route.name.toString(),
                                            icon = icon,
                                            active = active,
                                            volume = routeVolume.takeIf { active },
                                            adjustVolume = ::setVolume,
                                        ) {
                                            remotePlayback?.select(null)
                                            try {
                                                if (route.id !in selected) router.transferTo(route)
                                            } catch (_: Exception) {
                                                failed = true
                                            }
                                        }
                                    }
                                }
                                remote.devices.forEach { device ->
                                    val active = device.id == target?.id
                                    key("session", device.id) {
                                        OutputDeviceRow(
                                            label = device.label,
                                            icon = "airplay",
                                            active = active,
                                            volume = targetVolume.takeIf { active },
                                            adjustVolume = remotePlayback?.let { it::setVolume },
                                        ) {
                                            remotePlayback?.select(device.id)
                                        }
                                    }
                                }
                            }
                            if (showError) {
                                Box(
                                    Modifier.fillMaxWidth().height(OutputErrorHeight),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    MusicText(
                                        stringResource(Res.string.output_transfer_failed),
                                        12,
                                        Color.White.copy(alpha = .6f),
                                    )
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun OutputDeviceRow(
    label: String,
    icon: String,
    active: Boolean,
    volume: Float? = null,
    adjustVolume: ((Float) -> Unit)? = null,
    choose: () -> Unit,
) {
    val foreground = if (active) Color.Black else Color.White
    val volumeModifier =
        if (volume != null && adjustVolume != null) {
            var width by remember { mutableIntStateOf(1) }
            var dragVolume by remember { mutableFloatStateOf(volume) }
            val change by rememberUpdatedState(adjustVolume)
            val drag = rememberDraggableState { delta ->
                dragVolume = (dragVolume + delta / width.coerceAtLeast(1)).coerceIn(0f, 1f)
                change(dragVolume)
            }
            Modifier.onSizeChanged { width = it.width }
                .draggable(drag, Orientation.Horizontal, onDragStarted = { dragVolume = volume })
                .semantics {
                    progressBarRangeInfo = ProgressBarRangeInfo(volume, 0f..1f)
                    setProgress {
                        adjustVolume(it.coerceIn(0f, 1f))
                        true
                    }
                }
        } else Modifier
    Box(
        Modifier.fillMaxWidth()
            .height(OutputDeviceRowHeight)
            .clip(musicShape(OutputDeviceRowHeight / 2))
            .semantics { selected = active }
            .background(
                Color.White.copy(
                    alpha =
                        when {
                            volume != null -> .4f
                            active -> 1f
                            else -> .12f
                        }
                )
            )
            .then(volumeModifier)
    ) {
        if (volume != null) {
            Box(
                Modifier.fillMaxHeight()
                    .fillMaxWidth(volume.coerceIn(0f, 1f))
                    .background(Color.White)
            )
        }
        Row(
            Modifier.fillMaxSize().clickable(onClick = choose).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MusicIcon(icon, foreground, 23.dp)
            Spacer(Modifier.width(10.dp))
            MusicText(label, 17, foreground, FontWeight.Medium, Modifier.weight(1f))
            if (active) MusicIcon("checkmark", foreground, 20.dp)
        }
    }
}
