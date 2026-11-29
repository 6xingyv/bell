// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.copy
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.copy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.plus
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.cancel_download
import com.mocharealm.bell.resources.download
import com.mocharealm.bell.resources.downloaded
import com.mocharealm.bell.ui.utils.LocalMusicPlayerPlus
import com.mocharealm.bell.ui.utils.musicBackground
import com.mocharealm.bell.ui.utils.musicPlus
import org.jetbrains.compose.resources.stringResource

internal val LocalMusicDownloadProgress =
    staticCompositionLocalOf<State<Map<String, Float>>?> { null }

@Composable
private fun downloadProgress(progress: State<Map<String, Float>>?, id: String): State<Float?> {
    if (progress == null)
        return remember(id) { androidx.compose.runtime.mutableStateOf<Float?>(null) }
    return remember(progress, id) {
        derivedStateOf(structuralEqualityPolicy()) { progress.value[id] }
    }
}

@Composable
private fun DownloadRing(progress: Float, color: Color, modifier: Modifier) {
    val fraction by
        animateFloatAsState(
            progress.coerceIn(0f, 1f),
            tween(120, easing = LinearEasing),
            label = "download progress",
        )
    val plus = LocalMusicPlayerPlus.current
    Canvas(
        modifier.then(if (plus) Modifier.musicPlus() else Modifier).semantics {
            progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
        }
    ) {
        val stroke = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round)
        val inset = stroke.width / 2f + .5f
        val diameter = (size.minDimension - inset * 2).coerceAtLeast(0f)
        val origin = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
        drawCircle(color.copy(alpha = color.alpha * .25f), radius = diameter / 2f, style = stroke)
        drawArc(
            color,
            -90f,
            360f * fraction.coerceAtLeast(.025f),
            false,
            topLeft = origin,
            size = Size(diameter, diameter),
            style = stroke,
        )
    }
}

@Composable
internal fun MusicDownloadMarker(item: Item, downloaded: Boolean, color: Color) {
    val progress by downloadProgress(LocalMusicDownloadProgress.current, item.id)
    if (progress != null)
        Box(Modifier.width(22.dp), contentAlignment = Alignment.Center) {
            DownloadRing(progress!!, color, Modifier.size(12.dp))
        }
    else if (downloaded)
        Box(Modifier.width(22.dp), contentAlignment = Alignment.Center) {
            MusicIcon("download", color, 13.dp, stringResource(Res.string.downloaded))
        }
}

@Composable
internal fun AlbumDownloadButton(
    item: Item,
    downloading: Boolean,
    downloaded: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
) {
    val progress by downloadProgress(LocalMusicDownloadProgress.current, item.id)
    val active = progress != null || downloading
    val label =
        stringResource(
            if (active) Res.string.cancel_download
            else if (downloaded) Res.string.downloaded else Res.string.download
        )
    Box(
        Modifier.size(48.dp)
            .clip(CircleShape)
            .musicBackground(Color.White.copy(alpha = .12f))
            .semantics { contentDescription = label }
            .clickable {
                if (active) onCancel() else if (downloaded) onRemove() else onDownload()
            },
        contentAlignment = Alignment.Center,
    ) {
        if (active) {
            DownloadRing(progress ?: 0f, Color.White, Modifier.size(26.dp))
            MusicIcon("stop.fill", Color.White, 10.dp)
        } else MusicIcon(if (downloaded) "check" else "arrowDown", Color.White, 25.dp)
    }
}
