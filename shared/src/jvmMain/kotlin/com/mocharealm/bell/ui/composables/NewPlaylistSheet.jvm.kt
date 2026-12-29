// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.Color
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.choose_playlist_cover
import java.awt.EventQueue
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

@Composable
internal actual fun rememberPlaylistCoverPicker(
    onPicked: (ByteArray) -> Unit,
    onError: () -> Unit,
): () -> Unit {
    val scope = rememberCoroutineScope()
    val label = stringResource(Res.string.choose_playlist_cover)
    val picked by rememberUpdatedState(onPicked)
    val failed by rememberUpdatedState(onError)
    return {
        EventQueue.invokeLater {
            val chooser =
                JFileChooser().apply {
                    dialogTitle = label
                    fileFilter = FileNameExtensionFilter(label, *ImageIO.getReaderFileSuffixes())
                }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                val file = chooser.selectedFile
                scope.launch {
                    val jpeg =
                        withContext(Dispatchers.IO) {
                            runCatching { readPlaylistCover(file) }.getOrNull()
                        }
                    if (jpeg == null) failed() else picked(jpeg)
                }
            }
        }
    }
}

private fun readPlaylistCover(file: File): ByteArray? {
    val input = ImageIO.createImageInputStream(file) ?: return null
    input.use {
        val readers = ImageIO.getImageReaders(input)
        if (!readers.hasNext()) return null
        val reader = readers.next()
        try {
            reader.input = input
            val sample =
                ((maxOf(reader.getWidth(0), reader.getHeight(0)) - 1) / 1280 + 1).coerceAtLeast(1)
            val image =
                reader.read(
                    0,
                    reader.defaultReadParam.apply { setSourceSubsampling(sample, sample, 0, 0) },
                )
            val rgb = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB)
            val graphics = rgb.createGraphics()
            try {
                graphics.color = java.awt.Color.WHITE
                graphics.fillRect(0, 0, rgb.width, rgb.height)
                graphics.drawImage(image, 0, 0, null)
            } finally {
                graphics.dispose()
            }
            return ByteArrayOutputStream().use { bytes ->
                if (ImageIO.write(rgb, "jpeg", bytes)) bytes.toByteArray() else null
            }
        } finally {
            reader.dispose()
        }
    }
}
