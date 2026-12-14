// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.composables

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.buffering
import com.mocharealm.bell.resources.listening_count
import com.mocharealm.bell.resources.nothing_playing
import com.mocharealm.bell.resources.playing_on_device
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.nav.LocalPlayerMotion
import com.mocharealm.bell.ui.screen.player.PlayerIntent
import com.mocharealm.bell.ui.screen.player.PlayerState
import com.mocharealm.bell.ui.screen.player.PlayerViewModel
import com.mocharealm.bell.ui.utils.MusicLineHeightStyle
import com.mocharealm.bell.ui.utils.musicPlatformTextStyle
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Each field keeps its identity and fades outside its normal text bounds. */
@Composable
internal fun MusicMiniMetadata(
    viewModel: PlayerViewModel,
    state: PlayerState,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val text_nothing_playing = stringResource(Res.string.nothing_playing)
    val remoteDeviceName = state.remote?.label?.takeIf { state.current != null }

    val scope = rememberCoroutineScope()
    var displayed by remember { mutableStateOf(state.current) }
    var incoming by remember { mutableStateOf<Item?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableIntStateOf(1) }
    var busy by remember { mutableStateOf(false) }
    var animation by remember { mutableStateOf<Job?>(null) }
    var expectedId by remember { mutableStateOf<String?>(null) }
    var previousIndex by remember { mutableIntStateOf(state.queueIndex) }
    val currentState = rememberUpdatedState(state)
    val animateMarquee = LocalPlayerMotion.current?.showMiniTransitionContent != false
    fun settle(to: Float, commit: (() -> Unit)? = null) {
        animation?.cancel()
        busy = true
        animation = scope.launch {
            try {
                commit?.invoke()
                Animatable(offset).animateTo(to, spring(dampingRatio = 1f, stiffness = 420f)) {
                    offset = value
                }
                if (to != 0f) displayed = incoming
                incoming = null
                offset = 0f
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(state.current?.id) {
        val item = state.current
        if (item?.id == expectedId) {
            expectedId = null
            previousIndex = state.queueIndex
            return@LaunchedEffect
        }
        if (item?.id == displayed?.id) return@LaunchedEffect
        if (item == null || displayed == null) {
            animation?.cancel()
            displayed = item
            incoming = null
            offset = 0f
            busy = false
        } else {
            val forward =
                (state.repeat && !state.repeatOne && state.queue.lastOrNull()?.id == displayed?.id) ||
                    state.queueIndex == previousIndex + 1 ||
                    state.queueIndex == 0 && previousIndex == state.queue.lastIndex
            incoming = item
            offset = 0f
            settle(if (forward) -1f else 1f)
        }
        previousIndex = state.queueIndex
    }
    val base =
        MaterialTheme.typography.bodyLarge.copy(
            letterSpacing = 0.sp,
            platformStyle = musicPlatformTextStyle(),
            lineHeightStyle = MusicLineHeightStyle,
        )
    Column(
        modifier
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            .pointerInput(viewModel, state.remote?.id) {
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = true)
                    if (busy || currentState.value.current == null) return@awaitEachGesture
                    val sourceId = currentState.value.current?.id
                    val tracker = VelocityTracker()
                    tracker.addPosition(first.uptimeMillis, first.position)
                    var dragging = false
                    var cancelled = false
                    var targetIndex: Int? = null
                    var lastX = 0f
                    try {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            if (currentState.value.current?.id != sourceId) return@awaitEachGesture
                            val change = event.changes.firstOrNull { it.id == first.id } ?: break
                            val delta = change.position - first.position
                            if (!dragging && change.isConsumed) {
                                cancelled = true
                                break
                            }
                            if (
                                !dragging &&
                                    abs(delta.y) > viewConfiguration.touchSlop &&
                                    abs(delta.y) > abs(delta.x)
                            ) {
                                cancelled = true
                                break
                            }
                            if (
                                !dragging &&
                                    abs(delta.x) > viewConfiguration.touchSlop &&
                                    abs(delta.x) > abs(delta.y)
                            )
                                dragging = true
                            if (dragging) {
                                change.consume()
                                tracker.addPosition(change.uptimeMillis, change.position)
                                if (sign(delta.x) != sign(lastX)) {
                                    targetIndex = viewModel.miniSwipeIndex(delta.x < 0f)
                                    incoming = targetIndex?.let {
                                        currentState.value.queue.getOrNull(it)
                                    }
                                }
                                lastX = delta.x
                                offset =
                                    if (targetIndex == null) (delta.x / width) * .18f
                                    else (delta.x / width).coerceIn(-1f, 1f)
                            }
                        } while (event.changes.any { it.pressed })
                        if (dragging) {
                            val velocity = tracker.calculateVelocity().x
                            val commit =
                                !cancelled &&
                                    targetIndex != null &&
                                    (abs(offset) > .3f ||
                                        abs(velocity) > 700.dp.toPx() &&
                                            sign(velocity) == sign(offset))
                            if (commit) {
                                val index = requireNotNull(targetIndex)
                                val playerState = currentState.value
                                val queue = playerState.queue
                                val candidate = incoming
                                if (queue.getOrNull(index)?.id == candidate?.id) {
                                    expectedId = candidate?.id
                                    settle(if (offset < 0f) -1f else 1f) {
                                        viewModel.accept(
                                            if (playerState.remote == null)
                                                PlayerIntent.Play(queue, index)
                                            else PlayerIntent.PlayRemoteQueue(index)
                                        )
                                    }
                                } else settle(0f)
                            } else settle(0f)
                        }
                    } finally {
                        // A parent vertical drag or disposal must not leave a preview attached.
                        if (dragging && animation?.isActive != true && offset != 0f) settle(0f)
                    }
                }
            },
        verticalArrangement = Arrangement.Center,
    ) {
        if (remoteDeviceName != null || state.listening.active)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val statusColor = Color(0xFF30D158)
                MusicIcon(
                    if (remoteDeviceName == null) "shareplay" else "airplay",
                    statusColor,
                    12.dp,
                )
                Spacer(Modifier.width(4.dp))
                val status =
                    if (remoteDeviceName != null) {
                        if (state.buffering) stringResource(Res.string.buffering)
                        else stringResource(Res.string.playing_on_device, remoteDeviceName)
                    } else
                        pluralStringResource(
                            Res.plurals.listening_count,
                            state.listening.group?.participants?.size ?: 1,
                            state.listening.group?.participants?.size ?: 1,
                        )
                Box(Modifier.weight(1f)) {
                    MusicPlayerMarqueeText(
                        status,
                        base.copy(fontSize = 12.sp, lineHeight = 16.sp),
                        alpha = 1f,
                        color = statusColor,
                        blendMode = BlendMode.SrcOver,
                        animate = animateMarquee,
                    )
                }
            }
        MiniMetadataField(
            displayed?.name ?: text_nothing_playing,
            incoming?.name,
            base.copy(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
            color,
            1f,
            animateMarquee,
            { offset },
            { width },
        )
        if (remoteDeviceName == null && !state.listening.active)
            MiniMetadataField(
                displayed?.artist.orEmpty(),
                incoming?.artist,
                base.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal),
                color,
                .65f,
                animateMarquee,
                { offset },
                { width },
            )
    }
}

@Composable
private fun MiniMetadataField(
    value: String,
    next: String?,
    style: androidx.compose.ui.text.TextStyle,
    color: Color,
    alpha: Float,
    animateMarquee: Boolean,
    offset: () -> Float,
    width: () -> Int,
) {
    val changed = next != null && next != value
    Box(Modifier.fillMaxWidth()) {
        MusicPlayerMarqueeText(
            value,
            style,
            alpha,
            color = color,
            blendMode = BlendMode.SrcOver,
            offsetX = { if (changed) offset() * width() else 0f },
            animate = animateMarquee,
        )
        if (changed)
            MusicPlayerMarqueeText(
                requireNotNull(next),
                style,
                alpha,
                color = color,
                blendMode = BlendMode.SrcOver,
                offsetX = { (offset() + if (offset() <= 0f) 1f else -1f) * width() },
                animate = false,
            )
    }
}
