// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.LocalAwtWindow
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.awtClipboard
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.app_name
import io.github.neoruaa.glasmio.window.showWindowsWindowSharePicker
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.jetbrains.compose.resources.stringResource


actual fun artworkPixels(data: ByteArray): IntArray {
    val image = javax.imageio.ImageIO.read(data.inputStream()) ?: return IntArray(0)
    return image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
}

internal actual fun decodedArtworkPixels(image: coil3.Image): IntArray {
    if (image.width <= 0 || image.height <= 0) return IntArray(0)
    val side = 32
    return org.jetbrains.skia.Bitmap().use { sample ->
        if (!sample.allocN32Pixels(side, side)) return IntArray(0)
        org.jetbrains.skia.Canvas(sample).use { canvas ->
            canvas.scale(side.toFloat() / image.width, side.toFloat() / image.height)
            image.draw(canvas)
        }
        IntArray(side * side) { sample.getColor(it % side, it / side) }
    }
}

@Composable actual fun MusicSystemBars(lightContent: Boolean) {}

@Composable
actual fun rememberDeviceVolume(
    interceptVolumeKeys: Boolean,
    onVolumeKey: () -> Unit,
    observe: Boolean,
): DeviceVolume? {
    val volume = LocalDesktopAppVolume.current
    // Probe once when opening the player. No polling; the disabled control also offers retry.
    LaunchedEffect(volume, observe) {
        if (observe) volume?.retryIfUnavailable()
    }
    return volume
}

internal actual val musicHasDesktopShare: Boolean = true
internal actual val bellUsesMeasuredDesktopViewport: Boolean = true

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal actual fun rememberMusicShareCopy(): suspend (String) -> Boolean {
    val clipboard = LocalClipboard.current
    return remember(clipboard) {
        { value ->
            try {
                if (clipboard.awtClipboard == null) false
                else {
                    clipboard.setClipEntry(ClipEntry(StringSelection(value)))
                    true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal actual fun rememberMusicSharer(isLink: Boolean, onUnavailable: (String) -> Unit): (String) -> Unit {
    // Window-backed menus/dialogs share through the live main Compose owner,
    // not their temporary native peer, which can be destroyed on selection.
    val owner = LocalAwtWindow.current?.let { generateSequence(it) { window -> window.owner }.last() }
    val scope = rememberCoroutineScope()
    val latestUnavailable by rememberUpdatedState(onUnavailable)
    val title = stringResource(Res.string.app_name)
    return remember(owner, scope, isLink, title) {
        { value ->
            val fail = latestUnavailable
            scope.launch {
                // Leave the Compose action before opening OS UI, allowing the
                // initiating menu to dismantle and focus to return to its owner.
                yield()
                val shown = when {
                    owner == null || !owner.isShowing -> false
                    com.sun.jna.Platform.isWindows() -> showWindowsWindowSharePicker(owner, title, value, isLink)
                    com.sun.jna.Platform.isMac() -> openMacDesktopShare(owner, value, isLink)
                    else -> false
                }
                if (!shown) fail(value)
            }
        }
    }
}

internal actual fun readMeshFile(uri: String): ByteArray = File(URI(uri)).readBytes()
