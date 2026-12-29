// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal actual fun rememberPlaylistCoverPicker(
    onPicked: (ByteArray) -> Unit,
    onError: () -> Unit,
): () -> Unit {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    val picked by rememberUpdatedState(onPicked)
    val failed by rememberUpdatedState(onError)
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null)
                scope.launch {
                    val jpeg =
                        withContext(Dispatchers.IO) {
                            runCatching {
                                val bitmap =
                                    ImageDecoder.decodeBitmap(
                                        ImageDecoder.createSource(resolver, uri)
                                    ) { decoder, info, _ ->
                                        val size = info.size
                                        val scale =
                                            (1280f / maxOf(size.width, size.height)).coerceAtMost(
                                                1f
                                            )
                                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                                        decoder.setTargetSize(
                                            (size.width * scale).toInt().coerceAtLeast(1),
                                            (size.height * scale).toInt().coerceAtLeast(1),
                                        )
                                    }
                                try {
                                    ByteArrayOutputStream().use { bytes ->
                                        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, bytes))
                                            null
                                        else bytes.toByteArray()
                                    }
                                } finally {
                                    bitmap.recycle()
                                }
                            }
                                .getOrNull()
                        }
                    if (jpeg == null) failed() else picked(jpeg)
                }
        }
    return {
        launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
}
