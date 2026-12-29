// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.view.WindowInsetsController
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.copy
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import coil3.BitmapImage
import coil3.Image
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.share_album
import com.mocharealm.bell.ui.nav.traceBellUi
import java.io.File
import java.net.URI
import org.jetbrains.compose.resources.stringResource


actual fun artworkPixels(data: ByteArray): IntArray {
    val image =
        traceBellUi({ "Bell.Artwork.DecodePalette bytes=${data.size}" }) {
            android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size)
        } ?: return IntArray(0)
    return try {
        traceBellUi({ "Bell.Artwork.PalettePixels ${image.width}x${image.height}" }) {
            IntArray(image.width * image.height).also {
                image.getPixels(it, 0, image.width, 0, 0, image.width, image.height)
            }
        }
    } finally {
        image.recycle()
    }
}

internal actual fun decodedArtworkPixels(image: Image): IntArray {
    if (image.width <= 0 || image.height <= 0) return IntArray(0)
    val side = 32
    val sample = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    val original = (image as? BitmapImage)?.bitmap
    val readable =
        if (original?.config == Bitmap.Config.HARDWARE)
            traceBellUi({ "Bell.Artwork.PaletteReadback ${image.width}x${image.height}" }) {
                original.copy(Bitmap.Config.ARGB_8888, false)
            }
        else original
    return try {
        val canvas = Canvas(sample)
        if (readable != null) {
            canvas.drawBitmap(
                readable,
                null,
                Rect(0, 0, side, side),
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
        } else if (original == null) {
            canvas.scale(side.toFloat() / image.width, side.toFloat() / image.height)
            image.draw(canvas)
        } else return IntArray(0)
        IntArray(side * side).also { sample.getPixels(it, 0, side, 0, 0, side, side) }
    } finally {
        sample.recycle()
        if (readable != null && readable !== original) readable.recycle()
    }
}

@Composable
actual fun MusicSystemBars(lightContent: Boolean) {
    val activity = LocalContext.current as? Activity
    SideEffect {
        activity?.let {
            WindowCompat.getInsetsController(it.window, it.window.decorView).apply {
                isAppearanceLightStatusBars = !lightContent
                isAppearanceLightNavigationBars = !lightContent
            }
            if (Build.VERSION.SDK_INT >= 35) {
                val transparent = WindowInsetsController.APPEARANCE_TRANSPARENT_CAPTION_BAR_BACKGROUND
                val lightCaption = WindowInsetsController.APPEARANCE_LIGHT_CAPTION_BARS
                it.window.insetsController?.setSystemBarsAppearance(
                    transparent or (if (lightContent) 0 else lightCaption),
                    transparent or lightCaption,
                )
            }
        }
    }
}

internal actual val musicHasDesktopShare: Boolean = false
internal actual val bellUsesMeasuredDesktopViewport: Boolean = false

// The system chooser handles Android sharing; it never shows Bell's desktop copy fallback.
@Composable
internal actual fun rememberMusicShareCopy(): suspend (String) -> Boolean = remember { { false } }

@Composable
internal actual fun rememberMusicSharer(isLink: Boolean, onUnavailable: (String) -> Unit): (String) -> Unit {
    val text_share_album = stringResource(Res.string.share_album)

    val context = LocalContext.current
    return remember(context) {
        { value ->
            context.startActivity(
                Intent.createChooser(
                        Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, value),
                        text_share_album,
                    )
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

internal actual fun readMeshFile(uri: String): ByteArray = File(URI(uri)).readBytes()
