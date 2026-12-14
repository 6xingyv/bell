// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mocharealm.bell.domain.playback.SingingController
import com.mocharealm.bell.domain.playback.SingingState.Companion.MaxShift
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.sing_pitch
import com.mocharealm.bell.ui.composables.LyricsControlBackgroundAlpha
import com.mocharealm.bell.ui.composables.LyricsControlSize
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.composables.musicShape
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

private val sharpKeys = "C C♯ D D♯ E F F♯ G G♯ A A♯ B".split(' ')
private val flatKeys = "C D♭ D E♭ E F G♭ G A♭ A B♭ B".split(' ')
private val keyPattern =
    Regex("([A-Ga-g])([#♯b♭]?)(?:[: ]?(major|minor|maj|min|m))?", RegexOption.IGNORE_CASE)

internal fun singingKeyName(source: String?, shift: Int): String? {
    val match = keyPattern.matchEntire(source?.trim() ?: return null) ?: return null
    val (note, accidental, mode) = match.destructured
    val offset =
        when (accidental) {
            "#",
            "♯" -> 1
            "b",
            "♭" -> -1
            else -> 0
        }
    val notes = if (offset < 0) flatKeys else sharpKeys
    val index = (notes.indexOf(note.uppercase()) + offset + shift).mod(12)
    val minor = mode != "M" && mode.lowercase() in listOf("m", "min", "minor")
    return notes[index] + if (minor) "m" else ""
}

@Composable
internal fun SingPitchControl(
    controller: SingingController,
    itemId: String,
    semitones: Int,
    right: Dp,
    anchor: Dp,
    fromTop: Boolean,
    alpha: () -> Float,
    revealControls: () -> Unit,
) {
    val sourceKey by
        key(itemId, controller) {
            produceState<String?>(null) {
                value = withContext(Dispatchers.Default) { controller.originalKey(itemId) }
            }
        }
    val note = remember(sourceKey, semitones) { singingKeyName(sourceKey, semitones) }
    val label = stringResource(Res.string.sing_pitch)
    val delta = if (semitones > 0) "+$semitones" else semitones.toString()
    val haptics = LocalHapticFeedback.current
    val reveal by rememberUpdatedState(revealControls)
    var expanded by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    LaunchedEffect(expanded, pressed, semitones) {
        if (expanded && !pressed) {
            delay(2000)
            if (!pressed) expanded = false
        }
    }
    val open by
        animateFloatAsState(
            if (expanded || dragging) 1f else 0f,
            spring(dampingRatio = .84f, stiffness = 280f),
            label = "pitch disclosure",
        )
    val large by
        animateFloatAsState(
            if (dragging) 1f else 0f,
            spring(dampingRatio = .8f, stiffness = 260f),
            label = "pitch drag",
        )
    val width = LyricsControlSize + 24.dp * large
    val step = 12.dp
    val height = LyricsControlSize + step * (2 * MaxShift) * open
    val shape = musicShape(width / 2)
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Box(
        Modifier.offset(right - width, if (fromTop) anchor else anchor - height)
            .size(width, height)
            .graphicsLayer { this.alpha = alpha() }
            .singOuterShadow(shape) { large }
            .clip(shape)
            .onGloballyPositioned { coords[0] = it }
            .semantics(mergeDescendants = true) {
                contentDescription = label
                stateDescription = if (note == null) delta else "$note, $delta"
                progressBarRangeInfo =
                    ProgressBarRangeInfo(
                        semitones.toFloat(),
                        -MaxShift.toFloat()..MaxShift.toFloat(),
                        2 * MaxShift - 1,
                    )
                setProgress {
                    controller.transpose(it.roundToInt())
                    reveal()
                    true
                }
                onClick {
                    expanded = !expanded
                    reveal()
                    true
                }
            }
            .pointerInput(controller, haptics) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val layout = coords[0] ?: return@awaitEachGesture
                    val start = layout.localToRoot(down.position).y
                    val initial = controller.state.value.semitones
                    down.consume()
                    pressed = true
                    reveal()
                    try {
                        while (true) {
                            val change =
                                awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                    ?: break
                            if (change.isConsumed || !layout.isAttached) break
                            val travel = start - layout.localToRoot(change.position).y
                            change.consume()
                            if (!change.pressed) {
                                if (!dragging) expanded = !expanded
                                reveal()
                                break
                            }
                            if (!dragging && abs(travel) < viewConfiguration.touchSlop) continue
                            dragging = true
                            expanded = true
                            val next =
                                (initial + (travel / step.toPx()).roundToInt()).coerceIn(
                                    -MaxShift,
                                    MaxShift,
                                )
                            if (next != controller.state.value.semitones) {
                                controller.transpose(next)
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                reveal()
                            }
                        }
                    } finally {
                        pressed = false
                        dragging = false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawRect(Color.White.copy(alpha = LyricsControlBackgroundAlpha))
            if (open <= 0f) return@Canvas
            val stride = step.toPx() * open
            for (tick in -MaxShift..MaxShift) {
                val y = center.y - tick * stride
                val radius = if (tick == 0) 6.dp.toPx() else 2.dp.toPx()
                if (tick == semitones) {
                    drawCircle(Color.White, 14.dp.toPx(), Offset(center.x, y))
                } else if (abs(tick - semitones) > 1) {
                    drawLine(
                        Color.White.copy(alpha = .7f * open.coerceIn(0f, 1f)),
                        Offset(center.x - radius, y),
                        Offset(center.x + radius, y),
                        2.dp.toPx(),
                        StrokeCap.Round,
                    )
                }
            }
        }
        if (open > .12f) {
            Text(
                delta,
                Modifier.offset(y = -step * semitones * open),
                Color.Black,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        } else if (note != null) {
            Text(
                note,
                color = Color.White,
                fontSize = if (note.length > 2) 13.sp else 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        } else {
            MusicIcon("arrow.up.and.arrow.down", Color.White, 22.dp)
        }
    }
}
