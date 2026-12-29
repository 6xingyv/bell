// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.composables

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.copy
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.copy
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.withSave
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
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
    animateValueChanges: Boolean = false,
    seekEnabled: Boolean = true,
    mixGlow: androidx.compose.runtime.State<Float>? = null,
    keyboardEnabled: Boolean = false,
) {
    val onChange by rememberUpdatedState(change)
    val onFinished by rememberUpdatedState(finished)
    val focusRequester = if (keyboardEnabled && seekEnabled) remember { FocusRequester() } else null
    var focused by remember { mutableStateOf(false) }
    val keyboardModifier =
        if (focusRequester == null) Modifier
        else
            Modifier.focusRequester(focusRequester)
                .onFocusChanged { focused = it.isFocused }
                .onKeyEvent {
                    if (it.type != KeyEventType.KeyDown || it.isAltPressed || it.isCtrlPressed || it.isMetaPressed)
                        return@onKeyEvent false
                    val step = when (it.key) {
                        Key.DirectionLeft, Key.DirectionDown -> -.05f
                        Key.DirectionRight, Key.DirectionUp -> .05f
                        else -> return@onKeyEvent false
                    }
                    onChange((value + step).coerceIn(0f, 1f))
                    onFinished()
                    true
                }
                .focusable()
    val animatedValue =
        if (animateValueChanges) remember { Animatable(value.coerceIn(0f, 1f)) } else null
    var touchValue by remember { mutableStateOf<Float?>(null) }
    var touching by remember { mutableStateOf(false) }
    var completedGestures by remember { mutableIntStateOf(0) }
    if (animatedValue != null) {
        val target = value.coerceIn(0f, 1f).takeUnless { touching }
        val gesture = completedGestures
        LaunchedEffect(target, gesture) {
            if (target == null) return@LaunchedEffect
            // Resume from the released position, even if a system update arrived mid-drag.
            touchValue?.let {
                animatedValue.snapTo(it)
                if (touching || completedGestures != gesture) return@LaunchedEffect
                touchValue = null
            }
            if (animatedValue.value != target)
                animatedValue.animateTo(target, tween(150, easing = LinearOutSlowInEasing))
        }
    }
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
    val mixHalo = if (mixGlow != null) remember { MusicMixHalo() } else null
    Canvas(
        modifier
            .fillMaxWidth()
            .height(24.dp)
            .semantics {
                contentDescription = label
                progressBarRangeInfo =
                    if (indeterminate) ProgressBarRangeInfo.Indeterminate
                    else ProgressBarRangeInfo(value.coerceIn(0f, 1f), 0f..1f)
                if (seekEnabled)
                    setProgress {
                        onChange(it)
                        onFinished()
                        true
                    }
            }
            .then(keyboardModifier)
            .pointerInput(animateValueChanges, seekEnabled, focusRequester) {
                if (!seekEnabled) return@pointerInput
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = true)
                    focusRequester?.requestFocus()
                    first.consume()
                    fun update(x: Float) {
                        val fraction = (x / size.width).coerceIn(0f, 1f)
                        if (animateValueChanges) touchValue = fraction
                        onChange(fraction)
                    }
                    if (animateValueChanges) touching = true
                    try {
                        update(first.position.x)
                        var pressed = true
                        while (pressed) {
                            val event = awaitPointerEvent()
                            val pointer = event.changes.firstOrNull { it.id == first.id } ?: break
                            pointer.consume()
                            update(pointer.position.x)
                            pressed = pointer.pressed
                        }
                        onFinished()
                    } finally {
                        if (animateValueChanges) {
                            touching = false
                            completedGestures++
                        }
                    }
                }
            }
    ) {
        val h = 7.dp.toPx()
        val y = (size.height - h) / 2
        if (focused && focusRequester != null)
            drawRoundRect(color, Offset.Zero, size, CornerRadius(h), style = Stroke(1.dp.toPx()))
        drawWithMusicPlus(plusPaint) {
            drawRoundRect(track, Offset(0f, y), Size(size.width, h), CornerRadius(h / 2))
        }
        val displayedValue = touchValue ?: animatedValue?.value ?: value
        val glow = mixGlow?.value ?: 0f
        if (mixHalo != null && glow > 0f && !indeterminate && displayedValue > 0f) {
            val width = size.width * displayedValue.coerceIn(0f, 1f)
            val outset = 8.4.dp.toPx()
            drawIntoCanvas { mixHalo.draw(it, width, y, h, outset, glow) }
        }
        val outline =
            Path().apply { addRoundRect(RoundRect(0f, y, size.width, y + h, CornerRadius(h / 2))) }
        clipPath(outline) {
            if (indeterminate)
                drawWithMusicPlus(plusPaint) {
                    drawRect(color, Offset(size.width * sweep.value, y), Size(size.width * .35f, h))
                }
            else if (displayedValue > 0)
                drawWithMusicPlus(plusPaint) {
                    drawRect(
                        if (glow > 0f) androidx.compose.ui.graphics.lerp(color, Color.White, glow) else color,
                        Offset(0f, y),
                        Size(size.width * displayedValue.coerceIn(0f, 1f), h),
                    )
                }
        }
    }
}

/** One smooth distance-to-capsule falloff, partitioned into a straight span and two radial ends. */
private class MusicMixHalo {
    // The internal straight/radial joins are disjoint pixel regions, not overlapping AA edges.
    private val paint = Paint().apply { isAntiAlias = false }
    private var cachedRadius = -1f
    private var cachedOutset = -1f
    private lateinit var cap: Brush
    private lateinit var span: Brush

    private fun updateBrushes(radius: Float, outset: Float) {
        if (radius == cachedRadius && outset == cachedOutset) return
        cachedRadius = radius
        cachedOutset = outset
        val extent = radius + outset
        val edge = List(25) { index ->
            val t = index / 24f
            val coverage = 1f - t * t * (3f - 2f * t)
            (radius + t * outset) / extent to Color.White.copy(alpha = coverage)
        }
        cap = Brush.radialGradient(
            *(listOf(0f to Color.White) + edge).toTypedArray(),
            center = Offset.Zero,
            radius = extent,
        )
        val mirrored = edge.asReversed().map { (d, color) -> (1f - d) / 2f to color } +
            edge.map { (d, color) -> (1f + d) / 2f to color }
        span = Brush.linearGradient(
            *mirrored.toTypedArray(),
            start = Offset(0f, -extent),
            end = Offset(0f, extent),
        )
    }

    fun draw(canvas: Canvas, width: Float, top: Float, height: Float, outset: Float, glow: Float) {
        if (width <= 0f || height <= 0f) return
        val horizontal = width >= height
        val radius = minOf(width, height) / 2f
        val segment = maxOf(width, height) - 2f * radius
        val extent = radius + outset
        updateBrushes(radius, outset)
        val shaderSize = Size(2f * extent, 2f * extent)
        // Preserve the old halo's white center intensity at every phase of the mix.
        var remaining = 1f
        for (i in 1..6) remaining *= 1f - glow * i * .018f
        val alpha = (1f - remaining).coerceIn(0f, 1f)

        with(canvas) {
            withSave {
                translate(radius, top + radius)
                if (!horizontal) rotate(90f)
                cap.applyTo(shaderSize, paint, alpha)
                drawRect(-extent, -extent, 0f, extent, paint)
                withSave {
                    translate(segment, 0f)
                    drawRect(0f, -extent, extent, extent, paint)
                }
                if (segment > 0f) {
                    span.applyTo(shaderSize, paint, alpha)
                    drawRect(0f, -extent, segment, extent, paint)
                }
            }
        }
    }
}
