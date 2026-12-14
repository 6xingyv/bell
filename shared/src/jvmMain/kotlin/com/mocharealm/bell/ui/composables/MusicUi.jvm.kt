// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.copy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.net.URI
import kotlinx.coroutines.invoke

actual fun musicShape(radius: Dp): Shape = RoundedCornerShape(radius)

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
): DeviceVolume = remember {
    object : DeviceVolume {
        private val volume = androidx.compose.runtime.mutableFloatStateOf(.5f)
        override val current
            get() = volume.floatValue

        override fun set(value: Float) {
            volume.floatValue = value
        }

        override fun outputSettings() {
            runCatching { Desktop.getDesktop().browse(URI("ms-settings:sound")) }
        }
    }
}

@Composable
actual fun rememberMusicSharer(): (String) -> Unit = remember {
    { value ->
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(value), null)
    }
}

@Composable
actual fun MusicBackdrop(
    background: @Composable () -> Unit,
    content: @Composable () -> Unit,
    overlay: @Composable BoxScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        background()
        content()
        overlay()
    }
}

@Composable
actual fun MusicGlass(
    modifier: Modifier,
    radius: Dp,
    click: (() -> Unit)?,
    onVisualBoundsChanged: ((androidx.compose.ui.geometry.Rect) -> Unit)?,
    drawGlass: Boolean,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier
            .then(
                if (drawGlass)
                    Modifier.clip(musicShape(radius))
                        .background(
                            if (LocalMusicDark.current) Color.Black.copy(alpha = .25f)
                            else Color.White.copy(alpha = .8f)
                        )
                        .border(.5.dp, Color.White.copy(alpha = .4f), musicShape(radius))
                else Modifier
            )
            .then(click?.let { Modifier.clickable(onClick = it) } ?: Modifier),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@Composable
actual fun MusicMenu(
    actions: List<MusicMenuAction>,
    modifier: Modifier,
    style: MusicMenuStyle,
    anchorIcon: String,
    anchorLabel: String,
    anchorActive: Boolean,
    anchorIconSize: Dp,
    expandedActions: (@Composable () -> List<MusicMenuAction>)?,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        if (style == MusicMenuStyle.Lyrics)
            LyricsMenuAnchor(modifier, anchorIcon, anchorIconSize, anchorLabel, anchorActive) {
                expanded = true
            }
        else if (style == MusicMenuStyle.Player)
            Box(
                modifier
                    .size(32.dp)
                    .graphicsLayer { blendMode = BlendMode.Plus }
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(if (anchorActive) Color.White else Color.White.copy(alpha = .12f))
                    .clickable { expanded = true },
                contentAlignment = Alignment.Center,
            ) {
                MusicIcon(
                    anchorIcon,
                    if (anchorActive) Color.Black else Color.White,
                    anchorIconSize,
                )
            }
        else
            MusicGlass(modifier.size(44.dp), 22.dp, { expanded = true }) {
                MusicIcon(
                    anchorIcon,
                    if (LocalMusicDark.current) Color.White else Color.Black,
                    anchorIconSize,
                )
            }
        DropdownMenu(expanded, { expanded = false }) {
            (expandedActions?.invoke() ?: actions).forEach { a ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(a.title)
                            a.subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                    },
                    enabled = a.enabled,
                    onClick = {
                        expanded = false
                        a.action()
                    },
                )
            }
        }
    }
}

@Composable
actual fun MusicTextMenu(
    actions: List<MusicMenuAction>,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<MusicMenuAction?>(null) }
    Box {
        Box(
            modifier.clickable(enabled = actions.isNotEmpty()) {
                selected = null
                expanded = true
            }
        ) {
            content()
        }
        DropdownMenu(expanded, { expanded = false }) {
            (selected?.children ?: actions).forEach { action ->
                DropdownMenuItem(
                    text = { Text(action.title) },
                    enabled = action.enabled,
                    onClick = {
                        if (action.children.isNotEmpty()) selected = action
                        else {
                            expanded = false
                            action.action()
                        }
                    },
                    leadingIcon =
                        if (action.hasAvatar) {
                            {
                                coil3.compose.AsyncImage(
                                    action.avatarUrl,
                                    action.title,
                                    Modifier.size(26.dp)
                                        .clip(androidx.compose.foundation.shape.CircleShape),
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                )
                            }
                        } else null,
                )
            }
        }
    }
}
