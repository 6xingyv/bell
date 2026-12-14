// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRoute2Info
import android.media.MediaRouter2
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** The foreground activity forwards hardware keys while the player shows its own volume slider. */
interface AndroidVolumeKeyHost {
    var playerVolumeKeyHandler: ((keyCode: Int) -> Unit)?
}

internal fun MediaRouter2.activeMusicController(): MediaRouter2.RoutingController =
    controllers.lastOrNull { !it.isReleased && it.id != systemController.id } ?: systemController

fun androidDeviceVolume(context: Context): DeviceVolume =
    AndroidDeviceVolume(context.applicationContext)

@Composable
actual fun rememberDeviceVolume(
    interceptVolumeKeys: Boolean,
    onVolumeKey: () -> Unit,
    observe: Boolean,
): DeviceVolume {
    val context = LocalContext.current.applicationContext
    val host = LocalActivity.current as? AndroidVolumeKeyHost
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val volume = remember(context) { AndroidDeviceVolume(context) }
    val onKey by rememberUpdatedState(onVolumeKey)

    DisposableEffect(host, volume, interceptVolumeKeys) {
        val handler: ((Int) -> Unit)? =
            if (host != null && interceptVolumeKeys) {
                { keyCode: Int ->
                    volume.adjust(keyCode)
                    onKey()
                }
                    .also { host.playerVolumeKeyHandler = it }
            } else null
        onDispose {
            if (handler != null && host?.playerVolumeKeyHandler === handler)
                host.playerVolumeKeyHandler = null
        }
    }

    LaunchedEffect(volume, lifecycle, observe) {
        if (observe) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { volume.observe() }
    }
    return volume
}

private class AndroidDeviceVolume(private val context: Context) : DeviceVolume {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val router = MediaRouter2.getInstance(context)
    private var remoteUnmutedVolume: Pair<String, Int>? = null

    private data class RemoteVolume(val controllerId: String, val level: Int, val expiresAt: Long)

    private var pendingRemote: RemoteVolume? = null
    override var current by mutableFloatStateOf(0f)
        private set

    init {
        refresh()
    }

    private fun remoteController() =
        router.activeMusicController().takeUnless { it.id == router.systemController.id }

    private fun refresh() {
        val remote = remoteController()
        val maximum = remote?.volumeMax ?: audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (remote == null) pendingRemote = null
        val level = remote?.let(::remoteVolume) ?: audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        current = fraction(level, maximum)
    }

    override fun read(): Float {
        refresh()
        return current
    }

    override fun set(value: Float) {
        val remote = remoteController()
        if (remote != null) {
            setRemoteVolume(remote, (value.coerceIn(0f, 1f) * remote.volumeMax).roundToInt())
            return
        }
        val stream = AudioManager.STREAM_MUSIC
        val maximum = audio.getStreamMaxVolume(stream)
        val minimum = audio.getStreamMinVolume(stream)
        val level = (value.coerceIn(0f, 1f) * maximum).roundToInt().coerceIn(minimum, maximum)
        if (level != audio.getStreamVolume(stream) || (level > 0 && audio.isStreamMute(stream)))
            audio.setStreamVolume(stream, level, 0)
        refresh()
    }

    fun adjust(keyCode: Int) {
        val remote = remoteController()
        if (remote == null) {
            val direction =
                when (keyCode) {
                    KeyEvent.KEYCODE_VOLUME_UP -> AudioManager.ADJUST_RAISE
                    KeyEvent.KEYCODE_VOLUME_DOWN -> AudioManager.ADJUST_LOWER
                    KeyEvent.KEYCODE_VOLUME_MUTE -> AudioManager.ADJUST_TOGGLE_MUTE
                    else -> return
                }
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
            refresh()
            return
        }
        val previous = remoteVolume(remote)
        val level =
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> previous + 1
                KeyEvent.KEYCODE_VOLUME_DOWN -> previous - 1
                KeyEvent.KEYCODE_VOLUME_MUTE -> {
                    if (previous > 0) {
                        remoteUnmutedVolume = remote.id to previous
                        0
                    } else remoteUnmutedVolume?.takeIf { it.first == remote.id }?.second ?: 1
                }
                else -> return
            }
        setRemoteVolume(remote, level)
    }

    private fun setRemoteVolume(controller: MediaRouter2.RoutingController, volume: Int) {
        if (controller.volumeHandling == MediaRoute2Info.PLAYBACK_VOLUME_FIXED) return
        val level = volume.coerceIn(0, controller.volumeMax)
        if (level != remoteVolume(controller)) {
            controller.setVolume(level)
            pendingRemote = RemoteVolume(controller.id, level, SystemClock.elapsedRealtime() + 500)
        }
        current = fraction(level, controller.volumeMax)
    }

    private fun remoteVolume(controller: MediaRouter2.RoutingController): Int {
        val actual = controller.volume
        val pending = pendingRemote
        if (
            pending != null &&
                pending.controllerId == controller.id &&
                pending.level != actual &&
                SystemClock.elapsedRealtime() < pending.expiresAt
        )
            return pending.level
        pendingRemote = null
        return actual
    }

    private fun fraction(level: Int, maximum: Int) =
        (level.toFloat() / maximum.coerceAtLeast(1)).coerceIn(0f, 1f)

    suspend fun observe() {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = refresh()
            }
        val devices =
            object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) =
                    refresh()

                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) =
                    refresh()
            }
        val transfers =
            object : MediaRouter2.TransferCallback() {
                override fun onTransfer(
                    oldController: MediaRouter2.RoutingController,
                    newController: MediaRouter2.RoutingController,
                ) {
                    pendingRemote = null
                    refresh()
                }

                override fun onStop(controller: MediaRouter2.RoutingController) = refresh()
            }
        val controllers =
            object : MediaRouter2.ControllerCallback() {
                override fun onControllerUpdated(controller: MediaRouter2.RoutingController) =
                    refresh()
            }
        // Stream changes are broadcast by Android. Foreground sampling also covers OEMs
        // that omit the broadcast or report the new route before its volume is available.
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
            ContextCompat.RECEIVER_EXPORTED,
        )
        audio.registerAudioDeviceCallback(devices, Handler(Looper.getMainLooper()))
        router.registerTransferCallback(context.mainExecutor, transfers)
        router.registerControllerCallback(context.mainExecutor, controllers)
        try {
            while (true) {
                refresh()
                delay(250)
            }
        } finally {
            router.unregisterControllerCallback(controllers)
            router.unregisterTransferCallback(transfers)
            audio.unregisterAudioDeviceCallback(devices)
            context.unregisterReceiver(receiver)
        }
    }

    override fun outputSettings() {
        context.startActivity(
            Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
