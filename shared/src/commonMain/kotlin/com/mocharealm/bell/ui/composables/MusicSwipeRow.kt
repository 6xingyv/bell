// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.copy
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.copy
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.delete_from_library
import com.mocharealm.bell.resources.download
import com.mocharealm.bell.resources.play_last
import com.mocharealm.bell.resources.play_next
import com.mocharealm.bell.ui.utils.LocalMusicPlayerPlus
import com.mocharealm.bell.ui.utils.rememberMusicPlusPaint
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import org.jetbrains.compose.resources.stringResource

@Stable
private class MusicSwipeOwner {
    var id by mutableStateOf<String?>(null)
    var visibility by mutableFloatStateOf(0f)
}

private val LocalOpenMusicSwipe = staticCompositionLocalOf { MusicSwipeOwner() }
private val AppleRed = Color(0xFFFF3B30)
private val ApplePurple = Color(0xFFAF52DE)
private val AppleYellow = Color(0xFFFFCC00)
private val DownloadBlue = Color(0xFF0092FF)
private fun swipeSurfaceCorner(distance: Float, cornerTravel: Float): Dp =
    26.dp * (abs(distance) / cornerTravel).coerceIn(0f, 1f)

internal data class MusicSwipeRowState(
    val downloaded: Boolean,
    val hasManualQueue: Boolean,
    val canDelete: Boolean,
)

internal data class MusicSwipeRowActions(
    val playNext: (Item) -> Unit,
    val playLast: (Item) -> Unit,
    val download: (Item) -> Unit,
    val delete: (Item) -> Unit,
)

@Composable
internal fun Modifier.musicSwipeDivider(
    beforeId: String? = null,
    afterId: String? = null,
): Modifier {
    val owner = LocalOpenMusicSwipe.current
    return graphicsLayer {
        alpha =
            if (owner.id != null && (owner.id == beforeId || owner.id == afterId))
                1f - owner.visibility
            else 1f
    }
}

/** The page gutter opens first; action circles grow in the space left behind it. */
@Composable
internal fun MusicSwipeRow(
    item: Item,
    state: MusicSwipeRowState,
    actions: MusicSwipeRowActions,
    content: @Composable () -> Unit,
    deleteActionLabel: String? = null,
    allowLeadingActions: Boolean = true,
    insideGroup: Boolean = false,
    contentInset: Dp = 0.dp,
) {
    val owner = LocalOpenMusicSwipe.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val axis = if (direction == LayoutDirection.Ltr) 1f else -1f
    val actionInset = if (insideGroup) 6.dp else contentInset
    val gap = with(density) { (if (insideGroup) actionInset * 2 else 10.dp).toPx() }
    val gutter = if (insideGroup) 0f else with(density) { contentInset.toPx() }
    val revealDistance = with(density) { 16.dp.toPx() }
    val cornerTravel = with(density) { 62.dp.toPx() }
    var offset by remember(item.id, direction) { mutableFloatStateOf(0f) }
    var settling by remember(item.id, direction) { mutableStateOf<Job?>(null) }
    var dragging by remember(item.id, direction) { mutableStateOf(false) }
    var armed by remember(item.id, direction) { mutableStateOf(false) }
    var dimensions by remember { mutableStateOf(IntSize(1, 1)) }
    val downloaded = state.downloaded
    val hasManualQueue = state.hasManualQueue
    val nextLabel = stringResource(Res.string.play_next)
    val lastLabel = stringResource(Res.string.play_last)
    val downloadLabel = stringResource(Res.string.download)
    val deleteLabel = deleteActionLabel ?: stringResource(Res.string.delete_from_library)
    val plus = LocalMusicPlayerPlus.current
    val swipeVisible by remember(item.id, direction) { derivedStateOf { abs(offset) > .01f } }
    fun update(value: Float) {
        offset = value
        if (owner.id == item.id) owner.visibility = (abs(value) / revealDistance).coerceIn(0f, 1f)
    }
    fun settle(target: Float) {
        settling?.cancel()
        settling = scope.launch {
            animate(offset, target, animationSpec = spring(dampingRatio = 1f, stiffness = 420f)) {
                value,
                _ ->
                update(value)
            }
            if (target == 0f && owner.id == item.id) {
                owner.visibility = 0f
                owner.id = null
            }
        }
    }
    fun close() {
        settle(0f)
    }
    fun next() {
        actions.playNext(item)
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        close()
    }
    fun last() {
        actions.playLast(item)
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        close()
    }
    fun download() {
        actions.download(item)
        close()
    }
    fun delete() {
        actions.delete(item)
        close()
    }
    if (swipeVisible || dragging) {
        LaunchedEffect(owner, item.id, direction) {
            snapshotFlow { owner.id to dragging }
                .collect { (openId, isDragging) ->
                    if (openId != item.id && !isDragging && offset != 0f) settle(0f)
                }
        }
    }
    DisposableEffect(item.id, direction) {
        onDispose {
            settling?.cancel()
            if (owner.id == item.id) {
                owner.visibility = 0f
                owner.id = null
            }
        }
    }
    val width = dimensions.width.toFloat()
    val diameter =
        minOf(with(density) { 52.dp.toPx() }, (dimensions.height - gap).coerceAtLeast(1f))
    val step = diameter + gap
    Box(
        // The list measures this row at its real viewport width, including its
        // content inset. The translated surface and hit targets stay inside it.
        Modifier.fillMaxWidth().clipToBounds()
            .onSizeChanged { dimensions = it }
    ) {
        if (swipeVisible && !insideGroup) {
            val plusPaint = if (plus) rememberMusicPlusPaint() else null
            Canvas(Modifier.matchParentSize()) {
                if (abs(offset) < .01f) return@Canvas
                val left = offset * axis
                val right = size.width + left
                if (right <= left) return@Canvas
                val corner = swipeSurfaceCorner(offset, cornerTravel)
                val outline =
                    musicShape(corner)
                        .createOutline(
                            Size(right - left, size.height),
                            layoutDirection,
                            this,
                        )
                translate(left, 0f) {
                    val overlay =
                        Color.White.copy(
                            alpha = .16f * (abs(offset) / revealDistance).coerceIn(0f, 1f)
                        )
                    if (plusPaint != null) {
                        // The translated outline spans the page, including the row's gutters.
                        drawContext.canvas.withSaveLayer(
                            Rect(0f, 0f, right - left, size.height),
                            plusPaint,
                        ) {
                            drawOutline(outline, overlay)
                        }
                    } else drawOutline(outline, overlay, blendMode = BlendMode.SrcOver)
                }
            }
        }
        if (swipeVisible) {
            Box(Modifier.matchParentSize().padding(horizontal = actionInset)) {
                val leading = offset > 0
                val two = if (leading) hasManualQueue else !downloaded
                val extent = abs(offset)
                val available = (extent - gutter - gap).coerceAtLeast(0f)
                val reveal = gutter + step * (if (two) 2 else 1)
                val stretch =
                    if (two)
                        ((extent - reveal) / (width * .65f - reveal).coerceAtLeast(1f)).coerceIn(
                            0f,
                            1f,
                        )
                    else 0f
                val primaryVisibility = (available / diameter).coerceIn(0f, 1f)
                val secondaryVisibility =
                    if (two) ((available - step) / diameter).coerceIn(0f, 1f) * (1f - stretch)
                    else 0f
                val secondarySpace = step * secondaryVisibility
                val primaryWidth =
                    if (insideGroup || two && extent < reveal) diameter
                    else maxOf(diameter, available - secondarySpace)
                val alignment = if (leading) Alignment.CenterStart else Alignment.CenterEnd
                val primaryIcon =
                    if (leading) {
                        if (hasManualQueue) "text.line.last.and.arrowtriangle.forward"
                        else "text.line.first.and.arrowtriangle.forward"
                    } else if (downloaded) "trash" else "arrowDown"
                val primaryColor =
                    if (leading) {
                        if (hasManualQueue) AppleYellow else ApplePurple
                    } else if (downloaded) AppleRed else DownloadBlue
                if (!insideGroup || primaryVisibility > 0f) SwipeAction(
                    primaryIcon,
                    if (leading) {
                        if (hasManualQueue) lastLabel else nextLabel
                    } else if (downloaded) deleteLabel else downloadLabel,
                    primaryColor,
                    primaryVisibility,
                    leading,
                    with(density) { primaryWidth.toDp() },
                    with(density) { diameter.toDp() },
                    Modifier.align(alignment),
                ) {
                    if (leading) {
                        if (hasManualQueue) last() else next()
                    } else if (downloaded) delete() else download()
                }
                if (two && secondaryVisibility > 0f)
                    SwipeAction(
                        if (leading) "text.line.first.and.arrowtriangle.forward" else "trash",
                        if (leading) nextLabel else deleteLabel,
                        if (leading) ApplePurple else AppleRed,
                        secondaryVisibility,
                        leading,
                        with(density) { diameter.toDp() },
                        with(density) { diameter.toDp() },
                        Modifier.align(alignment)
                            .offset(
                                x =
                                    with(density) {
                                        ((primaryWidth + gap * secondaryVisibility) *
                                                (if (leading) 1 else -1))
                                            .toDp()
                                    }
                            ),
                    ) {
                        if (leading) next() else delete()
                    }
            }
        }
        Box(
            Modifier.graphicsLayer {
                translationX = offset * axis
                // Moving text and its press/hover indications share the fill's
                // outline. The unswiped row remains edge-to-edge and unclipped.
                clip = !insideGroup && abs(offset) > .01f
                if (clip) shape = musicShape(swipeSurfaceCorner(offset, cornerTravel))
            }
                .pointerInput(
                    item.id,
                    downloaded,
                    hasManualQueue,
                    allowLeadingActions,
                    insideGroup,
                    width,
                    diameter,
                    gutter,
                    axis,
                ) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            settling?.cancel()
                            dragging = true
                            owner.id = item.id
                            update(offset)
                        },
                        onDragCancel = {
                            dragging = false
                            armed = false
                            settle(0f)
                        },
                        onDragEnd = {
                            dragging = false
                            if (armed) {
                                if (offset > 0) {
                                    if (hasManualQueue) last() else next()
                                } else if (downloaded) {
                                    if (state.canDelete) delete() else close()
                                } else download()
                            } else {
                                if (abs(offset) > gutter + gap + diameter * .5f) {
                                    val count = if (offset > 0) {
                                        if (hasManualQueue) 2 else 1
                                    } else if (downloaded) 1 else 2
                                    val reveal = (gutter + step * count).coerceAtMost(width * .95f)
                                    settle(if (offset > 0) reveal else -reveal)
                                }
                                else close()
                            }
                            armed = false
                        },
                    ) { change, delta ->
                        change.consume()
                        update(
                            (offset + delta * axis)
                                .coerceIn(
                                    -width * .95f,
                                    if (allowLeadingActions) width * .95f else 0f,
                                )
                        )
                        val threshold = abs(offset) > width * .65f
                        if (threshold && !armed)
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        armed = threshold
                    }
                }
        ) {
            content()
        }
    }
}

@Composable
private fun SwipeAction(
    icon: String,
    label: String,
    color: Color,
    visibility: Float,
    leading: Boolean,
    width: Dp,
    height: Dp,
    modifier: Modifier,
    action: () -> Unit,
) {
    val startsAtLeft = leading == (LocalLayoutDirection.current == LayoutDirection.Ltr)
    Box(
        modifier
            .width(width)
            .height(height)
            .graphicsLayer {
                scaleX = visibility
                scaleY = visibility
                alpha = visibility
                transformOrigin = TransformOrigin(if (startsAtLeft) 0f else 1f, .5f)
            }
            .clip(CircleShape)
            .background(color)
            .clickable(onClick = action)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        MusicIcon(icon, Color.White, 23.dp)
    }
}
