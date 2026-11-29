// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.composables

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.copy
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.copy
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.playback_progress
import com.mocharealm.bell.ui.utils.drawWithMusicPlus
import com.mocharealm.bell.ui.utils.rememberMusicPlusPaint
import org.jetbrains.compose.resources.stringResource

@Composable
fun MusicProgress(
    value: Float,
    change: (Float) -> Unit,
    finished: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Color.White.copy(alpha = .7f),
    track: Color = Color.White.copy(alpha = .2f),
    label: String = stringResource(Res.string.playback_progress),
    indeterminate: Boolean = false,
) {
    val onChange by rememberUpdatedState(change)
    val onFinished by rememberUpdatedState(finished)
    val sweep =
        if (indeterminate) {
            val transition = rememberInfiniteTransition(label = "buffering progress")
            transition.animateFloat(
                -.35f,
                1f,
                infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart),
                label = "buffering sweep",
            )
        } else remember { mutableFloatStateOf(0f) }
    val plusPaint = rememberMusicPlusPaint()
    Canvas(
        modifier
            .fillMaxWidth()
            .height(24.dp)
            .semantics {
                contentDescription = label
                progressBarRangeInfo =
                    if (indeterminate) ProgressBarRangeInfo.Indeterminate
                    else ProgressBarRangeInfo(value.coerceIn(0f, 1f), 0f..1f)
                setProgress {
                    onChange(it)
                    onFinished()
                    true
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = true)
                    first.consume()
                    onChange((first.position.x / size.width).coerceIn(0f, 1f))
                    var pressed = true
                    while (pressed) {
                        val event = awaitPointerEvent()
                        val pointer = event.changes.firstOrNull { it.id == first.id } ?: break
                        pointer.consume()
                        onChange((pointer.position.x / size.width).coerceIn(0f, 1f))
                        pressed = pointer.pressed
                    }
                    onFinished()
                }
            }
    ) {
        val h = 7.dp.toPx()
        val y = (size.height - h) / 2
        drawWithMusicPlus(plusPaint) {
            drawRoundRect(track, Offset(0f, y), Size(size.width, h), CornerRadius(h / 2))
        }
        val outline =
            Path().apply { addRoundRect(RoundRect(0f, y, size.width, y + h, CornerRadius(h / 2))) }
        clipPath(outline) {
            if (indeterminate)
                drawWithMusicPlus(plusPaint) {
                    drawRect(color, Offset(size.width * sweep.value, y), Size(size.width * .35f, h))
                }
            else if (value > 0)
                drawWithMusicPlus(plusPaint) {
                    drawRect(color, Offset(0f, y), Size(size.width * value.coerceIn(0f, 1f), h))
                }
        }
    }
}
